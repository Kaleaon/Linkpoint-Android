package app.linkpoint.core.inventory

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.InventoryItemPropertiesUpdate
import app.linkpoint.core.net.Http
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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

/** Result of an AISv3 mutation carrying both the operation value and any updated folder versions. */
data class AisMutationResult<T>(
    val value: T,
    val updatedCategoryVersions: Map<String, Int> = emptyMap(),
)

@Serializable
data class AisItemEmbeddedMap(
    val _embedded: Map<String, JsonElement>? = null,
)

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
    ): String {
        throw AisCapabilityUnavailableException(501, "createLink not implemented by ${this::class.simpleName}")
    }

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
            url = "$baseUrl/item/$itemId",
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
        val linkEntry = buildJsonObject {
            put("linked_id", targetId)
            put("type", assetType)
            put("inv_type", invType)
            put("name", name)
            put("desc", description)
        }
        val bodyPayload = buildJsonObject {
            put("links", JsonArray(listOf(linkEntry)))
        }.toString()
        val response = transport.execute(
            method = "POST",
            url = "$baseUrl/category/$folderId",
            body = bodyPayload,
            headers = mapOf("Content-Type" to "application/json"),
        )
        val versions = extractUpdatedCategoryVersions(response.body, defaultFolderId = folderId)
        if (versions.isNotEmpty()) {
            onFolderVersionsUpdated?.invoke(versions)
        }
        val linkId = extractLinkIdFromResponse(response.body, folderId, "")
        if (linkId.isBlank() || linkId.equals(targetId, ignoreCase = true)) {
            throw AisHttpException(response.statusCode, "AIS link creation response did not include a new link ID")
        }
        return AisMutationResult(linkId, versions)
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
                            val idVal =
                                obj["item_id"]?.jsonPrimitive?.content
                                    ?: obj["category_id"]?.jsonPrimitive?.content
                                    ?: obj["id"]?.jsonPrimitive?.content
                                    ?: obj["asset_id"]?.jsonPrimitive?.content
                            if (!idVal.isNullOrEmpty()) return idVal
                        }
                    } else if (element is kotlinx.serialization.json.JsonObject) {
                        for ((key, child) in element) {
                            if (child is kotlinx.serialization.json.JsonObject) {
                                val idVal =
                                    child["category_id"]?.jsonPrimitive?.content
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

    private fun extractIdFromLlsdXml(xml: String): String? =
        runCatching {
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
                            first
                                ?.get(key)
                                ?.toString()
                                ?.takeIf { it.isNotEmpty() }
                                ?.let { return it }
                        }
                    }

                    group is Map<*, *> -> {
                        for ((mapKey, entryVal) in group) {
                            val entry = entryVal.asLlsdMap()
                            for (key in listOf("category_id", "item_id", "folder_id", "id")) {
                                entry
                                    ?.get(key)
                                    ?.toString()
                                    ?.takeIf { it.isNotEmpty() }
                                    ?.let { return it }
                            }
                            mapKey?.toString()?.takeIf { it.isNotEmpty() }?.let { return it }
                        }
                    }
                }
            }
            null
        }.getOrNull()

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
