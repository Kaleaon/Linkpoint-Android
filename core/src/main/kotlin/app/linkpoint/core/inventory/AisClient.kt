package app.linkpoint.core.inventory

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdList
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
import kotlinx.serialization.json.jsonPrimitive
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

    companion object {
        const val CONTENT_TYPE_LLSD_XML = "application/llsd+xml"
    }

    private fun llsdHeaders(): Map<String, String> = mapOf("Content-Type" to CONTENT_TYPE_LLSD_XML)

    private fun llsdUuidOrString(value: String): Any =
        runCatching { UUID.fromString(value) }.getOrDefault(value)

    private fun jsonElementToLlsd(element: JsonElement): Any? = when (element) {
        is JsonNull -> null
        is JsonPrimitive -> {
            if (element.isString) {
                element.content
            } else {
                element.booleanOrNull
                    ?: element.intOrNull
                    ?: element.longOrNull?.toInt()
                    ?: element.doubleOrNull
                    ?: element.content
            }
        }
        is JsonObject -> element.entries.associate { (k, v) -> k to jsonElementToLlsd(v) }
        is JsonArray -> element.map { jsonElementToLlsd(it) }
    }

    private fun toLlsdXmlBody(payload: String): String {
        val trimmed = payload.trimStart()
        if (trimmed.startsWith("<?xml") || trimmed.startsWith("<llsd")) {
            return payload
        }
        val parsed = runCatching { json.parseToJsonElement(payload) }.getOrNull()
        return if (parsed != null) {
            Llsd.toXml(jsonElementToLlsd(parsed))
        } else {
            Llsd.toXml(payload)
        }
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
        val bodyPayload = Llsd.toXml(
            mapOf("parent_id" to llsdUuidOrString(targetFolderId))
        )
        val response = transport.execute(
            method = "PATCH",
            url = "$baseUrl/category/$folderId",
            body = bodyPayload,
            headers = llsdHeaders()
        )
        return extractIdFromResponse(response.body, folderId)
    }

    override suspend fun createFolder(parentId: String, name: String, folderType: Int): String {
        val bodyPayload = Llsd.toXml(
            mapOf(
                "categories" to listOf(
                    mapOf(
                        "name" to name,
                        "folder_type" to folderType,
                        "type_default" to folderType,
                        "parent_id" to llsdUuidOrString(parentId)
                    )
                )
            )
        )
        val response = transport.execute(
            method = "POST",
            url = "$baseUrl/category/$parentId",
            body = bodyPayload,
            headers = llsdHeaders()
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
            headers = llsdHeaders()
        )
        return extractIdFromResponse(response.body, folderId)
    }

    override suspend fun renameItem(itemId: String, newName: String): String {
        val bodyPayload = Llsd.toXml(mapOf("name" to newName))
        val response = transport.execute(
            method = "PATCH",
            url = "$baseUrl/item/$itemId",
            body = bodyPayload,
            headers = llsdHeaders()
        )
        return extractIdFromResponse(response.body, itemId)
    }

    override suspend fun moveItem(itemId: String, targetFolderId: String, newName: String): String {
        val fields = LinkedHashMap<String, Any>()
        fields["parent_id"] = llsdUuidOrString(targetFolderId)
        if (newName.isNotBlank()) {
            fields["name"] = newName
        }
        val bodyPayload = Llsd.toXml(fields)
        val response = transport.execute(
            method = "PATCH",
            url = "$baseUrl/item/$itemId",
            body = bodyPayload,
            headers = llsdHeaders()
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
        val bodyPayload = toLlsdXmlBody(jsonPayload)
        val response = transport.execute(
            method = "POST",
            url = "$baseUrl/category/$folderId",
            body = bodyPayload,
            headers = llsdHeaders()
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
        val bodyPayload = Llsd.toXml(
            mapOf(
                "links" to listOf(
                    mapOf(
                        "linked_id" to llsdUuidOrString(targetId),
                        "type" to assetType,
                        "inv_type" to invType,
                        "name" to name,
                        "desc" to description
                    )
                )
            )
        )
        val response = transport.execute(
            method = "POST",
            url = "$baseUrl/category/$folderId",
            body = bodyPayload,
            headers = llsdHeaders()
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
}
