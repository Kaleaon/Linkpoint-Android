package app.linkpoint.core.inventory

import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.GridPlatform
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
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.util.UUID

/**
 * Typed failure reasons for Second Life Marketplace (SLM) DirectDelivery operations so UI layers
 * can render localized messages without inspecting raw exception prose.
 */
sealed interface DirectDeliveryError {
    /** DirectDelivery Marketplace is not supported on [platform] (e.g., OpenSim or LocalGrid). */
    data class UnsupportedGrid(val platform: GridPlatform) : DirectDeliveryError

    /** The current region does not advertise the `DirectDelivery` simulator capability. */
    data object MissingCapability : DirectDeliveryError

    /** The SLM DirectDelivery HTTP endpoint returned a non-2xx [statusCode] with optional [serverDetail]. */
    data class HttpFailure(
        val statusCode: Int,
        val serverDetail: String? = null,
    ) : DirectDeliveryError

    /** The SLM DirectDelivery endpoint returned malformed or unexpected JSON. */
    data object InvalidResponse : DirectDeliveryError

    /** Generic fallback when loading or mutating Marketplace listings fails unexpectedly. */
    data object LoadFailed : DirectDeliveryError

    /** The listing has no `FT_MARKETPLACE_STOCK` folder in inventory (for example, an unlimited listing). */
    data object MissingStockFolder : DirectDeliveryError

    /** Fetching the listing, version, or stock inventory folder failed before contacting Marketplace. */
    data object StockFolderFetchFailed : DirectDeliveryError
}

/**
 * HTTP failure returned by the Second Life Marketplace (SLM) DirectDelivery capability.
 */
open class DirectDeliveryHttpException(
    val statusCode: Int,
    message: String,
    val responseBody: String = "",
    cause: Throwable? = null,
    val error: DirectDeliveryError = DirectDeliveryError.HttpFailure(statusCode = statusCode),
) : Exception(message, cause)

/**
 * Thrown when DirectDelivery is unavailable on the current grid or capability endpoint.
 */
class DirectDeliveryUnavailableException(
    statusCode: Int,
    message: String,
    responseBody: String = "",
    cause: Throwable? = null,
    error: DirectDeliveryError = DirectDeliveryError.HttpFailure(statusCode = statusCode),
) : DirectDeliveryHttpException(statusCode, message, responseBody, cause, error)

/** Enrollment status reported by `GET {DirectDelivery}/merchant`. */
enum class MarketplaceMerchantStatus {
    UNKNOWN,
    MERCHANT,
    NOT_MERCHANT,
    ERROR,
}

/** Listing lifecycle status matching Firestorm's Marketplace Listings manager. */
enum class MarketplaceListingStatus {
    ACTIVE,
    INACTIVE,
    UNASSOCIATED,
}

/**
 * Parsed Marketplace listing metadata from the SLM DirectDelivery REST API.
 */
data class MarketplaceListing(
    val listingId: Int,
    val listingUuid: UUID? = null,
    val versionFolderUuid: UUID? = null,
    val isListed: Boolean = false,
    val editUrl: String? = null,
    val countOnHand: Int? = null,
    val title: String? = null,
) {
    val status: MarketplaceListingStatus
        get() = if (isListed) MarketplaceListingStatus.ACTIVE else MarketplaceListingStatus.INACTIVE

    /** Safe HTTPS web storefront edit URL, falling back to the standard Marketplace product edit page. */
    fun resolvedEditUrl(): String {
        val candidate = editUrl?.trim().orEmpty()
        if (candidate.startsWith("https://", ignoreCase = true)) {
            return candidate
        }
        return "$DEFAULT_MARKETPLACE_WEB_BASE/merchants/store/products/$listingId/edit"
    }

    companion object {
        const val DEFAULT_MARKETPLACE_WEB_BASE: String = "https://marketplace.secondlife.com"
        const val MERCHANT_REGISTRATION_URL: String = "$DEFAULT_MARKETPLACE_WEB_BASE/merchants/store"
    }
}

/** Reactive snapshot of SLM merchant enrollment and DirectDelivery listings for a session. */
data class MarketplaceListingsState(
    val merchantStatus: MarketplaceMerchantStatus = MarketplaceMerchantStatus.UNKNOWN,
    val listings: List<MarketplaceListing> = emptyList(),
    val isLoading: Boolean = false,
    val error: DirectDeliveryError? = null,
    val lastSyncedEpochMs: Long = 0L,
)

/** Minimal HTTP transport abstraction for [DirectDeliveryClient], mirroring [AisTransport]. */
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
 * Bridges Linkpoint's coroutine [Http] interface into [DirectDeliveryTransport], enforcing
 * [EndpointPolicy] and [Caps.MAX_CAPABILITY_RESPONSE_BYTES] on every SLM request.
 */
class HttpDirectDeliveryTransport(
    private val http: Http,
    private val endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
    private val timeoutMs: Int = 30_000,
    private val maxResponseBytes: Int = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
) : DirectDeliveryTransport {
    override suspend fun execute(
        method: String,
        url: String,
        body: String?,
        headers: Map<String, String>,
    ): DirectDeliveryHttpResponse {
        val _ = endpointPolicy.requireHttpsOrLoopbackOrGridOptIn(url)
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
        return DirectDeliveryHttpResponse(
            statusCode = response.status,
            body = response.text,
            headers = response.headers,
        )
    }
}

/**
 * Second Life Marketplace (SLM) DirectDelivery REST client matching Firestorm `llmarketplacefunctions.cpp`.
 *
 * Calls `/merchant`, `/listings`, `/listing/{id}`, and `/associate_inventory/{id}` against the
 * simulator-issued `DirectDelivery` capability URL (including `POST /listings` and
 * `DELETE /listing/{id}`). All calls run off the main thread on [dispatcher].
 */
class DirectDeliveryClient(
    private val transport: DirectDeliveryTransport,
    capabilityUrl: String,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val baseUrl: String = capabilityUrl.trimEnd('/')

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    init {
        require(baseUrl.isNotBlank()) { "DirectDelivery capability URL must not be blank" }
    }

    /**
     * Checks whether the logged-in resident is enrolled as a Second Life Marketplace merchant
     * via `GET {DirectDelivery}/merchant`.
     */
    suspend fun getMerchantStatus(): MarketplaceMerchantStatus = withContext(dispatcher) {
        val response = transport.execute(
            method = "GET",
            url = "$baseUrl/merchant",
            headers = JSON_ACCEPT_HEADERS,
        )
        when (response.statusCode) {
            in 200..299 -> {
                if (response.body.isBlank()) {
                    MarketplaceMerchantStatus.MERCHANT
                } else {
                    val obj = parseJsonObjectOrNull(response.body)
                    val explicitFlag = obj?.booleanField("is_merchant")
                    if (explicitFlag == false) {
                        MarketplaceMerchantStatus.NOT_MERCHANT
                    } else {
                        MarketplaceMerchantStatus.MERCHANT
                    }
                }
            }

            404 -> MarketplaceMerchantStatus.NOT_MERCHANT

            else -> throw httpError("GET /merchant", response)
        }
    }

    /**
     * Fetches all Marketplace listings for the merchant via `GET {DirectDelivery}/listings`.
     */
    suspend fun getListings(): List<MarketplaceListing> = withContext(dispatcher) {
        val response = transport.execute(
            method = "GET",
            url = "$baseUrl/listings",
            headers = JSON_ACCEPT_HEADERS,
        )
        if (response.statusCode !in 200..299) {
            throw httpError("GET /listings", response)
        }
        parseListingsResponse(response.body)
    }

    /**
     * Fetches a single Marketplace listing by numeric ID via `GET {DirectDelivery}/listing/{id}`.
     */
    suspend fun getListing(listingId: Int): MarketplaceListing = withContext(dispatcher) {
        require(listingId > 0) { "listingId must be positive, got $listingId" }
        val response = transport.execute(
            method = "GET",
            url = "$baseUrl/listing/$listingId",
            headers = JSON_ACCEPT_HEADERS,
        )
        if (response.statusCode !in 200..299) {
            throw httpError("GET /listing/$listingId", response)
        }
        parseSingleListingResponse(response.body, fallbackListingId = listingId)
    }

    /**
     * Updates a listing's active state, version folder, or stock count via `PUT {DirectDelivery}/listing/{id}`.
     */
    suspend fun updateListing(
        listingId: Int,
        isListed: Boolean? = null,
        listingFolderId: UUID? = null,
        versionFolderId: UUID? = null,
        countOnHand: Int? = null,
    ): MarketplaceListing = withContext(dispatcher) {
        require(listingId > 0) { "listingId must be positive, got $listingId" }
        if (countOnHand != null) {
            require(countOnHand >= 0) { "countOnHand must be non-negative, got $countOnHand" }
        }
        val payload = buildListingPayload(
            listingId = listingId,
            isListed = isListed,
            listingFolderId = listingFolderId,
            versionFolderId = versionFolderId,
            countOnHand = countOnHand,
        )
        val response = transport.execute(
            method = "PUT",
            url = "$baseUrl/listing/$listingId",
            body = payload,
            headers = JSON_BODY_HEADERS,
        )
        if (response.statusCode !in 200..299) {
            throw httpError("PUT /listing/$listingId", response)
        }
        if (response.body.isBlank()) {
            MarketplaceListing(
                listingId = listingId,
                listingUuid = listingFolderId,
                versionFolderUuid = versionFolderId,
                isListed = isListed ?: false,
                countOnHand = countOnHand,
            )
        } else {
            parseSingleListingResponse(response.body, fallbackListingId = listingId)
        }
    }

    /**
     * Associates an inventory listing/version folder with an existing numeric Marketplace listing ID
     * via `PUT {DirectDelivery}/associate_inventory/{id}`.
     */
    suspend fun associateInventory(
        listingId: Int,
        listingFolderId: UUID,
        versionFolderId: UUID? = null,
    ): MarketplaceListing = withContext(dispatcher) {
        require(listingId > 0) { "listingId must be positive, got $listingId" }
        val payload = buildListingPayload(
            listingId = listingId,
            isListed = null,
            listingFolderId = listingFolderId,
            versionFolderId = versionFolderId,
            countOnHand = null,
        )
        val response = transport.execute(
            method = "PUT",
            url = "$baseUrl/associate_inventory/$listingId",
            body = payload,
            headers = JSON_BODY_HEADERS,
        )
        if (response.statusCode !in 200..299) {
            throw httpError("PUT /associate_inventory/$listingId", response)
        }
        if (response.body.isBlank()) {
            MarketplaceListing(
                listingId = listingId,
                listingUuid = listingFolderId,
                versionFolderUuid = versionFolderId,
                isListed = false,
            )
        } else {
            parseSingleListingResponse(response.body, fallbackListingId = listingId)
        }
    }

    /**
     * Creates a new Marketplace listing for [listingFolderId] via `POST {DirectDelivery}/listings`,
     * matching Firestorm `createSLMListing`. New listings start inactive (`is_listed = false`).
     */
    suspend fun createListing(
        listingFolderId: UUID,
        versionFolderId: UUID? = null,
        title: String? = null,
        countOnHand: Int? = null,
    ): MarketplaceListing = withContext(dispatcher) {
        if (countOnHand != null) {
            require(countOnHand >= 0) { "countOnHand must be non-negative, got $countOnHand" }
        }
        val payload = buildListingPayload(
            listingId = null,
            isListed = false,
            listingFolderId = listingFolderId,
            versionFolderId = versionFolderId,
            countOnHand = countOnHand,
            title = title?.trim()?.takeIf { it.isNotEmpty() },
        )
        val response = transport.execute(
            method = "POST",
            url = "$baseUrl/listings",
            body = payload,
            headers = JSON_BODY_HEADERS,
        )
        if (response.statusCode !in 200..299) {
            throw httpError("POST /listings", response)
        }
        val parsed = parseSingleListingResponse(response.body, fallbackListingId = null)
        parsed.copy(
            listingUuid = parsed.listingUuid ?: listingFolderId,
            versionFolderUuid = parsed.versionFolderUuid ?: versionFolderId,
            countOnHand = parsed.countOnHand ?: countOnHand,
            title = parsed.title ?: title?.trim()?.takeIf { it.isNotEmpty() },
        )
    }

    /**
     * Disassociates / deletes a Marketplace listing link via `DELETE {DirectDelivery}/listing/{id}`,
     * matching Firestorm `deleteSLMListing`. Does not modify local inventory folders or items.
     */
    suspend fun deleteListing(listingId: Int): Unit = withContext(dispatcher) {
        require(listingId > 0) { "listingId must be positive, got $listingId" }
        val response = transport.execute(
            method = "DELETE",
            url = "$baseUrl/listing/$listingId",
            headers = JSON_ACCEPT_HEADERS,
        )
        if (response.statusCode !in 200..299) {
            throw httpError("DELETE /listing/$listingId", response)
        }
    }

    private fun buildListingPayload(
        listingId: Int?,
        isListed: Boolean?,
        listingFolderId: UUID?,
        versionFolderId: UUID?,
        countOnHand: Int?,
        title: String? = null,
    ): String {
        val root = buildJsonObject {
            put(
                "listing",
                buildJsonObject {
                    if (listingId != null) {
                        put("id", listingId)
                    }
                    if (!title.isNullOrBlank()) {
                        put("title", title)
                    }
                    if (isListed != null) {
                        put("is_listed", isListed)
                    }
                    if (listingFolderId != null || versionFolderId != null || countOnHand != null) {
                        put(
                            "inventory_info",
                            buildJsonObject {
                                if (listingFolderId != null) {
                                    put("listing_folder_id", listingFolderId.toString())
                                }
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
        }
        return root.toString()
    }

    private fun parseListingsResponse(body: String): List<MarketplaceListing> {
        if (body.isBlank()) return emptyList()
        val parsed = runCatching { json.parseToJsonElement(body) }.getOrElse { err ->
            throw DirectDeliveryHttpException(
                statusCode = 200,
                message = "Invalid JSON in /listings response: ${err.message}",
                responseBody = body.take(MAX_ERROR_SNIPPET_CHARS),
                cause = err,
                error = DirectDeliveryError.InvalidResponse,
            )
        }
        val array: JsonArray = when (parsed) {
            is JsonArray -> parsed

            is JsonObject -> {
                val listingsEl = parsed["listings"]
                when (listingsEl) {
                    is JsonArray -> listingsEl

                    null -> return emptyList()

                    else -> throw DirectDeliveryHttpException(
                        statusCode = 200,
                        message = "Unexpected 'listings' field type in /listings response",
                        responseBody = body.take(MAX_ERROR_SNIPPET_CHARS),
                        error = DirectDeliveryError.InvalidResponse,
                    )
                }
            }

            else -> throw DirectDeliveryHttpException(
                statusCode = 200,
                message = "Unexpected root JSON type in /listings response",
                responseBody = body.take(MAX_ERROR_SNIPPET_CHARS),
                error = DirectDeliveryError.InvalidResponse,
            )
        }
        return array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val inner = (obj["listing"] as? JsonObject) ?: obj
            parseListingObject(inner)
        }
    }

    private fun parseSingleListingResponse(
        body: String,
        fallbackListingId: Int?,
    ): MarketplaceListing {
        val root = parseJsonObjectOrNull(body) ?: throw DirectDeliveryHttpException(
            statusCode = 200,
            message = "Invalid JSON in listing response",
            responseBody = body.take(MAX_ERROR_SNIPPET_CHARS),
            error = DirectDeliveryError.InvalidResponse,
        )
        val listingObj = (root["listing"] as? JsonObject) ?: root
        return parseListingObject(listingObj, fallbackListingId = fallbackListingId)
            ?: throw DirectDeliveryHttpException(
                statusCode = 200,
                message = "Missing listing ID in SLM response",
                responseBody = body.take(MAX_ERROR_SNIPPET_CHARS),
                error = DirectDeliveryError.InvalidResponse,
            )
    }

    private fun parseListingObject(
        obj: JsonObject,
        fallbackListingId: Int? = null,
    ): MarketplaceListing? {
        val id = obj.intField("id") ?: obj.intField("listing_id") ?: fallbackListingId ?: return null
        if (id <= 0) return null
        val invInfo = obj["inventory_info"] as? JsonObject
        val listingFolderUuid = (invInfo?.stringField("listing_folder_id") ?: obj.stringField("listing_folder_id"))
            ?.let(::parseUuidOrNull)
        val versionFolderUuid = (invInfo?.stringField("version_folder_id") ?: obj.stringField("version_folder_id"))
            ?.let(::parseUuidOrNull)
        val countOnHand = invInfo?.intField("count_on_hand") ?: obj.intField("count_on_hand")
        val isListed = obj.booleanField("is_listed") ?: false
        val editUrl = obj.stringField("edit_url")
        val title = obj.stringField("title") ?: obj.stringField("name")
        return MarketplaceListing(
            listingId = id,
            listingUuid = listingFolderUuid,
            versionFolderUuid = versionFolderUuid,
            isListed = isListed,
            editUrl = editUrl,
            countOnHand = countOnHand,
            title = title,
        )
    }

    private fun parseJsonObjectOrNull(body: String): JsonObject? = runCatching {
        json.parseToJsonElement(body).jsonObject
    }.getOrNull()

    private fun httpError(
        operation: String,
        response: DirectDeliveryHttpResponse,
    ): DirectDeliveryHttpException {
        val snippet = extractErrorDetail(response.body)
        val detailSuffix = if (snippet.isNotBlank()) ": $snippet" else ""
        val message = "Marketplace $operation failed (HTTP ${response.statusCode})$detailSuffix"
        val typedError = DirectDeliveryError.HttpFailure(
            statusCode = response.statusCode,
            serverDetail = snippet.takeIf { it.isNotBlank() },
        )
        return if (response.statusCode == 404 || response.statusCode == 405 || response.statusCode == 501) {
            DirectDeliveryUnavailableException(
                statusCode = response.statusCode,
                message = message,
                responseBody = response.body.take(MAX_ERROR_SNIPPET_CHARS),
                error = typedError,
            )
        } else {
            DirectDeliveryHttpException(
                statusCode = response.statusCode,
                message = message,
                responseBody = response.body.take(MAX_ERROR_SNIPPET_CHARS),
                error = typedError,
            )
        }
    }

    private fun extractErrorDetail(body: String): String {
        if (body.isBlank()) return ""
        val obj = parseJsonObjectOrNull(body)
        if (obj != null) {
            val fromMessage = obj.stringField("message")
                ?: obj.stringField("error")
                ?: obj.stringField("reason")
            if (!fromMessage.isNullOrBlank()) {
                return fromMessage.take(MAX_ERROR_SNIPPET_CHARS)
            }
            val errors = obj["errors"] as? JsonArray
            val firstErr = errors?.firstOrNull()?.let { el ->
                when (el) {
                    is JsonPrimitive -> el.content
                    is JsonObject -> el.stringField("message") ?: el.stringField("error")
                    else -> null
                }
            }
            if (!firstErr.isNullOrBlank()) {
                return firstErr.take(MAX_ERROR_SNIPPET_CHARS)
            }
        }
        return body.trim().replace(Regex("\\s+"), " ").take(MAX_ERROR_SNIPPET_CHARS)
    }

    private fun JsonObject.stringField(key: String): String? {
        val el: JsonElement = this[key] ?: return null
        val prim = el as? JsonPrimitive ?: return null
        return if (prim.isString) prim.content.takeIf { it.isNotBlank() } else null
    }

    private fun JsonObject.intField(key: String): Int? {
        val prim = this[key] as? JsonPrimitive ?: return null
        return prim.intOrNull ?: prim.content.toIntOrNull()
    }

    private fun JsonObject.booleanField(key: String): Boolean? {
        val prim = this[key] as? JsonPrimitive ?: return null
        return prim.booleanOrNull
    }

    private fun parseUuidOrNull(raw: String): UUID? = runCatching {
        UUID.fromString(raw.trim())
    }.getOrNull()

    companion object {
        const val MAX_ERROR_SNIPPET_CHARS = 200
        private val JSON_ACCEPT_HEADERS = mapOf(
            "Accept" to "application/json",
        )
        private val JSON_BODY_HEADERS = mapOf(
            "Accept" to "application/json",
            "Content-Type" to "application/json",
        )
    }
}
