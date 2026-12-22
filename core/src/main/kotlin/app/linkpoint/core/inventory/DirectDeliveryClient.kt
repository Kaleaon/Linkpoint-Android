package app.linkpoint.core.inventory

import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.util.UUID

/**
 * HTTP failure returned by the Second Life Marketplace (SLM) Direct Delivery capability endpoints.
 */
class DirectDeliveryHttpException(
    val statusCode: Int,
    message: String,
    val responseBody: String = "",
    cause: Throwable? = null,
) : Exception(message, cause)

/** Merchant enrollment status reported by `GET {DirectDelivery}/merchant`. */
enum class MarketplaceMerchantStatus {
    UNKNOWN,
    NOT_MERCHANT,
    MERCHANT,
}

/** Listing lifecycle state shown in the Marketplace Listings tab. */
enum class MarketplaceListingStatus {
    ACTIVE,
    INACTIVE,
    UNASSOCIATED,
}

/**
 * Parsed Second Life Marketplace (SLM) listing record returned by `/listings`,
 * `/listing/{id}`, and `/associate_inventory/{id}`.
 */
data class MarketplaceListing(
    val listingId: Long,
    val listingUuid: UUID? = null,
    val listingFolderId: UUID? = null,
    val versionFolderId: UUID? = null,
    val title: String = "",
    val isListed: Boolean = false,
    val editUrl: String? = null,
    val countOnHand: Int? = null,
) {
    val status: MarketplaceListingStatus
        get() = if (isListed) MarketplaceListingStatus.ACTIVE else MarketplaceListingStatus.INACTIVE

    fun resolvedWebUrl(): String = editUrl?.takeIf { it.isNotBlank() }
        ?: "https://marketplace.secondlife.com/p/$listingId"
}

/** Transport abstraction for Direct Delivery SLM HTTP requests (mockable in unit tests). */
interface DirectDeliveryTransport {
    suspend fun execute(
        method: String,
        url: String,
        body: String? = null,
        headers: Map<String, String> = emptyMap(),
    ): DirectDeliveryHttpResponse
}

data class DirectDeliveryHttpResponse(
    val statusCode: Int,
    val body: String,
    val headers: Map<String, String> = emptyMap(),
)

/**
 * Bridges Linkpoint's coroutine [Http] client into [DirectDeliveryTransport], enforcing
 * [EndpointPolicy], HTTPS-or-loopback validation, [Caps.MAX_CAPABILITY_RESPONSE_BYTES],
 * and off-main-thread execution on [dispatcher].
 */
class HttpDirectDeliveryTransport(
    private val http: Http,
    private val endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
    private val timeoutMs: Int = 30_000,
    private val maxResponseBytes: Int = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : DirectDeliveryTransport {
    override suspend fun execute(
        method: String,
        url: String,
        body: String?,
        headers: Map<String, String>,
    ): DirectDeliveryHttpResponse = withContext(dispatcher) {
        val _ = EndpointPolicy.requireHttpsOrLoopback(url)
        val _ = endpointPolicy.validateUrl(url, allowUnresolvedHost = true)
        val contentType = headers.entries.firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }?.value
        val extraHeaders = headers.filterKeys { !it.equals("Content-Type", ignoreCase = true) }
        val response = http.request(
            method = method,
            url = url,
            body = body?.toByteArray(Charsets.UTF_8),
            contentType = contentType,
            headers = extraHeaders,
            timeoutMs = timeoutMs,
            maxResponseBytes = maxResponseBytes,
        )
        DirectDeliveryHttpResponse(
            statusCode = response.status,
            body = response.text,
            headers = response.headers,
        )
    }
}

/** High-level Direct Delivery SLM operations backed by [DirectDeliveryClient]. */
interface DirectDeliveryOperations {
    suspend fun getMerchantStatus(): MarketplaceMerchantStatus

    suspend fun getListings(): List<MarketplaceListing>

    suspend fun getListing(listingId: Long): MarketplaceListing

    suspend fun updateListing(
        listingId: Long,
        isListed: Boolean,
        versionFolderId: UUID? = null,
        countOnHand: Int? = null,
    ): MarketplaceListing

    suspend fun associateInventory(
        listingId: Long,
        listingFolderId: UUID,
        versionFolderId: UUID? = null,
    ): MarketplaceListing
}

/**
 * REST client for the Second Life `DirectDelivery` capability (SLM API), mirroring
 * Firestorm's `LLMarketplaceData` endpoints:
 * - `GET  /merchant`
 * - `GET  /listings`
 * - `GET  /listing/{id}`
 * - `PUT  /listing/{id}`
 * - `PUT  /associate_inventory/{id}`
 */
class DirectDeliveryClient(
    private val transport: DirectDeliveryTransport,
    capabilityUrl: String,
) : DirectDeliveryOperations {
    private val baseUrl: String = capabilityUrl.trim().trimEnd('/')

    init {
        require(baseUrl.isNotBlank()) { "DirectDelivery capability URL must not be blank" }
    }

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    override suspend fun getMerchantStatus(): MarketplaceMerchantStatus {
        val response = transport.execute(
            method = "GET",
            url = "$baseUrl/merchant",
            headers = JSON_READ_HEADERS,
        )
        return when (response.statusCode) {
            in 200..299 -> MarketplaceMerchantStatus.MERCHANT
            404 -> MarketplaceMerchantStatus.NOT_MERCHANT
            else -> throw buildHttpException("GET /merchant", response)
        }
    }

    override suspend fun getListings(): List<MarketplaceListing> {
        val response = transport.execute(
            method = "GET",
            url = "$baseUrl/listings",
            headers = JSON_READ_HEADERS,
        )
        if (response.statusCode !in 200..299) {
            throw buildHttpException("GET /listings", response)
        }
        return parseListingsPayload(response.body)
    }

    override suspend fun getListing(listingId: Long): MarketplaceListing {
        require(listingId > 0L) { "listingId must be positive, got $listingId" }
        val response = transport.execute(
            method = "GET",
            url = "$baseUrl/listing/$listingId",
            headers = JSON_READ_HEADERS,
        )
        if (response.statusCode !in 200..299) {
            throw buildHttpException("GET /listing/$listingId", response)
        }
        return parseSingleListingPayload(response.body, fallbackListingId = listingId)
    }

    override suspend fun updateListing(
        listingId: Long,
        isListed: Boolean,
        versionFolderId: UUID?,
        countOnHand: Int?,
    ): MarketplaceListing {
        require(listingId > 0L) { "listingId must be positive, got $listingId" }
        if (countOnHand != null) {
            require(countOnHand >= 0) { "countOnHand must be non-negative, got $countOnHand" }
        }
        val payload = buildJsonObject {
            put(
                "listing",
                buildJsonObject {
                    put("id", listingId)
                    put("is_listed", isListed)
                    if (versionFolderId != null || countOnHand != null) {
                        put(
                            "inventory_info",
                            buildJsonObject {
                                if (versionFolderId != null) {
                                    put("version_folder_id", versionFolderId.toString())
                                }
                                if (countOnHand != null) {
                                    put("count_on_hand", countOnHand)
                                }
                            },
                        )
                    }
                },
            )
        }.toString()

        val response = transport.execute(
            method = "PUT",
            url = "$baseUrl/listing/$listingId",
            body = payload,
            headers = JSON_WRITE_HEADERS,
        )
        if (response.statusCode !in 200..299) {
            throw buildHttpException("PUT /listing/$listingId", response)
        }
        if (response.body.isBlank()) {
            return MarketplaceListing(
                listingId = listingId,
                versionFolderId = versionFolderId,
                isListed = isListed,
                countOnHand = countOnHand,
            )
        }
        return parseSingleListingPayload(
            body = response.body,
            fallbackListingId = listingId,
            fallbackVersionFolderId = versionFolderId,
            fallbackIsListed = isListed,
            fallbackCountOnHand = countOnHand,
        )
    }

    override suspend fun associateInventory(
        listingId: Long,
        listingFolderId: UUID,
        versionFolderId: UUID?,
    ): MarketplaceListing {
        require(listingId > 0L) { "listingId must be positive, got $listingId" }
        val payload = buildJsonObject {
            put(
                "listing",
                buildJsonObject {
                    put("id", listingId)
                    put(
                        "inventory_info",
                        buildJsonObject {
                            put("listing_folder_id", listingFolderId.toString())
                            if (versionFolderId != null) {
                                put("version_folder_id", versionFolderId.toString())
                            }
                        },
                    )
                },
            )
        }.toString()

        val response = transport.execute(
            method = "PUT",
            url = "$baseUrl/associate_inventory/$listingId",
            body = payload,
            headers = JSON_WRITE_HEADERS,
        )
        if (response.statusCode !in 200..299) {
            throw buildHttpException("PUT /associate_inventory/$listingId", response)
        }
        if (response.body.isBlank()) {
            return MarketplaceListing(
                listingId = listingId,
                listingFolderId = listingFolderId,
                versionFolderId = versionFolderId,
                isListed = false,
            )
        }
        return parseSingleListingPayload(
            body = response.body,
            fallbackListingId = listingId,
            fallbackListingFolderId = listingFolderId,
            fallbackVersionFolderId = versionFolderId,
        )
    }

    private fun parseListingsPayload(body: String): List<MarketplaceListing> {
        if (body.isBlank()) return emptyList()
        val root = try {
            json.parseToJsonElement(body)
        } catch (e: Exception) {
            throw DirectDeliveryHttpException(
                statusCode = 200,
                message = "Invalid JSON returned by Marketplace /listings",
                responseBody = body,
                cause = e,
            )
        }
        val array = when (root) {
            is JsonArray -> root
            is JsonObject -> root["listings"] as? JsonArray ?: (root["listing"] as? JsonObject)?.let { JsonArray(listOf(it)) }
            else -> null
        } ?: return emptyList()

        return array.mapNotNull { element ->
            (element as? JsonObject)?.let { parseListingObject(it) }
        }
    }

    private fun parseSingleListingPayload(
        body: String,
        fallbackListingId: Long,
        fallbackListingFolderId: UUID? = null,
        fallbackVersionFolderId: UUID? = null,
        fallbackIsListed: Boolean = false,
        fallbackCountOnHand: Int? = null,
    ): MarketplaceListing {
        val root = try {
            json.parseToJsonElement(body)
        } catch (e: Exception) {
            throw DirectDeliveryHttpException(
                statusCode = 200,
                message = "Invalid JSON returned by Marketplace listing endpoint",
                responseBody = body,
                cause = e,
            )
        }
        val listingObj = when (root) {
            is JsonObject -> {
                (root["listing"] as? JsonObject)
                    ?: ((root["listings"] as? JsonArray)?.firstOrNull() as? JsonObject)
                    ?: root
            }

            is JsonArray -> root.firstOrNull() as? JsonObject

            else -> null
        }
        return listingObj?.let {
            parseListingObject(
                obj = it,
                fallbackListingId = fallbackListingId,
                fallbackListingFolderId = fallbackListingFolderId,
                fallbackVersionFolderId = fallbackVersionFolderId,
                fallbackIsListed = fallbackIsListed,
                fallbackCountOnHand = fallbackCountOnHand,
            )
        } ?: MarketplaceListing(
            listingId = fallbackListingId,
            listingFolderId = fallbackListingFolderId,
            versionFolderId = fallbackVersionFolderId,
            isListed = fallbackIsListed,
            countOnHand = fallbackCountOnHand,
        )
    }

    private fun parseListingObject(
        obj: JsonObject,
        fallbackListingId: Long? = null,
        fallbackListingFolderId: UUID? = null,
        fallbackVersionFolderId: UUID? = null,
        fallbackIsListed: Boolean = false,
        fallbackCountOnHand: Int? = null,
    ): MarketplaceListing? {
        val listingId = readLong(obj["id"])
            ?: readLong(obj["listing_id"])
            ?: fallbackListingId
            ?: return null
        val inventoryInfo = obj["inventory_info"] as? JsonObject
        val listingUuid = readUuid(obj["listing_uuid"])
            ?: readUuid(obj["uuid"])
            ?: readUuid(inventoryInfo?.get("listing_uuid"))
        val listingFolderId = readUuid(inventoryInfo?.get("listing_folder_id"))
            ?: readUuid(obj["listing_folder_id"])
            ?: readUuid(obj["folder_id"])
            ?: fallbackListingFolderId
        val versionFolderId = readUuid(inventoryInfo?.get("version_folder_id"))
            ?: readUuid(obj["version_folder_id"])
            ?: fallbackVersionFolderId
        val title = readString(obj["title"])
            ?: readString(obj["name"])
            ?: ""
        val isListed = readBoolean(obj["is_listed"])
            ?: readBoolean(obj["listed"])
            ?: fallbackIsListed
        val editUrl = readString(obj["edit_url"])
            ?: readString(obj["url"])
        val countOnHand = readInt(inventoryInfo?.get("count_on_hand"))
            ?: readInt(obj["count_on_hand"])
            ?: fallbackCountOnHand
        return MarketplaceListing(
            listingId = listingId,
            listingUuid = listingUuid,
            listingFolderId = listingFolderId,
            versionFolderId = versionFolderId,
            title = title,
            isListed = isListed,
            editUrl = editUrl,
            countOnHand = countOnHand,
        )
    }

    private fun buildHttpException(
        operation: String,
        response: DirectDeliveryHttpResponse,
    ): DirectDeliveryHttpException {
        val detail = extractErrorMessage(response.body)
        val message = if (detail != null) {
            "Marketplace $operation failed (HTTP ${response.statusCode}): $detail"
        } else {
            "Marketplace $operation failed with HTTP ${response.statusCode}"
        }
        return DirectDeliveryHttpException(
            statusCode = response.statusCode,
            message = message,
            responseBody = response.body,
        )
    }

    private fun extractErrorMessage(body: String): String? {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return null
        val parsed = try {
            json.parseToJsonElement(trimmed)
        } catch (_: Exception) {
            return trimmed.take(200)
        }
        if (parsed is JsonObject) {
            readString(parsed["message"])?.takeIf { it.isNotBlank() }?.let { return it }
            readString(parsed["error"])?.takeIf { it.isNotBlank() }?.let { return it }
            val errors = parsed["errors"]
            if (errors is JsonArray) {
                val joined = errors.mapNotNull { el ->
                    when (el) {
                        is JsonPrimitive -> el.contentOrNull?.takeIf { it.isNotBlank() }
                        is JsonObject -> readString(el["message"]) ?: readString(el["error"])
                        else -> null
                    }
                }.joinToString("; ")
                if (joined.isNotBlank()) return joined
            }
        }
        return null
    }

    private fun readString(element: JsonElement?): String? = (element as? JsonPrimitive)?.contentOrNull

    private fun readLong(element: JsonElement?): Long? {
        val primitive = element as? JsonPrimitive ?: return null
        return primitive.longOrNull ?: primitive.contentOrNull?.toLongOrNull()
    }

    private fun readInt(element: JsonElement?): Int? {
        val primitive = element as? JsonPrimitive ?: return null
        return primitive.intOrNull ?: primitive.contentOrNull?.toIntOrNull()
    }

    private fun readBoolean(element: JsonElement?): Boolean? {
        val primitive = element as? JsonPrimitive ?: return null
        primitive.booleanOrNull?.let { return it }
        primitive.intOrNull?.let { return it != 0 }
        return when (primitive.contentOrNull?.trim()?.lowercase()) {
            "true", "1", "yes" -> true
            "false", "0", "no" -> false
            else -> null
        }
    }

    private fun readUuid(element: JsonElement?): UUID? {
        val raw = readString(element)?.trim() ?: return null
        if (raw.isEmpty() || raw == ZERO_UUID_STR) return null
        return try {
            UUID.fromString(raw)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    companion object {
        private const val ZERO_UUID_STR = "00000000-0000-0000-0000-000000000000"
        private val JSON_READ_HEADERS = mapOf(
            "Accept" to "application/json",
        )
        private val JSON_WRITE_HEADERS = mapOf(
            "Accept" to "application/json",
            "Content-Type" to "application/json",
        )
    }
}
