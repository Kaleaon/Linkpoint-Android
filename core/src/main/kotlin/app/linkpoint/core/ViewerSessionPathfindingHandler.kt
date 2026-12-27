package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.NavMeshStatus
import app.linkpoint.core.model.NavMeshStatusState
import app.linkpoint.core.model.PathfindingCharacter
import app.linkpoint.core.model.PathfindingError
import app.linkpoint.core.model.PathfindingException
import app.linkpoint.core.model.PathfindingLinkset
import app.linkpoint.core.model.PathfindingLinksetUseType
import app.linkpoint.core.model.PathfindingState
import app.linkpoint.core.model.PathfindingWalkability
import app.linkpoint.core.net.Caps
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.update
import java.util.UUID

/**
 * Pure LLSD parsers and encoders for Second Life Pathfinding capabilities and EventQueue updates,
 * matching Firestorm `LLPathfindingManager`, `LLPathfindingLinkset`, and `LLPathfindingCharacter`.
 */
object PathfindingLlsdCodec {

    private fun parseUuid(raw: Any?): UUID? = when (raw) {
        is UUID -> raw
        is String -> runCatching { UUID.fromString(raw.trim()) }.getOrNull()
        else -> null
    }

    private fun parseBool(raw: Any?, default: Boolean = false): Boolean = when (raw) {
        is Boolean -> raw
        is Number -> raw.toInt() != 0
        is String -> raw.equals("true", ignoreCase = true) || raw == "1"
        else -> default
    }

    private fun parseInt(raw: Any?, default: Int = 0): Int = when (raw) {
        is Number -> raw.toInt()
        is String -> raw.trim().toIntOrNull() ?: default
        else -> default
    }

    private fun parseDouble(raw: Any?, default: Double = 0.0): Double = when (raw) {
        is Number -> raw.toDouble()
        is String -> raw.trim().toDoubleOrNull() ?: default
        else -> default
    }

    private fun parseFloat(raw: Any?, default: Float = 0f): Float = when (raw) {
        is Number -> raw.toFloat()
        is String -> raw.trim().toFloatOrNull() ?: default
        else -> default
    }

    private fun parseVec3(raw: Any?): Vec3? {
        val list = raw.asLlsdList() ?: return null
        if (list.size < 3) return null
        val x = (list[0] as? Number)?.toFloat() ?: return null
        val y = (list[1] as? Number)?.toFloat() ?: return null
        val z = (list[2] as? Number)?.toFloat() ?: return null
        return Vec3(x, y, z)
    }

    fun parseAgentState(map: Map<String, Any?>): Boolean = parseBool(map["can_modify_navmesh"], default = false)

    fun parseNavMeshStatus(map: Map<String, Any?>): NavMeshStatus = NavMeshStatus(
        state = NavMeshStatusState.fromWire(map["status"]?.toString()),
        version = parseInt(map["version"], default = 0),
        regionId = parseUuid(map["region_id"]),
    )

    fun parseTerrainWalkability(map: Map<String, Any?>): PathfindingWalkability = PathfindingWalkability(
        a = parseInt(map["a"], default = 100),
        b = parseInt(map["b"], default = 100),
        c = parseInt(map["c"], default = 100),
        d = parseInt(map["d"], default = 100),
    ).clamped()

    fun encodeTerrainWalkability(walkability: PathfindingWalkability): Map<String, Any> {
        val clamped = walkability.clamped()
        return linkedMapOf(
            "a" to clamped.a,
            "b" to clamped.b,
            "c" to clamped.c,
            "d" to clamped.d,
        )
    }

    fun encodeRebakeRequest(): Map<String, Any> = linkedMapOf("command" to "rebuild")

    fun encodeObjectNavMeshPropertiesUpdate(
        objectId: UUID,
        useType: PathfindingLinksetUseType,
        walkability: PathfindingWalkability? = null,
    ): Map<String, Any> {
        val entry = linkedMapOf<String, Any>(
            "use_type" to useType.wireValue,
        )
        if (walkability != null) {
            val clamped = walkability.clamped()
            entry["a"] = clamped.a
            entry["b"] = clamped.b
            entry["c"] = clamped.c
            entry["d"] = clamped.d
        }
        return linkedMapOf(objectId.toString() to entry)
    }

    /**
     * Merges `RegionObjects` metadata with `ObjectNavMeshProperties` navmesh attributes by object UUID.
     * Either map may be null or partial; entries present in either map are preserved.
     */
    fun parseRegionObjectsAndNavMeshProperties(
        regionObjects: Map<String, Any?>?,
        navMeshProps: Map<String, Any?>?,
    ): List<PathfindingLinkset> {
        val ids = LinkedHashSet<UUID>()
        val objectsById = LinkedHashMap<UUID, Map<String, Any?>>()
        val propsById = LinkedHashMap<UUID, Map<String, Any?>>()

        regionObjects?.forEach { (key, value) ->
            val id = parseUuid(key) ?: return@forEach
            val body = value.asLlsdMap() ?: return@forEach
            ids.add(id)
            objectsById[id] = body
        }
        navMeshProps?.forEach { (key, value) ->
            val id = parseUuid(key) ?: return@forEach
            val body = value.asLlsdMap() ?: return@forEach
            ids.add(id)
            propsById[id] = body
        }

        return ids.map { id ->
            val obj = objectsById[id]
            val prop = propsById[id]
            val rawUseType = (prop?.get("use_type") ?: obj?.get("use_type")) as? Number
            val walkability = PathfindingWalkability(
                a = parseInt(prop?.get("a") ?: obj?.get("a"), default = 100),
                b = parseInt(prop?.get("b") ?: obj?.get("b"), default = 100),
                c = parseInt(prop?.get("c") ?: obj?.get("c"), default = 100),
                d = parseInt(prop?.get("d") ?: obj?.get("d"), default = 100),
            ).clamped()
            PathfindingLinkset(
                objectId = id,
                name = (obj?.get("name") ?: prop?.get("name"))?.toString().orEmpty(),
                description = (obj?.get("description") ?: prop?.get("description"))?.toString().orEmpty(),
                ownerId = parseUuid(obj?.get("owner") ?: prop?.get("owner")),
                isGroupOwned = parseBool(obj?.get("is_group_owned") ?: prop?.get("is_group_owned")),
                isModifiable = parseBool(obj?.get("is_modifiable") ?: prop?.get("is_modifiable")),
                isPhantom = parseBool(obj?.get("is_phantom") ?: prop?.get("is_phantom")),
                isScripted = parseBool(obj?.get("is_scripted") ?: prop?.get("is_scripted")),
                landImpact = parseInt(obj?.get("landimpact") ?: prop?.get("landimpact"), default = 0).coerceAtLeast(0),
                useType = PathfindingLinksetUseType.fromWire(rawUseType?.toInt()),
                walkability = walkability,
                location = parseVec3(obj?.get("location") ?: prop?.get("location")),
            )
        }
    }

    fun parseCharacterProperties(map: Map<String, Any?>): List<PathfindingCharacter> = map.mapNotNull { (key, value) ->
        val id = parseUuid(key) ?: return@mapNotNull null
        val body = value.asLlsdMap() ?: return@mapNotNull null
        val rawLocalId = (body["local_id"] as? Number)?.toLong()?.takeIf { it > 0L }
        PathfindingCharacter(
            objectId = id,
            name = body["name"]?.toString().orEmpty(),
            description = body["description"]?.toString().orEmpty(),
            ownerId = parseUuid(body["owner"]),
            isGroupOwned = parseBool(body["is_group_owned"]),
            cpuTimeUs = parseDouble(body["cpu_time"], default = 0.0).coerceAtLeast(0.0),
            isHorizontal = parseBool(body["horizontal"]),
            length = parseFloat(body["length"], default = 0f).coerceAtLeast(0f),
            radius = parseFloat(body["radius"], default = 0f).coerceAtLeast(0f),
            location = parseVec3(body["location"]),
            localId = rawLocalId,
        )
    }.sortedByDescending { it.cpuTimeUs }
}

/**
 * Capability-gated Pathfinding manager for [ViewerSession], matching Firestorm `LLPathfindingManager`.
 *
 * All capability URLs returned by the seed capability are used verbatim (scheme, host, port, and path).
 * All write actions and navmesh rebakes are gated on `RetrieveNavMeshSrc` availability and `can_modify_navmesh`.
 */
internal class ViewerSessionPathfindingHandler(
    private val session: ViewerSession,
) {
    private val llsdHeaders = mapOf("Accept" to "application/llsd+xml")

    fun reset() {
        session._pathfindingState.value = PathfindingState()
    }

    fun syncCapabilityAvailability(caps: Map<String, String>) {
        val available = !caps[Caps.CAP_RETRIEVE_NAV_MESH_SRC].isNullOrBlank()
        session._pathfindingState.update { current ->
            if (!available) {
                PathfindingState(isAvailable = false)
            } else if (current.isAvailable) {
                current
            } else {
                current.copy(isAvailable = true)
            }
        }
    }

    fun onNavMeshStatusUpdate(body: Map<String, Any?>) {
        val status = PathfindingLlsdCodec.parseNavMeshStatus(body)
        session._pathfindingState.update { current ->
            val stillRebaking = when (status.state) {
                NavMeshStatusState.BUILDING -> true
                NavMeshStatusState.COMPLETE, NavMeshStatusState.PENDING, NavMeshStatusState.REPENDING -> false
                NavMeshStatusState.UNKNOWN -> current.rebaking
            }
            current.copy(
                navMeshStatus = status,
                rebaking = stillRebaking,
            )
        }
    }

    fun onAgentStateUpdate(body: Map<String, Any?>) {
        val canModify = PathfindingLlsdCodec.parseAgentState(body)
        session._pathfindingState.update { current ->
            current.copy(canModifyNavMesh = canModify)
        }
    }

    private fun currentCaps(): Map<String, String> = session._capabilities.value

    private fun hasRetrieveNavMeshSrc(caps: Map<String, String> = currentCaps()): Boolean = !caps[Caps.CAP_RETRIEVE_NAV_MESH_SRC].isNullOrBlank()

    private suspend fun getLlsdMap(
        capUrl: String,
        maxResponseBytes: Int,
        label: String,
    ): Map<String, Any?>? {
        val response = session.http.get(
            url = capUrl,
            headers = llsdHeaders,
            timeoutMs = 30_000,
            maxResponseBytes = maxResponseBytes,
        )
        if (!response.ok) {
            throw PathfindingException(
                error = PathfindingError.HttpError(capabilityName = label, statusCode = response.status),
                message = "$label answered HTTP ${response.status}",
            )
        }
        if (response.body.isEmpty()) return emptyMap()
        return Llsd.parseXml(response.body).asLlsdMap()
    }

    suspend fun fetchAgentState(): Boolean {
        val caps = currentCaps()
        val available = hasRetrieveNavMeshSrc(caps)
        if (!available) {
            session._pathfindingState.update { it.copy(isAvailable = false, canModifyNavMesh = false) }
            return false
        }
        val capUrl = caps[Caps.CAP_AGENT_STATE]?.takeIf { it.isNotBlank() } ?: run {
            session._pathfindingState.update { it.copy(isAvailable = true, canModifyNavMesh = false) }
            return false
        }
        return try {
            val map = getLlsdMap(capUrl, Caps.MAX_CAPABILITY_RESPONSE_BYTES, Caps.CAP_AGENT_STATE)
            val canModify = map?.let(PathfindingLlsdCodec::parseAgentState) ?: false
            session._pathfindingState.update {
                it.copy(isAvailable = true, canModifyNavMesh = canModify, lastError = null, lastErrorReason = null)
            }
            canModify
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            val reason = (t as? PathfindingException)?.error ?: PathfindingError.AgentStateLoadFailed
            val msg = t.message ?: "Failed to load Pathfinding agent state"
            session._pathfindingState.update {
                it.copy(isAvailable = true, lastError = msg, lastErrorReason = reason)
            }
            false
        }
    }

    suspend fun fetchNavMeshStatus(): NavMeshStatus? {
        val caps = currentCaps()
        if (!hasRetrieveNavMeshSrc(caps)) {
            session._pathfindingState.update { it.copy(isAvailable = false) }
            return null
        }
        val capUrl = caps[Caps.CAP_NAV_MESH_GENERATION_STATUS]?.takeIf { it.isNotBlank() } ?: return null
        return try {
            val map = getLlsdMap(capUrl, Caps.MAX_CAPABILITY_RESPONSE_BYTES, Caps.CAP_NAV_MESH_GENERATION_STATUS)
            val status = map?.let(PathfindingLlsdCodec::parseNavMeshStatus) ?: NavMeshStatus()
            session._pathfindingState.update { current ->
                current.copy(
                    isAvailable = true,
                    navMeshStatus = status,
                    rebaking = status.state == NavMeshStatusState.BUILDING,
                    lastError = null,
                    lastErrorReason = null,
                )
            }
            status
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            val reason = (t as? PathfindingException)?.error ?: PathfindingError.NavMeshStatusLoadFailed
            val msg = t.message ?: "Failed to load navmesh status"
            session._pathfindingState.update {
                it.copy(isAvailable = true, lastError = msg, lastErrorReason = reason)
            }
            null
        }
    }

    suspend fun refreshRegionPathfinding(): Result<PathfindingState> {
        val caps = currentCaps()
        if (!hasRetrieveNavMeshSrc(caps)) {
            val unavailable = PathfindingState(isAvailable = false, loaded = true)
            session._pathfindingState.value = unavailable
            return Result.success(unavailable)
        }
        session._pathfindingState.update {
            it.copy(isAvailable = true, loading = true, lastError = null, lastErrorReason = null)
        }
        return try {
            val canModify = caps[Caps.CAP_AGENT_STATE]?.takeIf { it.isNotBlank() }?.let { url ->
                getLlsdMap(url, Caps.MAX_CAPABILITY_RESPONSE_BYTES, Caps.CAP_AGENT_STATE)
                    ?.let(PathfindingLlsdCodec::parseAgentState)
            } ?: session._pathfindingState.value.canModifyNavMesh

            val navStatus = caps[Caps.CAP_NAV_MESH_GENERATION_STATUS]?.takeIf { it.isNotBlank() }?.let { url ->
                getLlsdMap(url, Caps.MAX_CAPABILITY_RESPONSE_BYTES, Caps.CAP_NAV_MESH_GENERATION_STATUS)
                    ?.let(PathfindingLlsdCodec::parseNavMeshStatus)
            } ?: session._pathfindingState.value.navMeshStatus

            val regionObjectsMap = caps[Caps.CAP_REGION_OBJECTS]?.takeIf { it.isNotBlank() }?.let { url ->
                getLlsdMap(url, Caps.MAX_PATHFINDING_OBJECTS_RESPONSE_BYTES, Caps.CAP_REGION_OBJECTS)
            }
            val objectNavPropsMap = caps[Caps.CAP_OBJECT_NAV_MESH_PROPERTIES]?.takeIf { it.isNotBlank() }?.let { url ->
                getLlsdMap(url, Caps.MAX_PATHFINDING_OBJECTS_RESPONSE_BYTES, Caps.CAP_OBJECT_NAV_MESH_PROPERTIES)
            }
            val linksets = PathfindingLlsdCodec.parseRegionObjectsAndNavMeshProperties(
                regionObjects = regionObjectsMap,
                navMeshProps = objectNavPropsMap,
            )

            val terrainWalkability = caps[Caps.CAP_TERRAIN_NAV_MESH_PROPERTIES]?.takeIf { it.isNotBlank() }?.let { url ->
                getLlsdMap(url, Caps.MAX_CAPABILITY_RESPONSE_BYTES, Caps.CAP_TERRAIN_NAV_MESH_PROPERTIES)
                    ?.let(PathfindingLlsdCodec::parseTerrainWalkability)
            } ?: session._pathfindingState.value.terrainWalkability

            val characters = caps[Caps.CAP_CHARACTER_PROPERTIES]?.takeIf { it.isNotBlank() }?.let { url ->
                getLlsdMap(url, Caps.MAX_PATHFINDING_OBJECTS_RESPONSE_BYTES, Caps.CAP_CHARACTER_PROPERTIES)
                    ?.let(PathfindingLlsdCodec::parseCharacterProperties)
            } ?: emptyList()

            val next = PathfindingState(
                isAvailable = true,
                canModifyNavMesh = canModify,
                navMeshStatus = navStatus,
                linksets = linksets,
                terrainWalkability = terrainWalkability,
                characters = characters,
                loading = false,
                rebaking = navStatus.state == NavMeshStatusState.BUILDING,
                lastError = null,
                lastErrorReason = null,
                loaded = true,
            )
            session._pathfindingState.value = next
            Result.success(next)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            val ex = t as? PathfindingException ?: PathfindingException(
                error = PathfindingError.RefreshFailed,
                message = t.message ?: "Failed to refresh Pathfinding state",
                cause = t,
            )
            session._pathfindingState.update {
                it.copy(loading = false, lastError = ex.message, lastErrorReason = ex.error)
            }
            Result.failure(ex)
        }
    }

    suspend fun requestRebakeNavMesh(): Result<NavMeshStatus> {
        val caps = currentCaps()
        if (!hasRetrieveNavMeshSrc(caps)) {
            val ex = PathfindingException(
                error = PathfindingError.UnavailableInRegion,
                message = "Pathfinding is not available in this region",
            )
            session._pathfindingState.update { it.copy(lastError = ex.message, lastErrorReason = ex.error) }
            return Result.failure(ex)
        }
        val state = session._pathfindingState.value
        val canModify = if (state.canModifyNavMesh) {
            true
        } else if (!state.loaded) {
            fetchAgentState()
        } else {
            false
        }
        if (!canModify) {
            val ex = PathfindingException(
                error = PathfindingError.PermissionDeniedNavMesh,
                message = "You do not have permission to modify the region navmesh",
            )
            session._pathfindingState.update { it.copy(lastError = ex.message, lastErrorReason = ex.error) }
            return Result.failure(ex)
        }
        val capUrl = caps[Caps.CAP_NAV_MESH_GENERATION_STATUS]?.takeIf { it.isNotBlank() }
            ?: run {
                val ex = PathfindingException(
                    error = PathfindingError.CapabilityUnavailable(Caps.CAP_NAV_MESH_GENERATION_STATUS),
                    message = "NavMeshGenerationStatus capability is unavailable",
                )
                session._pathfindingState.update { it.copy(lastError = ex.message, lastErrorReason = ex.error) }
                return Result.failure(ex)
            }

        session._pathfindingState.update { it.copy(rebaking = true, lastError = null, lastErrorReason = null) }
        return try {
            val body = Llsd.toXml(PathfindingLlsdCodec.encodeRebakeRequest()).toByteArray(Charsets.UTF_8)
            val response = session.http.post(
                url = capUrl,
                body = body,
                contentType = "application/llsd+xml",
                headers = llsdHeaders,
                timeoutMs = 30_000,
                maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
            )
            if (!response.ok) {
                throw PathfindingException(
                    error = PathfindingError.HttpError(
                        capabilityName = Caps.CAP_NAV_MESH_GENERATION_STATUS,
                        statusCode = response.status,
                    ),
                    message = "NavMeshGenerationStatus answered HTTP ${response.status}",
                )
            }
            val parsed = response.body.takeIf { it.isNotEmpty() }
                ?.let { Llsd.parseXml(it).asLlsdMap() }
                ?.let(PathfindingLlsdCodec::parseNavMeshStatus)
            val nextStatus = if (parsed != null && parsed.state != NavMeshStatusState.UNKNOWN) {
                parsed
            } else {
                session._pathfindingState.value.navMeshStatus.copy(state = NavMeshStatusState.BUILDING)
            }
            session._pathfindingState.update { current ->
                current.copy(
                    isAvailable = true,
                    navMeshStatus = nextStatus,
                    rebaking = nextStatus.state == NavMeshStatusState.BUILDING,
                    lastError = null,
                    lastErrorReason = null,
                )
            }
            Result.success(nextStatus)
        } catch (e: CancellationException) {
            session._pathfindingState.update { it.copy(rebaking = false) }
            throw e
        } catch (t: Throwable) {
            val ex = t as? PathfindingException ?: PathfindingException(
                error = PathfindingError.RebakeFailed,
                message = t.message ?: "Failed to trigger navmesh rebake",
                cause = t,
            )
            session._pathfindingState.update {
                it.copy(rebaking = false, lastError = ex.message, lastErrorReason = ex.error)
            }
            Result.failure(ex)
        }
    }

    suspend fun fetchObjectNavMeshProperties(objectId: UUID): PathfindingLinkset? {
        val caps = currentCaps()
        if (!hasRetrieveNavMeshSrc(caps)) return null
        val capUrl = caps[Caps.CAP_OBJECT_NAV_MESH_PROPERTIES]?.takeIf { it.isNotBlank() } ?: return null
        return try {
            val propsMap = getLlsdMap(capUrl, Caps.MAX_PATHFINDING_OBJECTS_RESPONSE_BYTES, Caps.CAP_OBJECT_NAV_MESH_PROPERTIES)
                ?: return null
            val parsed = PathfindingLlsdCodec.parseRegionObjectsAndNavMeshProperties(
                regionObjects = null,
                navMeshProps = propsMap,
            )
            val match = parsed.firstOrNull { it.objectId == objectId }
            if (match != null) {
                session._pathfindingState.update { current ->
                    val existing = current.linksets.firstOrNull { it.objectId == objectId }
                    val merged = if (existing != null) {
                        existing.copy(useType = match.useType, walkability = match.walkability)
                    } else {
                        match
                    }
                    val updatedList = if (existing != null) {
                        current.linksets.map { if (it.objectId == objectId) merged else it }
                    } else {
                        current.linksets + merged
                    }
                    current.copy(isAvailable = true, linksets = updatedList)
                }
            }
            match
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            session._pathfindingState.value.linksets.firstOrNull { it.objectId == objectId }
        }
    }

    suspend fun updateLinksetProperties(
        objectId: UUID,
        useType: PathfindingLinksetUseType,
        walkability: PathfindingWalkability? = null,
    ): Result<Unit> {
        val caps = currentCaps()
        if (!hasRetrieveNavMeshSrc(caps)) {
            val ex = PathfindingException(
                error = PathfindingError.UnavailableInRegion,
                message = "Pathfinding is not available in this region",
            )
            session._pathfindingState.update { it.copy(lastError = ex.message, lastErrorReason = ex.error) }
            return Result.failure(ex)
        }
        val state = session._pathfindingState.value
        val canModify = if (state.canModifyNavMesh) {
            true
        } else if (!state.loaded) {
            fetchAgentState()
        } else {
            false
        }
        if (!canModify) {
            val ex = PathfindingException(
                error = PathfindingError.PermissionDeniedNavMesh,
                message = "You do not have permission to modify navmesh properties",
            )
            session._pathfindingState.update { it.copy(lastError = ex.message, lastErrorReason = ex.error) }
            return Result.failure(ex)
        }
        val capUrl = caps[Caps.CAP_OBJECT_NAV_MESH_PROPERTIES]?.takeIf { it.isNotBlank() }
            ?: run {
                val ex = PathfindingException(
                    error = PathfindingError.CapabilityUnavailable(Caps.CAP_OBJECT_NAV_MESH_PROPERTIES),
                    message = "ObjectNavMeshProperties capability is unavailable",
                )
                session._pathfindingState.update { it.copy(lastError = ex.message, lastErrorReason = ex.error) }
                return Result.failure(ex)
            }
        if (useType == PathfindingLinksetUseType.UNKNOWN) {
            val ex = PathfindingException(
                error = PathfindingError.InvalidLinksetUseType,
                message = "Cannot save UNKNOWN Pathfinding linkset type",
            )
            session._pathfindingState.update { it.copy(lastError = ex.message, lastErrorReason = ex.error) }
            return Result.failure(ex)
        }

        return try {
            val payload = PathfindingLlsdCodec.encodeObjectNavMeshPropertiesUpdate(
                objectId = objectId,
                useType = useType,
                walkability = walkability,
            )
            val response = session.http.put(
                url = capUrl,
                body = Llsd.toXml(payload).toByteArray(Charsets.UTF_8),
                contentType = "application/llsd+xml",
                headers = llsdHeaders,
                timeoutMs = 30_000,
                maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
            )
            if (!response.ok) {
                throw PathfindingException(
                    error = PathfindingError.HttpError(
                        capabilityName = Caps.CAP_OBJECT_NAV_MESH_PROPERTIES,
                        statusCode = response.status,
                    ),
                    message = "ObjectNavMeshProperties answered HTTP ${response.status}",
                )
            }
            val nextWalkability = walkability?.clamped()
            session._pathfindingState.update { current ->
                val updatedLinksets = if (current.linksets.any { it.objectId == objectId }) {
                    current.linksets.map { ls ->
                        if (ls.objectId == objectId) {
                            ls.copy(
                                useType = useType,
                                walkability = nextWalkability ?: ls.walkability,
                            )
                        } else {
                            ls
                        }
                    }
                } else {
                    current.linksets + PathfindingLinkset(
                        objectId = objectId,
                        useType = useType,
                        walkability = nextWalkability ?: PathfindingWalkability(),
                    )
                }
                val updatedStatus = if (current.navMeshStatus.state == NavMeshStatusState.COMPLETE ||
                    current.navMeshStatus.state == NavMeshStatusState.UNKNOWN
                ) {
                    current.navMeshStatus.copy(state = NavMeshStatusState.PENDING)
                } else {
                    current.navMeshStatus
                }
                current.copy(
                    isAvailable = true,
                    linksets = updatedLinksets,
                    navMeshStatus = updatedStatus,
                    lastError = null,
                    lastErrorReason = null,
                )
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            val ex = t as? PathfindingException ?: PathfindingException(
                error = PathfindingError.LinksetUpdateFailed,
                message = t.message ?: "Failed to update Pathfinding linkset properties",
                cause = t,
            )
            session._pathfindingState.update { it.copy(lastError = ex.message, lastErrorReason = ex.error) }
            Result.failure(ex)
        }
    }

    suspend fun updateTerrainWalkability(walkability: PathfindingWalkability): Result<Unit> {
        val caps = currentCaps()
        if (!hasRetrieveNavMeshSrc(caps)) {
            val ex = PathfindingException(
                error = PathfindingError.UnavailableInRegion,
                message = "Pathfinding is not available in this region",
            )
            session._pathfindingState.update { it.copy(lastError = ex.message, lastErrorReason = ex.error) }
            return Result.failure(ex)
        }
        val state = session._pathfindingState.value
        val canModify = if (state.canModifyNavMesh) {
            true
        } else if (!state.loaded) {
            fetchAgentState()
        } else {
            false
        }
        if (!canModify) {
            val ex = PathfindingException(
                error = PathfindingError.PermissionDeniedTerrain,
                message = "You do not have permission to modify terrain walkability",
            )
            session._pathfindingState.update { it.copy(lastError = ex.message, lastErrorReason = ex.error) }
            return Result.failure(ex)
        }
        val capUrl = caps[Caps.CAP_TERRAIN_NAV_MESH_PROPERTIES]?.takeIf { it.isNotBlank() }
            ?: run {
                val ex = PathfindingException(
                    error = PathfindingError.CapabilityUnavailable(Caps.CAP_TERRAIN_NAV_MESH_PROPERTIES),
                    message = "TerrainNavMeshProperties capability is unavailable",
                )
                session._pathfindingState.update { it.copy(lastError = ex.message, lastErrorReason = ex.error) }
                return Result.failure(ex)
            }

        val clamped = walkability.clamped()
        return try {
            val response = session.http.put(
                url = capUrl,
                body = Llsd.toXml(PathfindingLlsdCodec.encodeTerrainWalkability(clamped)).toByteArray(Charsets.UTF_8),
                contentType = "application/llsd+xml",
                headers = llsdHeaders,
                timeoutMs = 30_000,
                maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
            )
            if (!response.ok) {
                throw PathfindingException(
                    error = PathfindingError.HttpError(
                        capabilityName = Caps.CAP_TERRAIN_NAV_MESH_PROPERTIES,
                        statusCode = response.status,
                    ),
                    message = "TerrainNavMeshProperties answered HTTP ${response.status}",
                )
            }
            session._pathfindingState.update { current ->
                val updatedStatus = if (current.navMeshStatus.state == NavMeshStatusState.COMPLETE ||
                    current.navMeshStatus.state == NavMeshStatusState.UNKNOWN
                ) {
                    current.navMeshStatus.copy(state = NavMeshStatusState.PENDING)
                } else {
                    current.navMeshStatus
                }
                current.copy(
                    isAvailable = true,
                    terrainWalkability = clamped,
                    navMeshStatus = updatedStatus,
                    lastError = null,
                    lastErrorReason = null,
                )
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            val ex = t as? PathfindingException ?: PathfindingException(
                error = PathfindingError.TerrainWalkabilityUpdateFailed,
                message = t.message ?: "Failed to update terrain walkability",
                cause = t,
            )
            session._pathfindingState.update { it.copy(lastError = ex.message, lastErrorReason = ex.error) }
            Result.failure(ex)
        }
    }
}
