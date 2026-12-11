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
    val id: String? = null,
    val asset_id: String? = null,
    val name: String? = null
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
    val id: String? = null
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

    suspend fun createLinks(folderId: String, links: List<AisLinkRequest>): List<String> {
        throw AisCapabilityUnavailableException(501, "createLinks not implemented by ${this::class.simpleName}")
    }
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
        return extractIdFromResponse(response.body, folderId)
    }

    override suspend fun moveCategory(folderId: String, targetFolderId: String): String {
        val response = transport.execute(
            method = "MOVE",
            url = "$baseUrl/category/$folderId",
            headers = mapOf("Destination" to "$baseUrl/category/$targetFolderId")
        )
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
        return extractIdFromResponse(response.body, itemId)
    }

    override suspend fun moveItem(itemId: String, targetFolderId: String, newName: String): String {
        val response = transport.execute(
            method = "MOVE",
            url = "$baseUrl/item/$itemId",
            headers = mapOf("Destination" to "$baseUrl/category/$targetFolderId")
        )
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
        return response.statusCode in 200..299
    }

    override suspend fun purgeFolder(folderId: String): Boolean {
        val response = transport.execute(
            method = "DELETE",
            url = "$baseUrl/category/$folderId/children"
        )
        return response.statusCode in 200..299
    }

    override suspend fun deleteItem(itemId: String): Boolean {
        val response = transport.execute(
            method = "DELETE",
            url = "$baseUrl/item/$itemId"
        )
        return response.statusCode in 200..299
    }

    override suspend fun postInventory(folderId: String, jsonPayload: String): String {
        val response = transport.execute(
            method = "POST",
            url = "$baseUrl/category/$folderId",
            body = jsonPayload,
            headers = mapOf("Content-Type" to "application/json")
        )
        return extractIdFromResponse(response.body, folderId)
    }

    override suspend fun createLink(
        folderId: String,
        targetId: String,
        assetType: Int,
        invType: Int,
        name: String,
        description: String,
    ): String = createLinks(
        folderId = folderId,
        links = listOf(
            AisLinkRequest(
                targetId = targetId,
                assetType = assetType,
                invType = invType,
                name = name,
                description = description,
            ),
        ),
    ).first()

    override suspend fun createLinks(folderId: String, links: List<AisLinkRequest>): List<String> {
        if (links.isEmpty()) return emptyList()
        val createdIds = ArrayList<String>(links.size)
        for (chunk in links.chunked(maxLinksPerBatch)) {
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
            createdIds.addAll(extractLinkIdsFromResponse(response.body, chunk))
        }
        return createdIds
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

    private fun extractLinkIdsFromResponse(responseBody: String, requests: List<AisLinkRequest>): List<String> {
        if (requests.isEmpty()) return emptyList()
        if (responseBody.isBlank()) return requests.map { it.targetId }

        val trimmed = responseBody.trimStart()
        val parsed = if (trimmed.startsWith("<")) {
            extractLinksFromLlsdXml(trimmed)
        } else {
            extractLinksFromJson(responseBody)
        }

        if (parsed.isEmpty()) {
            return if (requests.size == 1) {
                listOf(extractIdFromResponse(responseBody, requests[0].targetId))
            } else {
                requests.map { it.targetId }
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
                matched[i] = parsed[matchIdx].linkId
            }
        }

        // Pass 2: positional fallback, then next unused entry, then request.targetId
        for (i in requests.indices) {
            if (matched[i] != null) continue
            val fallbackIdx = when {
                i < parsed.size && !used[i] -> i
                else -> parsed.indices.firstOrNull { !used[it] }
            }
            if (fallbackIdx != null) {
                used[fallbackIdx] = true
                matched[i] = parsed[fallbackIdx].linkId
            } else {
                matched[i] = requests[i].targetId
            }
        }

        return List(requests.size) { matched[it] ?: requests[it].targetId }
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
}
