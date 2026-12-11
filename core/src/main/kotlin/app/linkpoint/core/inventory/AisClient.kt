package app.linkpoint.core.inventory

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.net.Http
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

open class AisHttpException(
    val statusCode: Int,
    message: String,
    cause: Throwable? = null
) : Exception(message, cause)

class AisCapabilityUnavailableException(
    statusCode: Int,
    message: String,
    cause: Throwable? = null
) : AisHttpException(statusCode, message, cause)

@Serializable
data class AisEmbeddedItem(
    val item_id: String? = null,
    val category_id: String? = null,
    val folder_id: String? = null,
    val id: String? = null,
    val asset_id: String? = null,
    val name: String? = null,
    val version: Int? = null,
)

@Serializable
data class AisEmbeddedLink(
    val item_id: String? = null,
    val id: String? = null,
    val target_id: String? = null,
    val linked_id: String? = null,
)

data class AisLinkRequest(
    val targetId: String,
    val assetType: Int = 24,
    val invType: Int = 18,
    val name: String,
    val description: String = "",
)

@Serializable
data class AisEmbeddedPayload(
    val items: List<AisEmbeddedItem>? = null,
    val links: List<AisEmbeddedLink>? = null,
    val categories: List<AisEmbeddedItem>? = null
)

@Serializable
data class AisEmbeddedResponse(
    val _embedded: AisEmbeddedPayload? = null,
    val item_id: String? = null,
    val category_id: String? = null,
    val folder_id: String? = null,
    val id: String? = null,
    val version: Int? = null,
    val _updated_category_versions: Map<String, Int>? = null,
)

/** Result of an AISv3 mutation carrying both the operation value and any updated folder versions. */
data class AisMutationResult<T>(
    val value: T,
    val updatedCategoryVersions: Map<String, Int> = emptyMap(),
)

@Serializable
data class AisItemEmbeddedMap(
    val _embedded: Map<String, JsonElement>? = null
)

interface AisOperations {
    suspend fun copyCategory(folderId: String, targetFolderId: String): String
    suspend fun moveCategory(folderId: String, targetFolderId: String): String
    suspend fun createFolder(parentId: String, name: String, folderType: Int = -1): String
    suspend fun deleteFolder(folderId: String): Boolean
    suspend fun deleteItem(itemId: String): Boolean
    suspend fun postInventory(folderId: String, jsonPayload: String): String

    suspend fun renameFolder(folderId: String, newName: String): String {
        throw AisCapabilityUnavailableException(501, "renameFolder not implemented by ${this::class.simpleName}")
    }

    suspend fun renameItem(itemId: String, newName: String): String {
        throw AisCapabilityUnavailableException(501, "renameItem not implemented by ${this::class.simpleName}")
    }

    suspend fun moveItem(itemId: String, targetFolderId: String, newName: String = ""): String {
        throw AisCapabilityUnavailableException(501, "moveItem not implemented by ${this::class.simpleName}")
    }

    suspend fun copyItem(itemId: String, targetFolderId: String, newName: String = ""): String {
        throw AisCapabilityUnavailableException(501, "copyItem not implemented by ${this::class.simpleName}")
    }

    suspend fun purgeFolder(folderId: String): Boolean {
        throw AisCapabilityUnavailableException(501, "purgeFolder not implemented by ${this::class.simpleName}")
    }

    suspend fun createLink(
        folderId: String,
        targetId: String,
        assetType: Int = 24,
        invType: Int = 18,
        name: String,
        description: String = "",
    ): String {
        throw AisCapabilityUnavailableException(501, "createLink not implemented by ${this::class.simpleName}")
    }

    suspend fun createLinks(folderId: String, links: List<AisLinkRequest>): List<String?> {
        throw AisCapabilityUnavailableException(501, "createLinks not implemented by ${this::class.simpleName}")
    }

    suspend fun createLinksWithVersions(
        folderId: String,
        links: List<AisLinkRequest>,
    ): AisMutationResult<List<String?>> = AisMutationResult(
        createLinks(folderId, links),
    )

    suspend fun createLinkWithVersions(
        folderId: String,
        targetId: String,
        assetType: Int = 24,
        invType: Int = 18,
        name: String,
        description: String = "",
    ): AisMutationResult<String> = AisMutationResult(
        createLink(folderId, targetId, assetType, invType, name, description),
    )

    suspend fun deleteItemWithVersions(itemId: String): AisMutationResult<Boolean> =
        AisMutationResult(deleteItem(itemId))
}

interface AisTransport {
    suspend fun execute(
        method: String,
        url: String,
        body: String? = null,
        headers: Map<String, String> = emptyMap()
    ): AisHttpResponse
}

data class AisHttpResponse(
    val statusCode: Int,
    val body: String
)

class OkHttpAisTransport(
    private val httpClient: (method: String, url: String, body: String?, headers: Map<String, String>) -> AisHttpResponse
) : AisTransport {
    override suspend fun execute(
        method: String,
        url: String,
        body: String?,
        headers: Map<String, String>
    ): AisHttpResponse {
        val response = httpClient(method, url, body, headers)
        if (response.statusCode == 405 || response.statusCode == 501) {
            throw AisCapabilityUnavailableException(
                response.statusCode,
                "WebDAV verb $method unavailable or blocked by grid endpoint: HTTP ${response.statusCode}"
            )
        }
        if (response.statusCode !in 200..299) {
            throw AisHttpException(
                response.statusCode,
                "AIS HTTP $method request failed with status code ${response.statusCode}"
            )
        }
        return response
    }
}

/** Bridges Linkpoint's coroutine [Http] interface into [AisTransport] for live `InventoryAPIv3` capabilities. */
class HttpAisTransport(
    private val http: Http,
    private val timeoutMs: Int = 30_000,
) : AisTransport {
    override suspend fun execute(
        method: String,
        url: String,
        body: String?,
        headers: Map<String, String>,
    ): AisHttpResponse {
        val contentType = headers.entries.firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }?.value
        val extraHeaders = headers.filterKeys { !it.equals("Content-Type", ignoreCase = true) }
        val response = http.request(
            method = method,
            url = url,
            body = body?.toByteArray(Charsets.UTF_8),
            contentType = contentType,
            headers = extraHeaders,
            timeoutMs = timeoutMs,
        )
        if (response.status == 405 || response.status == 501) {
            throw AisCapabilityUnavailableException(
                response.status,
                "WebDAV verb $method unavailable or blocked by grid endpoint: HTTP ${response.status}",
            )
        }
        if (!response.ok) {
            throw AisHttpException(
                response.status,
                "AIS HTTP $method request failed with status code ${response.status}",
            )
        }
        return AisHttpResponse(response.status, response.text)
    }
}

class AisClient(
    private val transport: AisTransport,
    capabilityUrl: String,
    private val maxLinksPerBatch: Int = MAX_LINKS_PER_BATCH,
    private val onFolderVersionsUpdated: ((Map<String, Int>) -> Unit)? = null,
) : AisOperations {

    companion object {
        const val MAX_LINKS_PER_BATCH = 50
    }

    init {
        require(maxLinksPerBatch > 0) { "maxLinksPerBatch must be positive, got $maxLinksPerBatch" }
    }

    private val baseUrl: String = capabilityUrl.trimEnd('/')

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    override suspend fun copyCategory(folderId: String, targetFolderId: String): String {
        val response = transport.execute(
            method = "COPY",
            url = "$baseUrl/category/$folderId",
            headers = mapOf("Destination" to "$baseUrl/category/$targetFolderId")
        )
        notifyFolderVersions(response.body, targetFolderId)
        return extractIdFromResponse(response.body, folderId)
    }

    override suspend fun moveCategory(folderId: String, targetFolderId: String): String {
        val response = transport.execute(
            method = "MOVE",
            url = "$baseUrl/category/$folderId",
            headers = mapOf("Destination" to "$baseUrl/category/$targetFolderId")
        )
        notifyFolderVersions(response.body, targetFolderId)
        return extractIdFromResponse(response.body, folderId)
    }

    override suspend fun createFolder(parentId: String, name: String, folderType: Int): String {
        val bodyPayload = buildJsonObject {
            put("name", name)
            put("folder_type", folderType)
            put("type_default", folderType)
            put("parent_id", parentId)
        }.toString()
        val response = transport.execute(
            method = "POST",
            url = "$baseUrl/category/$parentId",
            body = bodyPayload,
            headers = mapOf("Content-Type" to "application/json")
        )
        notifyFolderVersions(response.body, parentId)
        val createdId = extractIdFromResponse(response.body, "")
        if (createdId.isBlank() || createdId.equals(parentId, ignoreCase = true)) {
            throw AisHttpException(response.statusCode, "AIS folder creation response did not include a new folder ID")
        }
        return createdId
    }

    override suspend fun renameFolder(folderId: String, newName: String): String {
        val bodyPayload = buildJsonObject {
            put("name", newName)
        }.toString()
        val response = transport.execute(
            method = "PATCH",
            url = "$baseUrl/category/$folderId",
            body = bodyPayload,
            headers = mapOf("Content-Type" to "application/json")
        )
        notifyFolderVersions(response.body, folderId)
        return extractIdFromResponse(response.body, folderId)
    }

    override suspend fun renameItem(itemId: String, newName: String): String {
        val bodyPayload = buildJsonObject {
            put("name", newName)
        }.toString()
        val response = transport.execute(
            method = "PATCH",
            url = "$baseUrl/item/$itemId",
            body = bodyPayload,
            headers = mapOf("Content-Type" to "application/json")
        )
        notifyFolderVersions(response.body)
        return extractIdFromResponse(response.body, itemId)
    }

    override suspend fun moveItem(itemId: String, targetFolderId: String, newName: String): String {
        val response = transport.execute(
            method = "MOVE",
            url = "$baseUrl/item/$itemId",
            headers = mapOf("Destination" to "$baseUrl/category/$targetFolderId")
        )
        notifyFolderVersions(response.body, targetFolderId)
        val resolvedId = extractIdFromResponse(response.body, itemId)
        if (newName.isNotBlank()) {
            renameItem(resolvedId, newName)
        }
        return resolvedId
    }

    override suspend fun copyItem(itemId: String, targetFolderId: String, newName: String): String {
        val response = transport.execute(
            method = "COPY",
            url = "$baseUrl/item/$itemId",
            headers = mapOf("Destination" to "$baseUrl/category/$targetFolderId")
        )
        notifyFolderVersions(response.body, targetFolderId)
        val copiedId = extractIdFromResponse(response.body, "")
        val resolvedId = copiedId.ifBlank { itemId }
        if (newName.isNotBlank() && copiedId.isNotBlank() && !copiedId.equals(itemId, ignoreCase = true)) {
            renameItem(copiedId, newName)
        }
        return resolvedId
    }

    override suspend fun deleteFolder(folderId: String): Boolean {
        val response = transport.execute(
            method = "DELETE",
            url = "$baseUrl/category/$folderId"
        )
        notifyFolderVersions(response.body, folderId)
        return response.statusCode in 200..299
    }

    override suspend fun purgeFolder(folderId: String): Boolean {
        val response = transport.execute(
            method = "DELETE",
            url = "$baseUrl/category/$folderId/children"
        )
        notifyFolderVersions(response.body, folderId)
        return response.statusCode in 200..299
    }

    override suspend fun deleteItem(itemId: String): Boolean =
        deleteItemWithVersions(itemId).value

    override suspend fun deleteItemWithVersions(itemId: String): AisMutationResult<Boolean> {
        val response = transport.execute(
            method = "DELETE",
            url = "$baseUrl/item/$itemId"
        )
        val versions = extractUpdatedCategoryVersions(response.body)
        if (versions.isNotEmpty()) {
            onFolderVersionsUpdated?.invoke(versions)
        }
        return AisMutationResult(response.statusCode in 200..299, versions)
    }

    override suspend fun postInventory(folderId: String, jsonPayload: String): String {
        val response = transport.execute(
            method = "POST",
            url = "$baseUrl/category/$folderId",
            body = jsonPayload,
            headers = mapOf("Content-Type" to "application/json")
        )
        notifyFolderVersions(response.body, folderId)
        return extractIdFromResponse(response.body, folderId)
    }

    override suspend fun createLink(
        folderId: String,
        targetId: String,
        assetType: Int,
        invType: Int,
        name: String,
        description: String,
    ): String = createLinkWithVersions(folderId, targetId, assetType, invType, name, description).value

    override suspend fun createLinkWithVersions(
        folderId: String,
        targetId: String,
        assetType: Int,
        invType: Int,
        name: String,
        description: String,
    ): AisMutationResult<String> {
        val (statusCode, result) = postLinkChunk(
            folderId = folderId,
            chunk = listOf(
                AisLinkRequest(
                    targetId = targetId,
                    assetType = assetType,
                    invType = invType,
                    name = name,
                    description = description,
                ),
            ),
        )
        val linkId = result.value.firstOrNull()
        if (linkId.isNullOrBlank() || linkId.equals(targetId, ignoreCase = true)) {
            throw AisHttpException(statusCode, "AIS link creation response did not include a new link ID")
        }
        return AisMutationResult(linkId, result.updatedCategoryVersions)
    }

    override suspend fun createLinks(folderId: String, links: List<AisLinkRequest>): List<String?> =
        createLinksWithVersions(folderId, links).value

    override suspend fun createLinksWithVersions(
        folderId: String,
        links: List<AisLinkRequest>,
    ): AisMutationResult<List<String?>> {
        if (links.isEmpty()) return AisMutationResult(emptyList())
        val createdIds = ArrayList<String?>(links.size)
        val updatedVersions = LinkedHashMap<String, Int>()
        for (chunk in links.chunked(maxLinksPerBatch)) {
            val (_, chunkResult) = postLinkChunk(folderId, chunk)
            createdIds.addAll(chunkResult.value)
            for ((catId, ver) in chunkResult.updatedCategoryVersions) {
                val existing = updatedVersions[catId]
                if (existing == null || ver > existing) {
                    updatedVersions[catId] = ver
                }
            }
        }
        return AisMutationResult(createdIds, updatedVersions)
    }

    private suspend fun postLinkChunk(
        folderId: String,
        chunk: List<AisLinkRequest>,
    ): Pair<Int, AisMutationResult<List<String?>>> {
        val linkEntries = chunk.map { req ->
            buildJsonObject {
                put("linked_id", req.targetId)
                put("type", req.assetType)
                put("inv_type", req.invType)
                put("name", req.name)
                put("desc", req.description)
            }
        }
        val bodyPayload = buildJsonObject {
            put("links", JsonArray(linkEntries))
        }.toString()
        val response = transport.execute(
            method = "POST",
            url = "$baseUrl/category/$folderId",
            body = bodyPayload,
            headers = mapOf("Content-Type" to "application/json"),
        )
        val ids = extractLinkIdsFromResponse(response.body, folderId, chunk)
        val versions = extractUpdatedCategoryVersions(response.body, defaultFolderId = folderId)
        if (versions.isNotEmpty()) {
            onFolderVersionsUpdated?.invoke(versions)
        }
        return response.statusCode to AisMutationResult(ids, versions)
    }

    /**
     * Extract folder UUID -> version mappings from an AISv3 JSON or LLSD XML response body.
     * Delegates to [extractUpdatedCategoryVersions].
     */
    fun extractFolderVersions(responseBody: String, fallbackFolderId: String? = null): Map<String, Int> =
        extractUpdatedCategoryVersions(responseBody, defaultFolderId = fallbackFolderId)

    private fun notifyFolderVersions(responseBody: String, fallbackFolderId: String? = null) {
        val cb = onFolderVersionsUpdated ?: return
        val versions = extractUpdatedCategoryVersions(responseBody, defaultFolderId = fallbackFolderId)
        if (versions.isNotEmpty()) {
            cb(versions)
        }
    }

    fun parseEmbeddedPayload(responseBody: String): AisEmbeddedResponse {
        if (responseBody.isBlank()) return AisEmbeddedResponse()
        return try {
            json.decodeFromString<AisEmbeddedResponse>(responseBody)
        } catch (e: Exception) {
            AisEmbeddedResponse()
        }
    }

    private fun extractIdFromResponse(responseBody: String, fallbackId: String): String {
        if (responseBody.isBlank()) return fallbackId
        val trimmed = responseBody.trimStart()
        if (trimmed.startsWith("<")) {
            extractIdFromLlsdXml(trimmed)?.let { return it }
        }
        val decoded = parseEmbeddedPayload(responseBody)
        decoded.item_id?.takeIf { it.isNotEmpty() }?.let { return it }
        decoded.category_id?.takeIf { it.isNotEmpty() }?.let { return it }
        decoded.id?.takeIf { it.isNotEmpty() }?.let { return it }

        decoded._embedded?.let { embedded ->
            embedded.items?.firstOrNull()?.let { item ->
                item.item_id?.takeIf { it.isNotEmpty() }?.let { return it }
                item.id?.takeIf { it.isNotEmpty() }?.let { return it }
            }
            embedded.links?.firstOrNull()?.let { link ->
                link.item_id?.takeIf { it.isNotEmpty() }?.let { return it }
                link.id?.takeIf { it.isNotEmpty() }?.let { return it }
            }
            embedded.categories?.firstOrNull()?.let { cat ->
                cat.category_id?.takeIf { it.isNotEmpty() }?.let { return it }
                cat.id?.takeIf { it.isNotEmpty() }?.let { return it }
                cat.item_id?.takeIf { it.isNotEmpty() }?.let { return it }
            }
        }

        // Try map-based decoding fallback for custom vendor formats
        return try {
            val mapResponse = json.decodeFromString<AisItemEmbeddedMap>(responseBody)
            mapResponse._embedded?.let { map ->
                for ((_, element) in map) {
                    if (element is JsonArray) {
                        for (item in element) {
                            val obj = item.jsonObject
                            val idVal = obj["item_id"]?.jsonPrimitive?.content
                                ?: obj["category_id"]?.jsonPrimitive?.content
                                ?: obj["id"]?.jsonPrimitive?.content
                                ?: obj["asset_id"]?.jsonPrimitive?.content
                            if (!idVal.isNullOrEmpty()) return idVal
                        }
                    } else if (element is kotlinx.serialization.json.JsonObject) {
                        for ((key, child) in element) {
                            if (child is kotlinx.serialization.json.JsonObject) {
                                val idVal = child["category_id"]?.jsonPrimitive?.content
                                    ?: child["item_id"]?.jsonPrimitive?.content
                                    ?: child["id"]?.jsonPrimitive?.content
                                    ?: key.takeIf { it.isNotEmpty() }
                                if (!idVal.isNullOrEmpty()) return idVal
                            }
                        }
                    }
                }
            }
            fallbackId
        } catch (e: Exception) {
            fallbackId
        }
    }

    private fun extractIdFromLlsdXml(xml: String): String? = runCatching {
        val root = Llsd.parseXml(xml.toByteArray(Charsets.UTF_8)).asLlsdMap() ?: return null
        for (key in listOf("category_id", "item_id", "folder_id", "id")) {
            root[key]?.toString()?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        val embedded = root["_embedded"].asLlsdMap() ?: return null
        for (groupKey in listOf("categories", "items", "links")) {
            val group = embedded[groupKey]
            when {
                group is List<*> -> {
                    val first = group.firstOrNull().asLlsdMap()
                    for (key in listOf("category_id", "item_id", "folder_id", "id")) {
                        first?.get(key)?.toString()?.takeIf { it.isNotEmpty() }?.let { return it }
                    }
                }
                group is Map<*, *> -> {
                    for ((mapKey, entryVal) in group) {
                        val entry = entryVal.asLlsdMap()
                        for (key in listOf("category_id", "item_id", "folder_id", "id")) {
                            entry?.get(key)?.toString()?.takeIf { it.isNotEmpty() }?.let { return it }
                        }
                        mapKey?.toString()?.takeIf { it.isNotEmpty() }?.let { return it }
                    }
                }
            }
        }
        null
    }.getOrNull()

    private data class ParsedLinkEntry(
        val linkId: String,
        val targetId: String?,
    )

    private fun extractLinkIdsFromResponse(
        responseBody: String,
        folderId: String,
        requests: List<AisLinkRequest>,
    ): List<String?> {
        if (requests.isEmpty()) return emptyList()
        if (responseBody.isBlank()) return List(requests.size) { null }

        fun isValidLinkId(candidate: String?, targetId: String): Boolean =
            !candidate.isNullOrBlank() &&
                !candidate.equals(folderId, ignoreCase = true) &&
                !candidate.equals(targetId, ignoreCase = true)

        val trimmed = responseBody.trimStart()
        val parsed = if (trimmed.startsWith("<")) {
            extractLinksFromLlsdXml(trimmed)
        } else {
            extractLinksFromJson(responseBody)
        }

        if (parsed.isEmpty()) {
            return if (requests.size == 1) {
                val extracted = extractIdFromResponse(responseBody, "")
                listOf(extracted.takeIf { isValidLinkId(it, requests[0].targetId) })
            } else {
                List(requests.size) { null }
            }
        }

        val used = BooleanArray(parsed.size)
        val matched = arrayOfNulls<String>(requests.size)

        // Pass 1: match by target_id / linked_id (case-insensitive)
        for (i in requests.indices) {
            val wantedTarget = requests[i].targetId
            val matchIdx = parsed.indices.firstOrNull { idx ->
                !used[idx] && parsed[idx].targetId?.equals(wantedTarget, ignoreCase = true) == true
            }
            if (matchIdx != null) {
                used[matchIdx] = true
                matched[i] = parsed[matchIdx].linkId.takeIf { isValidLinkId(it, wantedTarget) }
            }
        }

        // Pass 2: positional fallback, then next unused entry; never fall back to request.targetId
        for (i in requests.indices) {
            if (matched[i] != null) continue
            val fallbackIdx = when {
                i < parsed.size && !used[i] -> i
                else -> parsed.indices.firstOrNull { !used[it] }
            }
            if (fallbackIdx != null) {
                used[fallbackIdx] = true
                matched[i] = parsed[fallbackIdx].linkId.takeIf { isValidLinkId(it, requests[i].targetId) }
            }
        }

        return matched.toList()
    }

    private fun extractLinksFromJson(responseBody: String): List<ParsedLinkEntry> {
        val entries = mutableListOf<ParsedLinkEntry>()
        val decoded = parseEmbeddedPayload(responseBody)
        decoded._embedded?.links?.forEach { link ->
            val linkId = link.item_id?.takeIf { it.isNotEmpty() }
                ?: link.id?.takeIf { it.isNotEmpty() }
                ?: return@forEach
            val targetId = link.target_id?.takeIf { it.isNotEmpty() }
                ?: link.linked_id?.takeIf { it.isNotEmpty() }
            entries += ParsedLinkEntry(linkId = linkId, targetId = targetId)
        }
        if (entries.isNotEmpty()) return entries

        // Handle _embedded.links represented as a UUID-keyed JSON object map (HAL/AISv3 format)
        runCatching {
            val mapResponse = json.decodeFromString<AisItemEmbeddedMap>(responseBody)
            val linksElem = mapResponse._embedded?.get("links") ?: return@runCatching
            when (linksElem) {
                is JsonArray -> {
                    for (item in linksElem) {
                        val obj = item as? JsonObject ?: continue
                        val linkId = obj["item_id"]?.jsonPrimitive?.content?.takeIf { it.isNotEmpty() }
                            ?: obj["id"]?.jsonPrimitive?.content?.takeIf { it.isNotEmpty() }
                            ?: continue
                        val targetId = obj["target_id"]?.jsonPrimitive?.content?.takeIf { it.isNotEmpty() }
                            ?: obj["linked_id"]?.jsonPrimitive?.content?.takeIf { it.isNotEmpty() }
                        entries += ParsedLinkEntry(linkId = linkId, targetId = targetId)
                    }
                }
                is JsonObject -> {
                    for ((key, child) in linksElem) {
                        val obj = child as? JsonObject ?: continue
                        val linkId = obj["item_id"]?.jsonPrimitive?.content?.takeIf { it.isNotEmpty() }
                            ?: obj["id"]?.jsonPrimitive?.content?.takeIf { it.isNotEmpty() }
                            ?: key.takeIf { it.isNotEmpty() }
                            ?: continue
                        val targetId = obj["target_id"]?.jsonPrimitive?.content?.takeIf { it.isNotEmpty() }
                            ?: obj["linked_id"]?.jsonPrimitive?.content?.takeIf { it.isNotEmpty() }
                        entries += ParsedLinkEntry(linkId = linkId, targetId = targetId)
                    }
                }
                else -> Unit
            }
        }
        return entries
    }

    private fun extractLinksFromLlsdXml(xml: String): List<ParsedLinkEntry> = runCatching {
        val root = Llsd.parseXml(xml.toByteArray(Charsets.UTF_8)).asLlsdMap() ?: return emptyList()
        val embedded = root["_embedded"].asLlsdMap() ?: return emptyList()
        val linksGroup = embedded["links"] ?: return emptyList()
        val entries = mutableListOf<ParsedLinkEntry>()
        when (linksGroup) {
            is List<*> -> {
                for (elem in linksGroup) {
                    val map = elem.asLlsdMap() ?: continue
                    val linkId = map["item_id"]?.toString()?.takeIf { it.isNotEmpty() }
                        ?: map["id"]?.toString()?.takeIf { it.isNotEmpty() }
                        ?: continue
                    val targetId = map["target_id"]?.toString()?.takeIf { it.isNotEmpty() }
                        ?: map["linked_id"]?.toString()?.takeIf { it.isNotEmpty() }
                    entries += ParsedLinkEntry(linkId = linkId, targetId = targetId)
                }
            }
            is Map<*, *> -> {
                for ((mapKey, entryVal) in linksGroup) {
                    val map = entryVal.asLlsdMap()
                    val linkId = map?.get("item_id")?.toString()?.takeIf { it.isNotEmpty() }
                        ?: map?.get("id")?.toString()?.takeIf { it.isNotEmpty() }
                        ?: mapKey?.toString()?.takeIf { it.isNotEmpty() }
                        ?: continue
                    val targetId = map?.get("target_id")?.toString()?.takeIf { it.isNotEmpty() }
                        ?: map?.get("linked_id")?.toString()?.takeIf { it.isNotEmpty() }
                    entries += ParsedLinkEntry(linkId = linkId, targetId = targetId)
                }
            }
        }
        entries
    }.getOrDefault(emptyList())

    /**
     * Extract updated folder versions from an AISv3 JSON or LLSD XML response body.
     * Supports `_updated_category_versions`, top-level `version` (paired with `category_id`/`folder_id`
     * or [defaultFolderId]), and `_embedded.categories` entries carrying `version`.
     */
    fun extractUpdatedCategoryVersions(
        responseBody: String,
        defaultFolderId: String? = null,
    ): Map<String, Int> {
        if (responseBody.isBlank()) return emptyMap()
        val trimmed = responseBody.trimStart()
        return if (trimmed.startsWith("<")) {
            extractUpdatedCategoryVersionsFromLlsdXml(trimmed, defaultFolderId)
        } else {
            extractUpdatedCategoryVersionsFromJson(trimmed, defaultFolderId)
        }
    }

    private fun extractUpdatedCategoryVersionsFromJson(
        body: String,
        defaultFolderId: String?,
    ): Map<String, Int> {
        val result = LinkedHashMap<String, Int>()
        val decoded = parseEmbeddedPayload(body)
        decoded._updated_category_versions?.forEach { (id, ver) ->
            if (id.isNotBlank()) result[id] = ver
        }
        decoded._embedded?.categories?.forEach { cat ->
            val catId = cat.category_id ?: cat.id
            val ver = cat.version
            if (!catId.isNullOrBlank() && ver != null) {
                result[catId] = ver
            }
        }
        if (decoded.version != null) {
            val targetFolder = decoded.category_id?.takeIf { it.isNotBlank() }
                ?: defaultFolderId?.takeIf { it.isNotBlank() }
            if (targetFolder != null && targetFolder !in result) {
                result[targetFolder] = decoded.version
            }
        }
        // Fallback for dynamic JSON object shapes (e.g. `_embedded.categories` as a UUID-keyed map).
        try {
            val root = json.parseToJsonElement(body).jsonObject
            (root["_updated_category_versions"] as? kotlinx.serialization.json.JsonObject)?.forEach { (id, elem) ->
                val ver = elem.jsonPrimitive.content.toIntOrNull()
                if (id.isNotBlank() && ver != null) result[id] = ver
            }
            val topVersion = root["version"]?.jsonPrimitive?.content?.toIntOrNull()
            if (topVersion != null) {
                val targetFolder = root["category_id"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                    ?: root["folder_id"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                    ?: defaultFolderId?.takeIf { it.isNotBlank() }
                if (targetFolder != null && targetFolder !in result) {
                    result[targetFolder] = topVersion
                }
            }
            val embedded = root["_embedded"] as? kotlinx.serialization.json.JsonObject
            when (val cats = embedded?.get("categories")) {
                is JsonArray -> {
                    for (entry in cats) {
                        val obj = entry as? kotlinx.serialization.json.JsonObject ?: continue
                        val catId = obj["category_id"]?.jsonPrimitive?.content
                            ?: obj["folder_id"]?.jsonPrimitive?.content
                            ?: obj["id"]?.jsonPrimitive?.content
                        val ver = obj["version"]?.jsonPrimitive?.content?.toIntOrNull()
                        if (!catId.isNullOrBlank() && ver != null) result[catId] = ver
                    }
                }
                is kotlinx.serialization.json.JsonObject -> {
                    for ((key, child) in cats) {
                        val obj = child as? kotlinx.serialization.json.JsonObject ?: continue
                        val catId = obj["category_id"]?.jsonPrimitive?.content
                            ?: obj["folder_id"]?.jsonPrimitive?.content
                            ?: obj["id"]?.jsonPrimitive?.content
                            ?: key
                        val ver = obj["version"]?.jsonPrimitive?.content?.toIntOrNull()
                        if (catId.isNotBlank() && ver != null) result[catId] = ver
                    }
                }
                else -> Unit
            }
        } catch (_: Exception) {
            // Keep any versions extracted by typed decoding above.
        }
        return result
    }

    private fun extractUpdatedCategoryVersionsFromLlsdXml(
        xml: String,
        defaultFolderId: String?,
    ): Map<String, Int> = runCatching {
        val result = LinkedHashMap<String, Int>()
        val root = Llsd.parseXml(xml.toByteArray(Charsets.UTF_8)).asLlsdMap() ?: return emptyMap()
        root["_updated_category_versions"].asLlsdMap()?.forEach { (id, v) ->
            val ver = (v as? Number)?.toInt() ?: v?.toString()?.toIntOrNull()
            if (id.isNotBlank() && ver != null) result[id] = ver
        }
        val embedded = root["_embedded"].asLlsdMap()
        when (val cats = embedded?.get("categories")) {
            is List<*> -> {
                for (entryVal in cats) {
                    val entry = entryVal.asLlsdMap() ?: continue
                    val catId = entry["category_id"]?.toString()
                        ?: entry["folder_id"]?.toString()
                        ?: entry["id"]?.toString()
                    val ver = (entry["version"] as? Number)?.toInt() ?: entry["version"]?.toString()?.toIntOrNull()
                    if (!catId.isNullOrBlank() && ver != null) result[catId] = ver
                }
            }
            is Map<*, *> -> {
                for ((mapKey, entryVal) in cats) {
                    val entry = entryVal.asLlsdMap() ?: continue
                    val catId = entry["category_id"]?.toString()
                        ?: entry["folder_id"]?.toString()
                        ?: entry["id"]?.toString()
                        ?: mapKey?.toString()
                    val ver = (entry["version"] as? Number)?.toInt() ?: entry["version"]?.toString()?.toIntOrNull()
                    if (!catId.isNullOrBlank() && ver != null) result[catId] = ver
                }
            }
        }
        val topVersion = (root["version"] as? Number)?.toInt() ?: root["version"]?.toString()?.toIntOrNull()
        if (topVersion != null) {
            val targetFolder = root["category_id"]?.toString()?.takeIf { it.isNotBlank() }
                ?: root["folder_id"]?.toString()?.takeIf { it.isNotBlank() }
                ?: defaultFolderId?.takeIf { it.isNotBlank() }
            if (targetFolder != null && targetFolder !in result) {
                result[targetFolder] = topVersion
            }
        }
        result
    }.getOrDefault(emptyMap())
}
