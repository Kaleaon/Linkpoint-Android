package app.linkpoint.core.inventory

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.InventoryItemPropertiesUpdate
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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

open class AisHttpException(
    val statusCode: Int,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

class AisCapabilityUnavailableException(
    statusCode: Int,
    message: String,
    cause: Throwable? = null,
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
)

@Serializable
data class AisEmbeddedPayload(
    val items: List<AisEmbeddedItem>? = null,
    val links: List<AisEmbeddedLink>? = null,
    val categories: List<AisEmbeddedItem>? = null,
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

@Serializable
data class AisItemEmbeddedMap(
    val _embedded: Map<String, JsonElement>? = null,
)

/** Result of an inventory mutation carrying any AIS v3 folder version updates (`_categories_versions` / `_updated_category_versions`). */
data class AisMutationResult<T>(
    val value: T,
    val categoryVersions: Map<String, Int> = emptyMap(),
    val usedAis: Boolean = true,
) {
    /** Alias for [categoryVersions] matching AIS v3 `_updated_category_versions` terminology. */
    val updatedCategoryVersions: Map<String, Int>
        get() = categoryVersions
}

interface AisOperations {
    suspend fun copyCategory(
        folderId: String,
        targetFolderId: String,
    ): String

    suspend fun moveCategory(
        folderId: String,
        targetFolderId: String,
    ): String

    suspend fun createFolder(
        parentId: String,
        name: String,
        folderType: Int = -1,
    ): String

    suspend fun deleteFolder(folderId: String): Boolean

    suspend fun deleteItem(itemId: String): Boolean

    suspend fun postInventory(
        folderId: String,
        jsonPayload: String,
    ): String

    suspend fun renameFolder(
        folderId: String,
        newName: String,
    ): String =
        throw AisCapabilityUnavailableException(501, "renameFolder not implemented by ${this::class.simpleName}")

    suspend fun renameItem(
        itemId: String,
        newName: String,
    ): String = throw AisCapabilityUnavailableException(501, "renameItem not implemented by ${this::class.simpleName}")

    suspend fun updateItemProperties(
        itemId: String,
        update: InventoryItemPropertiesUpdate,
    ): String =
        throw AisCapabilityUnavailableException(
            501,
            "updateItemProperties not implemented by ${this::class.simpleName}",
        )

    suspend fun moveItem(
        itemId: String,
        targetFolderId: String,
        newName: String = "",
    ): String = throw AisCapabilityUnavailableException(501, "moveItem not implemented by ${this::class.simpleName}")

    suspend fun copyItem(
        itemId: String,
        targetFolderId: String,
        newName: String = "",
    ): String = throw AisCapabilityUnavailableException(501, "copyItem not implemented by ${this::class.simpleName}")

    suspend fun purgeFolder(folderId: String): Boolean =
        throw AisCapabilityUnavailableException(501, "purgeFolder not implemented by ${this::class.simpleName}")

    suspend fun createLink(
        folderId: String,
        targetId: String,
        assetType: Int = 24,
        invType: Int = 18,
        name: String,
        description: String = "",
    ): String? {
        throw AisCapabilityUnavailableException(501, "createLink not implemented by ${this::class.simpleName}")
    }

    suspend fun deleteItemWithVersions(itemId: String): AisMutationResult<Boolean> =
        AisMutationResult(value = deleteItem(itemId), categoryVersions = emptyMap(), usedAis = true)

    suspend fun getItem(itemId: String): String {
        throw AisCapabilityUnavailableException(501, "getItem not implemented by ${this::class.simpleName}")
    }

    suspend fun createLinkWithVersions(
        folderId: String,
        targetId: String,
        assetType: Int = 24,
        invType: Int = 18,
        name: String,
        description: String = "",
    ): AisMutationResult<String?> = AisMutationResult(
        value = createLink(folderId, targetId, assetType, invType, name, description),
        categoryVersions = emptyMap(),
        usedAis = true,
    )
}

interface AisTransport {
    suspend fun execute(
        method: String,
        url: String,
        body: String? = null,
        headers: Map<String, String> = emptyMap(),
    ): AisHttpResponse
}

data class AisHttpResponse(
    val statusCode: Int,
    val body: String,
)

class OkHttpAisTransport(
    private val httpClient: (
        method: String,
        url: String,
        body: String?,
        headers: Map<String, String>,
    ) -> AisHttpResponse,
) : AisTransport {
    override suspend fun execute(
        method: String,
        url: String,
        body: String?,
        headers: Map<String, String>,
    ): AisHttpResponse {
        val response = httpClient(method, url, body, headers)
        if (response.statusCode == 405 || response.statusCode == 501) {
            throw AisCapabilityUnavailableException(
                response.statusCode,
                "WebDAV verb $method unavailable or blocked by grid endpoint: HTTP ${response.statusCode}",
            )
        }
        if (response.statusCode !in 200..299) {
            throw AisHttpException(
                response.statusCode,
                "AIS HTTP $method request failed with status code ${response.statusCode}",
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
        val response =
            http.request(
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
    private val onFolderVersionsUpdated: ((Map<String, Int>) -> Unit)? = null,
) : AisOperations {
    private val baseUrl: String = capabilityUrl.trimEnd('/')

    private val json =
        Json {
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
        notifyFolderVersions(response.body, targetFolderId)
        return extractIdFromResponse(response.body, folderId)
    }

    override suspend fun createFolder(parentId: String, name: String, folderType: Int): String {
        val tid = UUID.randomUUID().toString()
        val bodyPayload = Llsd.toXml(
            mapOf(
                "categories" to listOf(
                    mapOf(
                        "name" to name,
                        "folder_type" to folderType,
                        "type_default" to folderType,
                        "parent_id" to parseUuidOrString(parentId),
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
        notifyFolderVersions(response.body, parentId)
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
        notifyFolderVersions(response.body, folderId)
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
        notifyFolderVersions(response.body)
        return extractIdFromResponse(response.body, itemId)
    }

    override suspend fun updateItemProperties(
        itemId: String,
        update: InventoryItemPropertiesUpdate,
    ): String {
        val bodyPayload =
            buildJsonObject {
                update.name?.let { put("name", it) }
                update.description?.let { put("desc", it) }
                if (
                    update.nextOwnerMask != null ||
                    update.groupMask != null ||
                    update.everyoneMask != null ||
                    update.groupId != null ||
                    update.groupOwned != null
                ) {
                    put(
                        "permissions",
                        buildJsonObject {
                            update.nextOwnerMask?.let { put("next_owner_mask", it) }
                            update.groupMask?.let { put("group_mask", it) }
                            update.everyoneMask?.let { put("everyone_mask", it) }
                            update.groupId?.let { put("group_id", it.toString()) }
                            update.groupOwned?.let { put("is_owner_group", it) }
                        },
                    )
                }
                if (update.saleType != null || update.salePrice != null) {
                    put(
                        "sale_info",
                        buildJsonObject {
                            update.saleType?.let { put("sale_type", it) }
                            update.salePrice?.let { put("sale_price", it) }
                        },
                    )
                }
            }.toString()
        val response =
            transport.execute(
                method = "PATCH",
                url = "$baseUrl/item/$itemId",
                body = bodyPayload,
                headers = mapOf("Content-Type" to "application/json"),
            )
        notifyFolderVersions(response.body)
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
        notifyFolderVersions(response.body, targetFolderId)
        return extractIdFromResponse(response.body, itemId)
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
            url = "$baseUrl/item/$itemId",
        )
        val ok = response.statusCode in 200..299
        val versions = if (ok) extractCategoryVersions(response.body) else emptyMap()
        if (versions.isNotEmpty()) {
            onFolderVersionsUpdated?.invoke(versions)
        }
        return AisMutationResult(value = ok, categoryVersions = versions, usedAis = true)
    }

    override suspend fun getItem(itemId: String): String {
        val response = transport.execute(
            method = "GET",
            url = "$baseUrl/item/$itemId",
            headers = mapOf("Accept" to "application/llsd+xml")
        )
        return response.body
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
    ): String? = createLinkWithVersions(folderId, targetId, assetType, invType, name, description).value

    override suspend fun createLinkWithVersions(
        folderId: String,
        targetId: String,
        assetType: Int,
        invType: Int,
        name: String,
        description: String,
    ): AisMutationResult<String?> {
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
        val versions = extractCategoryVersions(response.body, defaultFolderId = folderId)
        if (versions.isNotEmpty()) {
            onFolderVersionsUpdated?.invoke(versions)
        }
        val linkId = extractLinkIdFromResponse(response.body, folderId, "")
        if (linkId.isBlank() ||
            linkId.equals(targetId, ignoreCase = true) ||
            linkId.equals(folderId, ignoreCase = true)
        ) {
            throw AisHttpException(response.statusCode, "AIS link creation response did not include a new link ID")
        }
        return AisMutationResult(value = linkId, categoryVersions = versions, usedAis = true)
    }

    /**
     * Extract AIS v3 folder version updates (`_categories_versions` / `_updated_category_versions`
     * maps, top-level `version`, or `_embedded.categories` `version` fields) from an AIS JSON or
     * LLSD XML response body.
     */
    fun extractCategoryVersions(
        responseBody: String,
        defaultFolderId: String? = null,
    ): Map<String, Int> {
        if (responseBody.isBlank()) return emptyMap()
        val trimmed = responseBody.trimStart()
        if (trimmed.startsWith("<")) {
            return extractCategoryVersionsFromLlsdXml(trimmed, defaultFolderId)
        }
        return extractCategoryVersionsFromJson(trimmed, defaultFolderId)
    }

    /**
     * Extract folder UUID -> version mappings from an AISv3 JSON or LLSD XML response body.
     * Delegates to [extractCategoryVersions].
     */
    fun extractFolderVersions(responseBody: String, fallbackFolderId: String? = null): Map<String, Int> =
        extractCategoryVersions(responseBody, defaultFolderId = fallbackFolderId)

    private fun notifyFolderVersions(responseBody: String, fallbackFolderId: String? = null) {
        val cb = onFolderVersionsUpdated ?: return
        val versions = extractCategoryVersions(responseBody, defaultFolderId = fallbackFolderId)
        if (versions.isNotEmpty()) {
            cb(versions)
        }
    }

    private fun extractCategoryVersionsFromJson(
        body: String,
        defaultFolderId: String?,
    ): Map<String, Int> = runCatching {
        val root = json.parseToJsonElement(body) as? JsonObject ?: return emptyMap()
        val result = LinkedHashMap<String, Int>()
        for (mapKey in listOf("_categories_versions", "_updated_category_versions")) {
            (root[mapKey] as? JsonObject)?.forEach { (folderId, verEl) ->
                val ver = (verEl as? JsonPrimitive)?.intOrNull ?: (verEl as? JsonPrimitive)?.content?.toIntOrNull()
                if (folderId.isNotBlank() && ver != null) {
                    result[folderId] = ver
                }
            }
        }
        extractJsonCategoryVersion(root, defaultFolderId)?.let { (id, ver) ->
            if (id !in result) result[id] = ver
        }
        val embedded = root["_embedded"] as? JsonObject
        val categories = embedded?.get("categories")
        when (categories) {
            is JsonArray -> {
                for (entry in categories) {
                    val obj = entry as? JsonObject ?: continue
                    extractJsonCategoryVersion(obj, null)?.let { (id, ver) -> result[id] = ver }
                }
            }
            is JsonObject -> {
                for ((key, entry) in categories) {
                    val obj = entry as? JsonObject ?: continue
                    val id = obj["category_id"]?.let { (it as? JsonPrimitive)?.content }?.takeIf { it.isNotBlank() }
                        ?: obj["folder_id"]?.let { (it as? JsonPrimitive)?.content }?.takeIf { it.isNotBlank() }
                        ?: obj["id"]?.let { (it as? JsonPrimitive)?.content }?.takeIf { it.isNotBlank() }
                        ?: key.takeIf { it.isNotBlank() }
                    val ver = (obj["version"] as? JsonPrimitive)?.intOrNull
                        ?: (obj["version"] as? JsonPrimitive)?.content?.toIntOrNull()
                    if (id != null && ver != null) {
                        result[id] = ver
                    }
                }
            }
            else -> Unit
        }
        result
    }.getOrDefault(emptyMap())

    private fun extractJsonCategoryVersion(obj: JsonObject, defaultFolderId: String?): Pair<String, Int>? {
        val id = (obj["category_id"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
            ?: (obj["folder_id"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
            ?: (obj["id"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
            ?: defaultFolderId?.takeIf { it.isNotBlank() }
            ?: return null
        val ver = (obj["version"] as? JsonPrimitive)?.intOrNull
            ?: (obj["version"] as? JsonPrimitive)?.content?.toIntOrNull()
            ?: return null
        return id to ver
    }

    private fun extractCategoryVersionsFromLlsdXml(
        xml: String,
        defaultFolderId: String?,
    ): Map<String, Int> = runCatching {
        val root = Llsd.parseXml(xml.toByteArray(Charsets.UTF_8)).asLlsdMap() ?: return emptyMap()
        val result = LinkedHashMap<String, Int>()
        for (mapKey in listOf("_categories_versions", "_updated_category_versions")) {
            root[mapKey].asLlsdMap()?.forEach { (folderId, verVal) ->
                val ver = (verVal as? Number)?.toInt() ?: verVal?.toString()?.toIntOrNull()
                if (folderId.isNotBlank() && ver != null) {
                    result[folderId] = ver
                }
            }
        }
        val embedded = root["_embedded"].asLlsdMap()
        val categories = embedded?.get("categories")
        when (categories) {
            is List<*> -> {
                for (entry in categories) {
                    val cm = entry.asLlsdMap() ?: continue
                    val id = (cm["category_id"] ?: cm["folder_id"] ?: cm["id"])?.toString()?.takeIf { it.isNotBlank() }
                    val ver = (cm["version"] as? Number)?.toInt() ?: cm["version"]?.toString()?.toIntOrNull()
                    if (id != null && ver != null) {
                        result[id] = ver
                    }
                }
            }
            is Map<*, *> -> {
                for ((key, entry) in categories) {
                    val cm = entry.asLlsdMap() ?: continue
                    val id = (cm["category_id"] ?: cm["folder_id"] ?: cm["id"] ?: key)?.toString()?.takeIf { it.isNotBlank() }
                    val ver = (cm["version"] as? Number)?.toInt() ?: cm["version"]?.toString()?.toIntOrNull()
                    if (id != null && ver != null) {
                        result[id] = ver
                    }
                }
            }
        }
        val rootVer = (root["version"] as? Number)?.toInt() ?: root["version"]?.toString()?.toIntOrNull()
        if (rootVer != null) {
            val rootId = (root["category_id"] ?: root["folder_id"])?.toString()?.takeIf { it.isNotBlank() }
                ?: defaultFolderId?.takeIf { it.isNotBlank() }
            if (rootId != null && rootId !in result) {
                result[rootId] = rootVer
            }
        }
        result
    }.getOrDefault(emptyMap())
    fun parseEmbeddedPayload(responseBody: String): AisEmbeddedResponse {
        if (responseBody.isBlank()) return AisEmbeddedResponse()
        return try {
            json.decodeFromString<AisEmbeddedResponse>(responseBody)
        } catch (e: Exception) {
            AisEmbeddedResponse()
        }
    }

    private fun extractIdFromResponse(
        responseBody: String,
        fallbackId: String,
    ): String {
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

    /** Alias for [extractCategoryVersions] supporting AIS v3 `_updated_category_versions` and `_categories_versions`. */
    fun extractUpdatedCategoryVersions(
        responseBody: String,
        defaultFolderId: String? = null,
    ): Map<String, Int> = extractCategoryVersions(responseBody, defaultFolderId)

    private fun extractLinkIdFromResponse(responseBody: String, folderId: String, fallbackId: String): String {
        if (responseBody.isBlank()) return fallbackId
        val trimmed = responseBody.trimStart()
        if (trimmed.startsWith("<")) {
            try {
                val root = Llsd.parseXml(trimmed.toByteArray(Charsets.UTF_8)).asLlsdMap()
                val embedded = root?.get("_embedded").asLlsdMap()
                val links = embedded?.get("links")
                when (links) {
                    is List<*> -> {
                        val first = links.firstOrNull().asLlsdMap()
                        for (key in listOf("item_id", "id")) {
                            first?.get(key)?.toString()?.takeIf { it.isNotEmpty() }?.let { return it }
                        }
                    }
                    is Map<*, *> -> {
                        for ((mapKey, entryVal) in links) {
                            val entry = entryVal.asLlsdMap()
                            for (key in listOf("item_id", "id")) {
                                entry?.get(key)?.toString()?.takeIf { it.isNotEmpty() }?.let { return it }
                            }
                            mapKey?.toString()?.takeIf { it.isNotEmpty() }?.let { return it }
                        }
                    }
                }
            } catch (_: Exception) {
                // Fall back to generic ID extraction below.
            }
        } else {
            val decoded = parseEmbeddedPayload(responseBody)
            decoded._embedded?.links?.firstOrNull()?.let { link ->
                link.item_id?.takeIf { it.isNotEmpty() }?.let { return it }
                link.id?.takeIf { it.isNotEmpty() }?.let { return it }
            }
        }
        val extracted = extractIdFromResponse(responseBody, fallbackId)
        return if (extracted.equals(folderId, ignoreCase = true)) fallbackId else extracted
    }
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
