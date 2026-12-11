package app.linkpoint.core.inventory

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.net.Http
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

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
    val target_id: String? = null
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
    capabilityUrl: String
) : AisOperations {

    private val baseUrl: String = capabilityUrl.trimEnd('/')

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    override suspend fun copyCategory(folderId: String, targetFolderId: String): String {
        throw AisCapabilityUnavailableException(
            501,
            "AISv3 does not support copying inventory categories ($folderId -> $targetFolderId).",
        )
    }

    override suspend fun moveCategory(folderId: String, targetFolderId: String): String {
        val bodyPayload = Llsd.toXml(
            mapOf("parent_id" to parseUuidOrString(targetFolderId)),
        )
        val response = transport.execute(
            method = "PATCH",
            url = "$baseUrl/category/$folderId",
            body = bodyPayload,
            headers = mapOf("Content-Type" to CONTENT_TYPE_LLSD_XML),
        )
        return extractIdFromResponse(response.body, folderId)
    }

    override suspend fun createFolder(parentId: String, name: String, folderType: Int): String {
        val tid = UUID.randomUUID().toString()
        val bodyPayload = Llsd.toXml(
            mapOf(
                "categories" to listOf(
                    mapOf(
                        "name" to name,
                        "type_default" to folderType,
                    ),
                ),
            ),
        )
        val response = transport.execute(
            method = "POST",
            url = "$baseUrl/category/$parentId?tid=$tid",
            body = bodyPayload,
            headers = mapOf("Content-Type" to CONTENT_TYPE_LLSD_XML),
        )
        val createdId = extractIdFromResponse(response.body, "")
        if (createdId.isBlank() || createdId.equals(parentId, ignoreCase = true)) {
            throw AisHttpException(response.statusCode, "AIS folder creation response did not include a new folder ID")
        }
        return createdId
    }

    override suspend fun renameFolder(folderId: String, newName: String): String {
        val bodyPayload = Llsd.toXml(mapOf("name" to newName))
        val response = transport.execute(
            method = "PATCH",
            url = "$baseUrl/category/$folderId",
            body = bodyPayload,
            headers = mapOf("Content-Type" to CONTENT_TYPE_LLSD_XML),
        )
        return extractIdFromResponse(response.body, folderId)
    }

    override suspend fun renameItem(itemId: String, newName: String): String {
        val bodyPayload = Llsd.toXml(mapOf("name" to newName))
        val response = transport.execute(
            method = "PATCH",
            url = "$baseUrl/item/$itemId",
            body = bodyPayload,
            headers = mapOf("Content-Type" to CONTENT_TYPE_LLSD_XML),
        )
        return extractIdFromResponse(response.body, itemId)
    }

    override suspend fun moveItem(itemId: String, targetFolderId: String, newName: String): String {
        val fields = LinkedHashMap<String, Any>().apply {
            put("parent_id", parseUuidOrString(targetFolderId))
            if (newName.isNotBlank()) {
                put("name", newName)
            }
        }
        val bodyPayload = Llsd.toXml(fields)
        val response = transport.execute(
            method = "PATCH",
            url = "$baseUrl/item/$itemId",
            body = bodyPayload,
            headers = mapOf("Content-Type" to CONTENT_TYPE_LLSD_XML),
        )
        return extractIdFromResponse(response.body, itemId)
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
        val tid = UUID.randomUUID().toString()
        val bodyPayload = normalizePayloadToLlsdXml(jsonPayload)
        val response = transport.execute(
            method = "POST",
            url = "$baseUrl/category/$folderId?tid=$tid",
            body = bodyPayload,
            headers = mapOf("Content-Type" to CONTENT_TYPE_LLSD_XML),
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
    ): String {
        val tid = UUID.randomUUID().toString()
        val bodyPayload = Llsd.toXml(
            mapOf(
                "links" to listOf(
                    mapOf(
                        "linked_id" to parseUuidOrString(targetId),
                        "type" to assetType,
                        "inv_type" to invType,
                        "name" to name,
                        "desc" to description,
                    ),
                ),
            ),
        )
        val response = transport.execute(
            method = "POST",
            url = "$baseUrl/category/$folderId?tid=$tid",
            body = bodyPayload,
            headers = mapOf("Content-Type" to CONTENT_TYPE_LLSD_XML),
        )
        return extractIdFromResponse(response.body, targetId)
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
        decoded._embedded?.let { embedded ->
            embedded.categories?.forEach { cat ->
                cat.category_id?.takeIf { it.isNotEmpty() }?.let { return it }
                cat.id?.takeIf { it.isNotEmpty() }?.let { return it }
                cat.item_id?.takeIf { it.isNotEmpty() }?.let { return it }
            }
            embedded.links?.forEach { link ->
                link.item_id?.takeIf { it.isNotEmpty() }?.let { return it }
                link.id?.takeIf { it.isNotEmpty() }?.let { return it }
            }
            embedded.items?.forEach { item ->
                item.item_id?.takeIf { it.isNotEmpty() }?.let { return it }
                item.id?.takeIf { it.isNotEmpty() }?.let { return it }
            }
        }

        // Check map-based _embedded (e.g. UUID-keyed maps or custom vendor keys) before root IDs.
        try {
            val mapResponse = json.decodeFromString<AisItemEmbeddedMap>(responseBody)
            mapResponse._embedded?.let { map ->
                val orderedKeys = EMBEDDED_GROUP_KEYS.filter { it in map } +
                    map.keys.filter { it !in EMBEDDED_GROUP_KEYS }
                for (groupKey in orderedKeys) {
                    val element = map[groupKey] ?: continue
                    extractIdFromJsonElement(element)?.let { return it }
                }
            }
        } catch (_: Exception) {
            // Fall through to root-level ID extraction.
        }

        decoded.item_id?.takeIf { it.isNotEmpty() }?.let { return it }
        decoded.category_id?.takeIf { it.isNotEmpty() }?.let { return it }
        decoded.id?.takeIf { it.isNotEmpty() }?.let { return it }

        // Root-level fallback if typed AisEmbeddedResponse decode failed (e.g. map-shaped _embedded was empty).
        try {
            val rootObj = json.parseToJsonElement(responseBody).jsonObject
            for (key in ROOT_ID_KEYS) {
                val idVal = (rootObj[key] as? JsonPrimitive)?.content
                if (!idVal.isNullOrEmpty()) return idVal
            }
        } catch (_: Exception) {
            // Ignore non-JSON bodies.
        }

        return fallbackId
    }

    private fun extractIdFromJsonElement(element: JsonElement): String? {
        if (element is JsonArray) {
            for (item in element) {
                val obj = item as? JsonObject ?: continue
                val idVal = (obj["category_id"] as? JsonPrimitive)?.content
                    ?: (obj["item_id"] as? JsonPrimitive)?.content
                    ?: (obj["id"] as? JsonPrimitive)?.content
                    ?: (obj["asset_id"] as? JsonPrimitive)?.content
                if (!idVal.isNullOrEmpty()) return idVal
            }
        } else if (element is JsonObject) {
            for ((key, child) in element) {
                if (child is JsonObject) {
                    val idVal = (child["category_id"] as? JsonPrimitive)?.content
                        ?: (child["item_id"] as? JsonPrimitive)?.content
                        ?: (child["id"] as? JsonPrimitive)?.content
                        ?: key.takeIf { it.isNotEmpty() }
                    if (!idVal.isNullOrEmpty()) return idVal
                }
            }
        }
        return null
    }

    private fun extractIdFromLlsdXml(xml: String): String? = runCatching {
        val root = Llsd.parseXml(xml.toByteArray(Charsets.UTF_8)).asLlsdMap() ?: return null
        val embedded = root["_embedded"].asLlsdMap()
        if (embedded != null) {
            for (groupKey in EMBEDDED_GROUP_KEYS) {
                val group = embedded[groupKey]
                when (group) {
                    is List<*> -> {
                        for (entryVal in group) {
                            val entry = entryVal.asLlsdMap() ?: continue
                            for (key in ROOT_ID_KEYS) {
                                entry[key]?.toString()?.takeIf { it.isNotEmpty() }?.let { return it }
                            }
                        }
                    }
                    is Map<*, *> -> {
                        for ((mapKey, entryVal) in group) {
                            val entry = entryVal.asLlsdMap()
                            for (key in ROOT_ID_KEYS) {
                                entry?.get(key)?.toString()?.takeIf { it.isNotEmpty() }?.let { return it }
                            }
                            mapKey?.toString()?.takeIf { it.isNotEmpty() }?.let { return it }
                        }
                    }
                }
            }
        }
        for (key in ROOT_ID_KEYS) {
            root[key]?.toString()?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        null
    }.getOrNull()

    private fun parseUuidOrString(value: String): Any =
        runCatching { UUID.fromString(value) }.getOrDefault(value)

    private fun normalizePayloadToLlsdXml(payload: String): String {
        val trimmed = payload.trimStart()
        if (trimmed.startsWith("<")) return payload
        return runCatching {
            val element = json.parseToJsonElement(payload)
            Llsd.toXml(jsonElementToLlsd(element))
        }.getOrElse {
            Llsd.toXml(payload)
        }
    }

    private fun jsonElementToLlsd(element: JsonElement): Any? = when (element) {
        is JsonNull -> null
        is JsonPrimitive -> {
            if (element.isString) {
                element.content
            } else {
                element.booleanOrNull
                    ?: element.intOrNull
                    ?: element.longOrNull
                    ?: element.doubleOrNull
                    ?: element.content
            }
        }
        is JsonArray -> element.map { jsonElementToLlsd(it) }
        is JsonObject -> element.entries.associate { (k, v) -> k to jsonElementToLlsd(v) }
    }

    companion object {
        const val CONTENT_TYPE_LLSD_XML = "application/llsd+xml"
        private val EMBEDDED_GROUP_KEYS = listOf("categories", "links", "items")
        private val ROOT_ID_KEYS = listOf("category_id", "item_id", "folder_id", "id")
    }
}
