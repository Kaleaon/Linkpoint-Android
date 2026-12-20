package app.linkpoint.core.model

import app.linkpoint.core.ViewerIdentity
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.Vec3
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.net.URI
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

/** Validated result returned by the `NewFileAgentInventory` two-step asset upload pipeline. */
data class UploadedAssetResult(
    val assetId: UUID,
    val inventoryItemId: UUID,
    val folderId: UUID,
)

/** Spatial zone monitored by [app.linkpoint.core.RadarPresenceTracker]. */
enum class RadarPresenceZone {
    /** Local Say chat range (20m). */
    CHAT_RANGE,

    /** Active configured draw distance. */
    DRAW_DISTANCE,

    /** Simulator region presence. */
    REGION,
}

/** Direction of a radar presence zone transition. */
enum class RadarPresenceTransition {
    ENTER,
    LEAVE,
}

/**
 * Pure-Kotlin transition event emitted when another avatar enters or leaves a monitored radar zone.
 */
data class RadarPresenceEvent(
    val avatarId: UUID,
    val displayName: String?,
    val zone: RadarPresenceZone,
    val transition: RadarPresenceTransition,
    val distanceMeters: Double?,
    val timestampMs: Long,
)

/**
 * Server-returned fee quote and Land Impact weights from step 1 of Second Life's
 * `NewFileAgentInventory` capability.
 *
 * No asset bytes have been transmitted and no L$ has been deducted until [uploaderUrl] is
 * confirmed via `ViewerSession.confirmAssetUpload`.
 */
data class AssetUploadQuote(
    val assetType: String,
    val inventoryType: String,
    val assetTypeCode: Int,
    val invTypeCode: Int,
    val folderId: UUID,
    val name: String,
    val description: String,
    val nextOwnerMask: Int,
    val uploaderUrl: String,
    val uploadPrice: Int,
    val state: String = "upload",
    /** Overall resource / Land Impact weight returned by the simulator for mesh uploads, if present. */
    val resourceCost: Double? = null,
    /** Download / streaming weight returned by the simulator for mesh uploads, if present. */
    val downloadCost: Double? = null,
    /** Physics weight returned by the simulator for mesh uploads, if present. */
    val physicsCost: Double? = null,
    /** Server / simulation weight returned by the simulator for mesh uploads, if present. */
    val serverCost: Double? = null,
) {
    /** Rounded integer Land Impact computed from server weights, or null if no weights were returned. */
    val landImpact: Int?
        get() {
            val maxWeight = listOfNotNull(resourceCost, downloadCost, physicsCost, serverCost).maxOrNull()
                ?: return null
            return max(1, ceil(maxWeight).toInt())
        }
}

/** Result of completing step 2 of `NewFileAgentInventory` after user fee confirmation. */
data class AssetUploadResult(
    val assetId: UUID,
    val inventoryItemId: UUID,
    val folderId: UUID,
    val uploadPrice: Int,
)

/**
 * Parsed Second Life Current Outfit Folder (COF) wearable layer ordering metadata.
 *
 * Second Life Server-Side Appearance (SSA) reads `@<type_code><layer_index>` descriptions on
 * stackable wearable `AT_LINK` items (e.g. `@400`, `@401` for Shirt layers 0 and 1; `@1400`,
 * `@1401` for Tattoo layers 0 and 1) to composite multi-layer wearables in deterministic
 * bottom-to-top order.
 */
data class WearableLayerOrder(
    val wearableType: WearableType,
    val layerIndex: Int,
)

/**
 * Shared codec for formatting and parsing Second Life `@<type_code><layer_index>` COF link
 * descriptions for stackable [WearableType] slots.
 */
object WearableLayerOrderCodec {
    const val ORDER_PREFIX: String = "@"
    const val MAX_LAYER_INDEX: Int = 99

    /**
     * Format a COF link description for [wearableType] at zero-based [layerIndex], or return `null`
     * for non-stackable slots (body parts, Physics) or out-of-range indices.
     */
    fun format(wearableType: WearableType, layerIndex: Int): String? {
        if (!wearableType.allowsMultipleLayers) return null
        if (layerIndex !in 0..MAX_LAYER_INDEX) return null
        return "$ORDER_PREFIX${wearableType.code}${layerIndex.toString().padStart(2, '0')}"
    }

    /**
     * Parse a Second Life `@<type_code><layer_index>` link description, returning `null` if
     * [description] does not match a valid wearable layer order token.
     */
    fun parse(description: String): WearableLayerOrder? {
        val trimmed = description.trim()
        if (!trimmed.startsWith(ORDER_PREFIX)) return null
        val digits = trimmed.substring(ORDER_PREFIX.length)
        if (digits.length < 3 || !digits.all { it in '0'..'9' }) return null
        val typeCode = digits.dropLast(2).toIntOrNull() ?: return null
        val layerIndex = digits.takeLast(2).toIntOrNull() ?: return null
        val wearableType = WearableType.fromCode(typeCode) ?: return null
        return WearableLayerOrder(wearableType = wearableType, layerIndex = layerIndex)
    }

    /**
     * Parse the zero-based layer index for [slot] from [description], returning `null` when
     * [description] is not a valid ordering token for [slot].
     */
    fun parseForSlot(description: String, slot: WearableType): Int? {
        if (!slot.allowsMultipleLayers) return null
        val parsed = parse(description) ?: return null
        return if (parsed.wearableType == slot) parsed.layerIndex else null
    }

    /**
     * Stably sort wearable entries within each stackable [WearableType] slot by their parsed
     * `@<type_code><layer_index>` link description while preserving relative order for entries
     * without ordering metadata and leaving non-stackable slots untouched.
     */
    fun <T> sortBySlotOrder(
        entries: List<T>,
        slotOf: (T) -> WearableType,
        descriptionOf: (T) -> String,
    ): List<T> {
        if (entries.size < 2) return entries
        val grouped = LinkedHashMap<WearableType, MutableList<T>>()
        for (entry in entries) {
            val _ = grouped.getOrPut(slotOf(entry)) { mutableListOf() }.add(entry)
        }
        val result = ArrayList<T>(entries.size)
        for ((slot, slotEntries) in grouped) {
            if (!slot.allowsMultipleLayers || slotEntries.size < 2) {
                val _ = result.addAll(slotEntries)
            } else {
                val sorted = slotEntries.sortedBy { entry ->
                    parseForSlot(descriptionOf(entry), slot) ?: Int.MAX_VALUE
                }
                val _ = result.addAll(sorted)
            }
        }
        return result
    }
}

/** Constants for Second Life `UserReport` / `SendUserReportWithScreenshot` payloads. */
object AbuseReportConstants {
    /** Official Viewer `COMPLAINT_REPORT` (`llfloaterreporter.h` / `lluseroperation.h`). */
    const val COMPLAINT_REPORT: Int = 3
}

/**
 * Standard Second Life abuse report categories matching Official Viewer
 * `indra/newview/skins/default/xui/en/floater_report_abuse.xml` (`llfloaterreporter.cpp`).
 */
enum class AbuseReportCategory(val id: Int, val label: String) {
    AGE_PLAY(1, "Age > Age play"),
    AGE_ADULT_ON_TEEN(2, "Age > Adult resident on Teen Second Life"),
    ASSAULT_COMBAT_SANDBOX(3, "Assault > Combat Sandbox / Unsafe Area"),
    ASSAULT_SAFE_AREA(4, "Assault > Safe Area"),
    ASSAULT_SHOOTING_PUSHING(5, "Assault > Shooting, pushing, or shoving another Resident"),
    DISCLOSURE_REAL_WORLD_INFO(6, "Disclosure > Real world information"),
    DISCLOSURE_MONITORING_CONVERSATIONS(7, "Disclosure > Remotely monitoring conversations"),
    DISCLOSURE_POSTED_LOGS(8, "Disclosure > Shared or posted conversation logs"),
    DISTURBING_PEACE_REGION_RESOURCES(9, "Disturbing the peace > Unfair use of region resources"),
    DISTURBING_PEACE_EXCESSIVE_SCRIPTS(10, "Disturbing the peace > Excessive scripted objects"),
    DISTURBING_PEACE_OBJECT_LITTERING(11, "Disturbing the peace > Object littering"),
    DISTURBING_PEACE_REPETITIVE_SPAM(12, "Disturbing the peace > Repetitive spam"),
    DISTURBING_PEACE_ADVERT_SPAM(13, "Disturbing the peace > Unwanted advert spam"),
    FRAUD_LINDEN_DOLLAR(14, "Fraud > L$"),
    FRAUD_LAND(15, "Fraud > Land"),
    FRAUD_PYRAMID_SCHEME(16, "Fraud > Pyramid scheme or chain letter"),
    FRAUD_US_DOLLAR(17, "Fraud > US$"),
    HARASSMENT_AD_FARMS(18, "Harassment > Advertising farms / visual spam"),
    HARASSMENT_DEFAMATION(19, "Harassment > Defaming individuals or groups"),
    HARASSMENT_IMPEDING_MOVEMENT(20, "Harassment > Impeding movement"),
    HARASSMENT_SEXUAL(21, "Harassment > Sexual harassment"),
    HARASSMENT_SOLICITATIONS(22, "Harassment > Solicitations / inciting others to violate ToS"),
    HARASSMENT_VERBAL_ABUSE(23, "Harassment > Verbal abuse"),
    INDECENCY_OFFENSIVE_CONTENT(24, "Indecency > Broadly offensive content or conduct"),
    INDECENCY_AVATAR_NAME(25, "Indecency > Inappropriate avatar name"),
    INDECENCY_MATURE_IN_PG(26, "Indecency > Mature content in PG region"),
    INDECENCY_INAPPROPRIATE_IN_MATURE(27, "Indecency > Inappropriate content in Mature region"),
    IP_CONTENT_REMOVAL(28, "Intellectual property infringement > Content removal"),
    IP_COPYBOT(29, "Intellectual property infringement > CopyBot or permissions exploit"),
    INTOLERANCE(30, "Intolerance"),
    LAND_ENCROACHMENT_OBJECTS(31, "Land > Encroachment > Objects/textures"),
    LAND_ENCROACHMENT_PARTICLES(32, "Land > Encroachment > Particles"),
    LAND_ENCROACHMENT_TREES(33, "Land > Encroachment > Trees/plants"),
    WAGERING_GAMBLING(34, "Wagering / gambling"),
    OTHER(35, "Other"),
    ;

    companion object {
        fun fromId(id: Int): AbuseReportCategory? = entries.firstOrNull { it.id == id }
    }
}

/** Input payload for submitting a Second Life abuse report via capability or UDP fallback. */
data class AbuseReportRequest(
    val category: AbuseReportCategory,
    val summary: String,
    val details: String = "",
    val abuserId: UUID? = null,
    val abuserName: String? = null,
    val objectId: UUID? = null,
    val objectName: String? = null,
    val position: Vec3? = null,
    val regionName: String? = null,
    val regionId: UUID? = null,
    val screenshotJ2kBytes: ByteArray? = null,
    val screenshotId: UUID? = null,
    val reportType: Int = AbuseReportConstants.COMPLAINT_REPORT,
    val checkFlags: Int = 0,
    val versionString: String? = null,
)

/** Transport path actually used to deliver an abuse report to the simulator. */
enum class AbuseReportTransport {
    CAPABILITY_WITH_SCREENSHOT,
    UDP_FALLBACK,
}

/** Confirmation returned by [app.linkpoint.core.ViewerSession.submitAbuseReport]. */
data class AbuseReportResult(
    val transport: AbuseReportTransport,
    val screenshotUploaded: Boolean,
    val screenshotId: UUID? = null,
    val message: String,
)

/** Pure-JVM serializer for `SendUserReportWithScreenshot` LLSD request payloads. */
object AbuseReportCodec {
    fun toLlsdMap(
        request: AbuseReportRequest,
        resolvedPosition: Vec3,
        resolvedRegionName: String,
        resolvedRegionId: UUID,
        resolvedScreenshotId: UUID,
        resolvedVersionString: String = ViewerIdentity.IDENTITY,
    ): Map<String, Any> = linkedMapOf(
        "report-type" to (request.reportType and 0xFF),
        "category" to (request.category.id and 0xFF),
        "position" to listOf(
            resolvedPosition.x.toDouble(),
            resolvedPosition.y.toDouble(),
            resolvedPosition.z.toDouble(),
        ),
        "check-flags" to (request.checkFlags and 0xFF),
        "screenshot-id" to resolvedScreenshotId,
        "object-id" to (request.objectId ?: Messages.NULL_UUID),
        "abuser-id" to (request.abuserId ?: Messages.NULL_UUID),
        "abuse-region-name" to resolvedRegionName,
        "abuse-region-id" to resolvedRegionId,
        "summary" to request.summary.trim(),
        "details" to request.details.trim(),
        "version-string" to resolvedVersionString,
    )
}

/**
 * Planned `@<type_code><layer_index>` COF/outfit link descriptions and ordered target item UUIDs
 * per stackable [WearableType] slot.
 */
data class WearableLayerOrderPlan(
    val descriptionsByTargetId: Map<UUID, String>,
    val orderedTargetIdsBySlot: Map<WearableType, List<UUID>>,
)

/**
 * Shared planner for Second Life stacked wearable layer ordering across outfit saves, in-place
 * outfit updates, wearable copy saves, folder wear, and Current Outfit Folder (COF) reconciliation.
 */
object WearableLayerOrderPlanner {
    private val NULL_UUID: UUID = UUID(0L, 0L)
    private const val ASSET_TYPE_LINK_FOLDER: Int = 25

    /**
     * Build desired `@<type_code><layer_index>` link descriptions and per-slot ordered target UUIDs
     * from [wornWearables] for all stackable [WearableType] slots.
     *
     * Non-stackable slots (body parts and Physics) are omitted because
     * [WearableLayerOrderCodec.format] returns `null` for them.
     */
    fun plan(wornWearables: Map<WearableType, List<WornWearable>>): WearableLayerOrderPlan {
        val descriptionsByTargetId = LinkedHashMap<UUID, String>()
        val orderedTargetIdsBySlot = LinkedHashMap<WearableType, List<UUID>>()
        for ((slot, layers) in wornWearables) {
            if (!slot.allowsMultipleLayers || layers.isEmpty()) continue
            val validTargetIds = ArrayList<UUID>(layers.size)
            for (worn in layers) {
                if (worn.itemId != NULL_UUID) {
                    validTargetIds += worn.itemId
                }
            }
            if (validTargetIds.isEmpty()) continue
            orderedTargetIdsBySlot[slot] = validTargetIds
            for ((layerIdx, targetId) in validTargetIds.withIndex()) {
                WearableLayerOrderCodec.format(slot, layerIdx)?.let { desc ->
                    descriptionsByTargetId[targetId] = desc
                }
            }
        }
        return WearableLayerOrderPlan(
            descriptionsByTargetId = descriptionsByTargetId,
            orderedTargetIdsBySlot = orderedTargetIdsBySlot,
        )
    }

    /**
     * Resolve the desired link description for an outfit or COF item.
     *
     * For stackable wearable slots, prefers the planned description in [desiredDescriptions],
     * falling back to a valid `@<type_code><layer_index>` token already present on
     * [cofLinkDescription], and finally [fallbackDescription].
     *
     * For non-stackable wearables (body parts, Physics) and non-wearable items, preserves
     * [fallbackDescription] unchanged.
     */
    fun resolveLinkDescription(
        slot: WearableType?,
        targetId: UUID,
        desiredDescriptions: Map<UUID, String>,
        cofLinkDescription: String? = null,
        fallbackDescription: String,
    ): String {
        if (slot == null || !slot.allowsMultipleLayers) return fallbackDescription
        desiredDescriptions[targetId]?.let { return it }
        cofLinkDescription
            ?.takeIf { WearableLayerOrderCodec.parseForSlot(it, slot) != null }
            ?.let { return it }
        return fallbackDescription
    }

    /**
     * Compute the post-replacement worn wearables map when replacing [replacedItemId] (or appending
     * when not found) with [newWorn] in [slot], preserving the replaced layer's exact stack index.
     */
    fun planReplacement(
        currentWearables: Map<WearableType, List<WornWearable>>,
        slot: WearableType,
        newWorn: WornWearable,
        replacedItemId: UUID?,
    ): Map<WearableType, List<WornWearable>> {
        val updated = LinkedHashMap<WearableType, List<WornWearable>>(currentWearables.size + 1)
        updated.putAll(currentWearables)
        val latestLayers = updated[slot].orEmpty()
        updated[slot] = if (!slot.allowsMultipleLayers || latestLayers.isEmpty()) {
            listOf(newWorn)
        } else if (replacedItemId != null && latestLayers.any { it.itemId == replacedItemId }) {
            latestLayers.map { if (it.itemId == replacedItemId) newWorn else it }
        } else {
            latestLayers.filterNot { it.itemId == newWorn.itemId } + newWorn
        }
        return updated
    }

    /**
     * Stably sort stackable slots in [wornWearables] against `@<type_code><layer_index>`
     * descriptions found in [cofItems], leaving non-stackable slots and entries without COF
     * ordering metadata in their relative order.
     */
    fun reconcileWithCof(
        wornWearables: Map<WearableType, List<WornWearable>>,
        cofItems: List<InventoryItem>,
        resolveTargetId: (InventoryItem) -> UUID,
    ): Map<WearableType, List<WornWearable>> {
        if (wornWearables.isEmpty() || cofItems.isEmpty()) return wornWearables
        val cofDescByTargetId = HashMap<UUID, String>(cofItems.size)
        for (entry in cofItems) {
            if (entry.assetType == ASSET_TYPE_LINK_FOLDER) continue
            val targetId = resolveTargetId(entry)
            if (targetId == NULL_UUID) continue
            val existing = cofDescByTargetId[targetId]
            if (existing == null || WearableLayerOrderCodec.parse(entry.description) != null) {
                cofDescByTargetId[targetId] = entry.description
            }
        }
        if (cofDescByTargetId.isEmpty()) return wornWearables

        var changed = false
        val reconciled = LinkedHashMap<WearableType, List<WornWearable>>(wornWearables.size)
        for ((slot, layers) in wornWearables) {
            if (!slot.allowsMultipleLayers || layers.size < 2) {
                reconciled[slot] = layers
            } else {
                val sorted = WearableLayerOrderCodec.sortBySlotOrder(
                    entries = layers,
                    slotOf = { slot },
                    descriptionOf = { worn -> cofDescByTargetId[worn.itemId].orEmpty() },
                )
                if (sorted != layers) changed = true
                reconciled[slot] = sorted
            }
        }
        return if (changed) reconciled else wornWearables
    }
}

/** Single LSL runtime warning, error, or `DEBUG_CHANNEL` message (`CHAT_TYPE_DEBUG_MSG`). */
data class ScriptDebugEntry(
    val id: Long,
    val objectId: UUID,
    val objectName: String,
    val ownerId: UUID?,
    val position: Vec3,
    val message: String,
    val timestampMs: Long,
)

/** Per-object grouping of script debug messages for tabbed inspection and world error markers. */
data class ScriptDebugObjectGroup(
    val objectId: UUID,
    val objectName: String,
    val ownerId: UUID?,
    val position: Vec3,
    val entries: List<ScriptDebugEntry>,
    val unreadCount: Int,
    val lastTimestampMs: Long,
)

/** Immutable snapshot of session-scoped script debug messages exposed by [app.linkpoint.core.ViewerSession]. */
data class ScriptDebugState(
    val entries: List<ScriptDebugEntry> = emptyList(),
    val groups: List<ScriptDebugObjectGroup> = emptyList(),
    val unreadCount: Int = 0,
)

/**
 * Thread-safe, bounded session store for `CHAT_TYPE_DEBUG_MSG` (`chatType == 6`) messages.
 *
 * Caps retained messages per offending object ([maxPerObject]) and across the whole session
 * ([maxTotal]) so runaway LSL loops cannot exhaust memory.
 */
class ScriptDebugStore(
    private val maxPerObject: Int = DEFAULT_MAX_PER_OBJECT,
    private val maxTotal: Int = DEFAULT_MAX_TOTAL,
) {
    private val lock = Any()
    private val allEntries = ArrayDeque<ScriptDebugEntry>()
    private val entriesByObject = LinkedHashMap<UUID, ArrayDeque<ScriptDebugEntry>>()
    private val unreadByObject = HashMap<UUID, Int>()

    fun record(entry: ScriptDebugEntry): ScriptDebugState = synchronized(lock) {
        val objectQueue = entriesByObject.getOrPut(entry.objectId) { ArrayDeque() }
        objectQueue.addLast(entry)
        allEntries.addLast(entry)
        val currentUnread = unreadByObject[entry.objectId] ?: 0
        unreadByObject[entry.objectId] = (currentUnread + 1).coerceAtMost(maxPerObject)

        while (objectQueue.size > maxPerObject) {
            val evicted = objectQueue.removeFirst()
            removeFromAllEntries(evicted.id)
        }
        while (allEntries.size > maxTotal) {
            val evicted = allEntries.removeFirst()
            val q = entriesByObject[evicted.objectId]
            if (q != null) {
                if (q.firstOrNull()?.id == evicted.id) {
                    q.removeFirst()
                } else {
                    q.removeAll { it.id == evicted.id }
                }
                if (q.isEmpty()) {
                    entriesByObject.remove(evicted.objectId)
                    unreadByObject.remove(evicted.objectId)
                } else {
                    val unread = unreadByObject[evicted.objectId] ?: 0
                    if (unread > q.size) {
                        unreadByObject[evicted.objectId] = q.size
                    }
                }
            }
        }
        buildSnapshotLocked()
    }

    fun markRead(objectId: UUID? = null): ScriptDebugState = synchronized(lock) {
        if (objectId == null) {
            unreadByObject.clear()
        } else {
            unreadByObject.remove(objectId)
        }
        buildSnapshotLocked()
    }

    fun clearObject(objectId: UUID): ScriptDebugState = synchronized(lock) {
        if (entriesByObject.remove(objectId) != null) {
            unreadByObject.remove(objectId)
            allEntries.removeAll { it.objectId == objectId }
        }
        buildSnapshotLocked()
    }

    fun clearAll(): ScriptDebugState = synchronized(lock) {
        allEntries.clear()
        entriesByObject.clear()
        unreadByObject.clear()
        ScriptDebugState()
    }

    fun purgeMuted(isMuted: (objectId: UUID, objectName: String, ownerId: UUID?) -> Boolean): ScriptDebugState = synchronized(lock) {
        val removedIds = HashSet<UUID>()
        for ((objectId, queue) in entriesByObject) {
            val latest = queue.lastOrNull() ?: continue
            if (isMuted(objectId, latest.objectName, latest.ownerId)) {
                removedIds += objectId
            }
        }
        if (removedIds.isNotEmpty()) {
            for (id in removedIds) {
                entriesByObject.remove(id)
                unreadByObject.remove(id)
            }
            allEntries.removeAll { it.objectId in removedIds }
        }
        buildSnapshotLocked()
    }

    fun snapshot(): ScriptDebugState = synchronized(lock) {
        buildSnapshotLocked()
    }

    private fun removeFromAllEntries(entryId: Long) {
        val idx = allEntries.indexOfFirst { it.id == entryId }
        if (idx >= 0) {
            allEntries.removeAt(idx)
        }
    }

    private fun buildSnapshotLocked(): ScriptDebugState {
        if (allEntries.isEmpty()) return ScriptDebugState()
        val groups = entriesByObject.entries
            .mapNotNull { (objectId, queue) ->
                val list = queue.toList()
                val latest = list.lastOrNull() ?: return@mapNotNull null
                val unread = (unreadByObject[objectId] ?: 0).coerceIn(0, list.size)
                ScriptDebugObjectGroup(
                    objectId = objectId,
                    objectName = latest.objectName,
                    ownerId = latest.ownerId,
                    position = latest.position,
                    entries = list,
                    unreadCount = unread,
                    lastTimestampMs = latest.timestampMs,
                )
            }
            .sortedByDescending { it.lastTimestampMs }
        val totalUnread = groups.sumOf { it.unreadCount }
        return ScriptDebugState(
            entries = allEntries.toList(),
            groups = groups,
            unreadCount = totalUnread,
        )
    }

    companion object {
        const val DEFAULT_MAX_PER_OBJECT: Int = 200
        const val DEFAULT_MAX_TOTAL: Int = 500
    }
}

/**
 * Resident name presentation format matching Second Life / Firestorm preferences.
 */
enum class DisplayNameFormat(val key: String) {
    /** Show only the resident's display name (e.g. `Luna ★`). */
    DISPLAY_NAME_ONLY("display_only"),

    /** Show display name with username when customized (e.g. `Luna ★ (luna.resident)`), or display name alone when default. */
    DISPLAY_NAME_WITH_USERNAME("display_and_username"),

    /** Show only the legacy Second Life name (e.g. `Luna Resident`). */
    LEGACY_ONLY("legacy_only"),
    ;

    companion object {
        val DEFAULT: DisplayNameFormat = DISPLAY_NAME_WITH_USERNAME

        fun fromKey(raw: String?): DisplayNameFormat = entries.firstOrNull { it.key.equals(raw?.trim(), ignoreCase = true) || it.name.equals(raw?.trim(), ignoreCase = true) }
            ?: DEFAULT
    }
}

/**
 * Pure-JVM cached resident identity returned by `GetDisplayNames`, `DisplayNameUpdate`,
 * or seeded from legacy UDP `UUIDNameReply`.
 */
data class AvatarName(
    val agentId: UUID,
    val username: String,
    val displayName: String,
    val legacyFirstName: String,
    val legacyLastName: String,
    val isDisplayNameDefault: Boolean = true,
    /** Epoch millis when the resident may next change their display name (0 if unknown/allowed now). */
    val nextUpdateMs: Long = 0L,
    /** Epoch millis when this cache entry expires and should be re-queried. */
    val expiresAtMs: Long = 0L,
) {
    /** Classic `"First Last"` legacy name (or username if legacy fields are absent). */
    val legacyFullName: String
        get() = listOf(legacyFirstName.trim(), legacyLastName.trim())
            .filter { it.isNotEmpty() }
            .joinToString(" ")
            .ifBlank { username.trim() }

    /** Canonical dot-separated username (e.g. `luna.resident` or `john.doe`). */
    val canonicalUsername: String
        get() {
            val clean = username.trim()
            if (clean.isNotEmpty()) return clean
            val first = legacyFirstName.trim().lowercase()
            val last = legacyLastName.trim().lowercase()
            return when {
                first.isEmpty() -> ""
                last.isEmpty() -> first
                else -> "$first.$last"
            }
        }

    fun isExpired(nowMs: Long): Boolean = expiresAtMs > 0L && nowMs >= expiresAtMs

    /**
     * Format this resident's name according to [mode], matching Official Viewer / Firestorm conventions:
     * - [DisplayNameFormat.DISPLAY_NAME_ONLY]: custom or default display name (falling back to legacy name).
     * - [DisplayNameFormat.DISPLAY_NAME_WITH_USERNAME]: `"Display Name (username)"` for custom display names,
     *   and `"Display Name"` without redundant parenthetical when [isDisplayNameDefault] is true.
     * - [DisplayNameFormat.LEGACY_ONLY]: `"First Last"` legacy name.
     */
    fun format(mode: DisplayNameFormat): String {
        val cleanDisplay = displayName.trim()
        val legacy = legacyFullName
        val user = canonicalUsername
        return when (mode) {
            DisplayNameFormat.DISPLAY_NAME_ONLY -> cleanDisplay.ifEmpty { legacy }

            DisplayNameFormat.DISPLAY_NAME_WITH_USERNAME -> {
                val base = cleanDisplay.ifEmpty { legacy }
                if (isDisplayNameDefault || user.isEmpty() || base.equals(user, ignoreCase = true)) {
                    base
                } else {
                    "$base ($user)"
                }
            }

            DisplayNameFormat.LEGACY_ONLY -> legacy.ifEmpty { cleanDisplay }
        }
    }

    companion object {
        /** Build a fallback [AvatarName] from a legacy UDP `UUIDNameReply` (`first`, `last`). */
        fun fromLegacy(
            agentId: UUID,
            firstName: String,
            lastName: String,
            expiresAtMs: Long = Long.MAX_VALUE,
        ): AvatarName {
            val cleanFirst = firstName.trim()
            val cleanLast = lastName.trim()
            val full = listOf(cleanFirst, cleanLast).filter { it.isNotEmpty() }.joinToString(" ")
            val user = when {
                cleanFirst.isEmpty() -> ""
                cleanLast.isEmpty() -> cleanFirst.lowercase()
                else -> "${cleanFirst.lowercase()}.${cleanLast.lowercase()}"
            }
            val display = if (cleanLast.equals("Resident", ignoreCase = true) && cleanFirst.isNotEmpty()) {
                cleanFirst
            } else {
                full
            }
            return AvatarName(
                agentId = agentId,
                username = user,
                displayName = display,
                legacyFirstName = cleanFirst,
                legacyLastName = cleanLast,
                isDisplayNameDefault = true,
                nextUpdateMs = 0L,
                expiresAtMs = expiresAtMs,
            )
        }
    }
}

/** Client-side validation outcome for `SetDisplayName`. */
sealed class DisplayNameValidationResult {
    data class Valid(val normalized: String) : DisplayNameValidationResult()
    data class Invalid(val reason: Reason) : DisplayNameValidationResult()

    enum class Reason {
        EMPTY,
        TOO_LONG,
        INVALID_CHARACTERS,
    }
}

/** Pure-JVM client-side validator for Second Life display names (1..31 Unicode code points, no control chars). */
object DisplayNameValidator {
    const val MAX_LENGTH_CODE_POINTS: Int = 31
    const val COOLDOWN_DAYS: Int = 7

    fun validate(raw: String): DisplayNameValidationResult {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            return DisplayNameValidationResult.Invalid(DisplayNameValidationResult.Reason.EMPTY)
        }
        val codePoints = trimmed.codePointCount(0, trimmed.length)
        if (codePoints > MAX_LENGTH_CODE_POINTS) {
            return DisplayNameValidationResult.Invalid(DisplayNameValidationResult.Reason.TOO_LONG)
        }
        var i = 0
        while (i < trimmed.length) {
            val cp = trimmed.codePointAt(i)
            val type = Character.getType(cp)
            if (cp == '\n'.code || cp == '\r'.code || cp == '\t'.code || type == Character.CONTROL.toInt()) {
                return DisplayNameValidationResult.Invalid(DisplayNameValidationResult.Reason.INVALID_CHARACTERS)
            }
            i += Character.charCount(cp)
        }
        return DisplayNameValidationResult.Valid(trimmed)
    }
}

/** Result of submitting an own display name change via `SetDisplayName` + `SetDisplayNameReply`. */
sealed class SetDisplayNameResult {
    data class Accepted(val avatarName: AvatarName) : SetDisplayNameResult()
    data class Cooldown(val nextUpdateMs: Long, val reason: String = "") : SetDisplayNameResult()
    data class Rejected(val reason: String) : SetDisplayNameResult()
    data object CapabilityUnavailable : SetDisplayNameResult()
}

/** Filter category for the persistent Notification Center drawer. */
@Serializable
enum class NotificationCategory {
    ACTIONABLE,
    LINKS,
    ALERTS,
}

/** Specific source/payload type of a unified [NotificationRecord]. */
@Serializable
enum class NotificationKind {
    SCRIPT_PERMISSION,
    EXPERIENCE_PERMISSION,
    WEB_LINK,
    OFFER,
    SCRIPT_DIALOG,
    SIMULATOR_ALERT,
    MISSED_VOICE_CALL,
    GROUP_NOTICE,
    FRIEND_PRESENCE,
}

/** Specific offer subtype for [NotificationKind.OFFER] records so resolved/dismissed history cards retain their icon. */
@Serializable
enum class NotificationOfferSubtype {
    LURE,
    TELEPORT_REQUEST,
    FRIEND,
    INVENTORY,
    GROUP_INVITATION,
    CONFERENCE_INVITATION,
}

/** Lifecycle status of a notification card in the Notification Center. */
@Serializable
enum class NotificationStatus {
    UNREAD,
    READ,
    RESOLVED,
    DISMISSED,
    EXPIRED,
}

/**
 * Unified persistent notification record for alerts, web links (`LoadURL` / `IM_GOTO_URL`),
 * offers (teleport lures, friend requests, inventory offers, group invites), script dialogs,
 * and script permission requests.
 */
@Serializable
data class NotificationRecord(
    val id: String,
    val category: NotificationCategory,
    val kind: NotificationKind,
    val title: String,
    val subtitle: String = "",
    val body: String = "",
    val timestampMs: Long,
    val status: NotificationStatus = NotificationStatus.UNREAD,
    val resolutionSummary: String? = null,
    val requiresCaution: Boolean = false,
    val modal: Boolean = false,
    /** Validated or raw URL for [NotificationKind.WEB_LINK] entries. */
    val url: String? = null,
    /** Extracted destination host for [NotificationKind.WEB_LINK] entries. */
    val host: String? = null,
    /** Optional sender/object UUID string for actions like Mute/Block or correlating live queues. */
    val senderId: String? = null,
    /** Optional sender display name for Block actions. */
    val senderName: String? = null,
    /** Whether [senderId] refers to an object (true) or resident (false). */
    val senderIsObject: Boolean = false,
    /** Correlates with [PendingOffer.id], [ScriptDialog], or [ScriptPermissionPrompt] in live session queues. */
    val referenceId: String? = null,
    /** True for notifications tied to a live simulator session channel (e.g. script dialogs/permissions). */
    val sessionBound: Boolean = false,
    /** Optional offer subtype for [NotificationKind.OFFER] entries so resolved/dismissed cards retain their original icon. */
    val offerSubtype: NotificationOfferSubtype? = null,
    /** Voice session UUID string for [NotificationKind.MISSED_VOICE_CALL] callback actions. */
    val voiceSessionId: String? = null,
    /** Whether a [NotificationKind.MISSED_VOICE_CALL] record was a group voice call (true) or P2P call (false). */
    val voiceIsGroupCall: Boolean = false,
    /** Optional group UUID string for [NotificationKind.GROUP_NOTICE] entries. */
    val groupId: String? = null,
    /** Whether a [NotificationKind.GROUP_NOTICE] entry carries an inventory attachment. */
    val hasAttachment: Boolean = false,
    /** Optional attachment display name for [NotificationKind.GROUP_NOTICE] entries. */
    val attachmentName: String? = null,
    /** Optional attachment asset type label (e.g. "Object", "Landmark") for [NotificationKind.GROUP_NOTICE] entries. */
    val attachmentTypeLabel: String? = null,
) {
    val isActive: Boolean get() = status == NotificationStatus.UNREAD || status == NotificationStatus.READ
    val isHistory: Boolean get() = !isActive

    companion object {
        const val FRIEND_PRESENCE_ONLINE = "online"
        const val FRIEND_PRESENCE_OFFLINE = "offline"
    }
}

/** Per-account persisted Notification Center snapshot. */
@Serializable
data class PersistedNotifications(
    val items: List<NotificationRecord> = emptyList(),
    val doNotDisturb: Boolean = false,
)

/**
 * Pure-JVM persistence hook for per-account Notification Center state, modeled on [MuteCacheStore].
 * Implementations live in `:app` (e.g. `Prefs`) so `:core` remains free of Android imports.
 */
interface NotificationStore {
    fun load(agentId: UUID): PersistedNotifications?
    fun save(agentId: UUID, state: PersistedNotifications)
}

/** Default in-memory [NotificationStore] so standalone [app.linkpoint.core.ViewerSession] works without Android Prefs. */
class InMemoryNotificationStore : NotificationStore {
    private val map = ConcurrentHashMap<UUID, PersistedNotifications>()
    override fun load(agentId: UUID): PersistedNotifications? = map[agentId]
    override fun save(agentId: UUID, state: PersistedNotifications) {
        map[agentId] = state
    }
}

/** JSON codec and retention helpers for [PersistedNotifications]. */
object NotificationCodec {
    const val MAX_HISTORY = 200

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(state: PersistedNotifications): String = json.encodeToString(state.copy(items = state.items.take(MAX_HISTORY)))

    fun decode(raw: String): PersistedNotifications? = if (raw.isBlank()) {
        null
    } else {
        runCatching {
            val decoded = json.decodeFromString<PersistedNotifications>(raw)
            decoded.copy(items = decoded.items.take(MAX_HISTORY))
        }.getOrNull()
    }
}

/** Result of validating an external `LoadURL` or `IM_GOTO_URL` link. */
sealed class LoadUrlValidationResult {
    data class Valid(
        val url: String,
        val scheme: String,
        val host: String,
    ) : LoadUrlValidationResult()

    data class Rejected(val reason: String) : LoadUrlValidationResult()
}

/**
 * Pure-JVM validator for `LoadURL` (`Low 194`) and `IM_GOTO_URL` (`28`) links.
 * Only `https` and `http` schemes with a non-blank host are permitted.
 */
object LoadUrlValidator {
    fun validate(rawUrl: String?): LoadUrlValidationResult {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return LoadUrlValidationResult.Rejected("Empty URL")
        if (trimmed.any { it.isISOControl() || it.isWhitespace() }) {
            return LoadUrlValidationResult.Rejected("URL contains invalid whitespace or control characters")
        }
        val uri = runCatching { URI(trimmed) }.getOrNull()
            ?: return LoadUrlValidationResult.Rejected("Malformed URL")
        val scheme = uri.scheme?.lowercase()
            ?: return LoadUrlValidationResult.Rejected("Missing URL scheme")
        if (scheme != "https" && scheme != "http") {
            return LoadUrlValidationResult.Rejected("Unsupported scheme '$scheme' (only https and http are allowed)")
        }
        val host = uri.host?.takeIf { it.isNotBlank() }
            ?: return LoadUrlValidationResult.Rejected("URL must include a destination host")
        return LoadUrlValidationResult.Valid(
            url = trimmed,
            scheme = scheme,
            host = host,
        )
    }
}

/**
 * Second Life `EMeanCollisionType` values from `MeanCollisionAlert` (Low 136).
 */
enum class MeanCollisionType(val code: Int, val description: String) {
    NONE(0, "collided with you"),
    BUMP(1, "bumped into you"),
    PUSH_OBJECT(2, "pushed you with llPushObject"),
    SELECTED_OBJECT(3, "hit you with a selected object"),
    SCRIPTED_OBJECT(4, "hit you with a scripted object"),
    PHYSICAL_OBJECT(5, "hit you with a physical object"),
    UNKNOWN(-1, "collided with you"),
    ;

    companion object {
        fun fromCode(code: Int): MeanCollisionType = when (code) {
            0 -> NONE
            1 -> BUMP
            2 -> PUSH_OBJECT
            3 -> SELECTED_OBJECT
            4 -> SCRIPTED_OBJECT
            5 -> PHYSICAL_OBJECT
            else -> UNKNOWN
        }
    }
}

/** One decoded entry from a `MeanCollisionAlert` (Low 136) `MeanCollision` variable block. */
data class MeanCollisionEntry(
    val perpetratorId: UUID,
    val timeSeconds: Long,
    val magnitude: Float,
    val type: MeanCollisionType,
    val rawType: Int,
)

/** Session-level structured collision alert record stored in [app.linkpoint.core.ViewerSession.meanCollisions]. */
data class MeanCollisionEvent(
    val id: Long,
    val perpetratorId: UUID,
    val perpetratorName: String?,
    val timeSeconds: Long,
    val magnitude: Float,
    val type: MeanCollisionType,
    val rawType: Int,
    val receivedAtMs: Long,
)

/**
 * Bitflags for each cell byte in a Second Life / OpenSim `ParcelOverlay` (High 24) 64x64 grid
 * (`llparcel.h`). Each cell covers a 4m x 4m square in a 256m x 256m region.
 */
object ParcelOverlayFlags {
    /** Low nibble mask for parcel ownership/status color code. */
    const val COLOR_MASK: Int = 0x0F

    /** Unowned / public land (`PARCEL_PUBLIC`). */
    const val OWNERSHIP_PUBLIC: Int = 0x00

    /** Owned by another resident (`PARCEL_OWNED`). */
    const val OWNERSHIP_OWNED: Int = 0x01

    /** Owned by a group (`PARCEL_GROUP`). */
    const val OWNERSHIP_GROUP: Int = 0x02

    /** Owned by the current resident (`PARCEL_SELF`). */
    const val OWNERSHIP_SELF: Int = 0x03

    /** Listed for sale (`PARCEL_FOR_SALE`). */
    const val OWNERSHIP_FOR_SALE: Int = 0x04

    /** Listed for auction (`PARCEL_AUCTION`). */
    const val OWNERSHIP_AUCTION: Int = 0x05

    /** Parcel border along the western edge of this 4m cell (`PARCEL_WEST_LINE`). */
    const val WEST_LINE: Int = 0x20

    /** Parcel border along the southern edge of this 4m cell (`PARCEL_SOUTH_LINE`). */
    const val SOUTH_LINE: Int = 0x40

    /** Avatars on this parcel are hidden from outside (`PARCEL_HIDDENAVS`). */
    const val HIDDEN_AVS: Int = 0x80
}

/**
 * A 4m-aligned rectangle within a 256m x 256m region (`0f..256f`, `west < east`, `south < north`)
 * used for `ParcelPropertiesRequest`, `ParcelDivide`, and `ParcelJoin`.
 */
data class ParcelSelectionBounds(
    val west: Float,
    val south: Float,
    val east: Float,
    val north: Float,
) {
    val widthMeters: Float get() = east - west
    val heightMeters: Float get() = north - south
    val areaSqm: Int get() = (widthMeters * heightMeters).roundToInt().coerceAtLeast(0)

    fun isValid(): Boolean = west.isFinite() &&
        south.isFinite() &&
        east.isFinite() &&
        north.isFinite() &&
        west in 0f..REGION_SIZE_METERS &&
        south in 0f..REGION_SIZE_METERS &&
        east in 0f..REGION_SIZE_METERS &&
        north in 0f..REGION_SIZE_METERS &&
        west < east &&
        south < north &&
        isAlignedToGrid(west) &&
        isAlignedToGrid(south) &&
        isAlignedToGrid(east) &&
        isAlignedToGrid(north)

    companion object {
        const val GRID_STEP_METERS: Float = 4f
        const val REGION_SIZE_METERS: Float = 256f
        const val GRID_CELLS_PER_AXIS: Int = 64

        fun isAlignedToGrid(meters: Float): Boolean {
            if (!meters.isFinite()) return false
            val steps = meters / GRID_STEP_METERS
            return kotlin.math.abs(steps - steps.roundToInt()) < 1e-4f
        }

        /** Snap [meters] to the nearest 4m grid boundary clamped to `[0f, 256f]`. */
        fun snapCoordinate(meters: Float): Float {
            if (!meters.isFinite()) return 0f
            val clamped = meters.coerceIn(0f, REGION_SIZE_METERS)
            val steps = (clamped / GRID_STEP_METERS).roundToInt().coerceIn(0, GRID_CELLS_PER_AXIS)
            return steps * GRID_STEP_METERS
        }

        /**
         * Validate and normalize raw region bounds into a 4m-aligned [ParcelSelectionBounds].
         * Rejects non-finite, out-of-range (`< 0f` or `> 256f`), inverted (`west >= east` or
         * `south >= north`), or degenerate bounds by returning `null`.
         */
        fun normalizeOrNull(
            west: Float,
            south: Float,
            east: Float,
            north: Float,
        ): ParcelSelectionBounds? {
            if (!west.isFinite() || !south.isFinite() || !east.isFinite() || !north.isFinite()) {
                return null
            }
            if (west < 0f || south < 0f || east > REGION_SIZE_METERS || north > REGION_SIZE_METERS) {
                return null
            }
            if (west >= east || south >= north) {
                return null
            }
            val snappedWest = snapCoordinate(west)
            val snappedSouth = snapCoordinate(south)
            val snappedEast = snapCoordinate(east)
            val snappedNorth = snapCoordinate(north)
            if (snappedWest >= snappedEast || snappedSouth >= snappedNorth) {
                return null
            }
            return ParcelSelectionBounds(
                west = snappedWest,
                south = snappedSouth,
                east = snappedEast,
                north = snappedNorth,
            )
        }

        /**
         * Convert two arbitrary drag endpoints in region coordinates (`0f..256f`) into a valid
         * 4m-snapped rectangle covering at least one 4m x 4m cell.
         */
        fun fromDragPoints(
            startX: Float,
            startY: Float,
            endX: Float,
            endY: Float,
        ): ParcelSelectionBounds {
            val minX = minOf(startX, endX).coerceIn(0f, REGION_SIZE_METERS)
            val maxX = maxOf(startX, endX).coerceIn(0f, REGION_SIZE_METERS)
            val minY = minOf(startY, endY).coerceIn(0f, REGION_SIZE_METERS)
            val maxY = maxOf(startY, endY).coerceIn(0f, REGION_SIZE_METERS)

            var westCell = floor(minX / GRID_STEP_METERS).toInt().coerceIn(0, GRID_CELLS_PER_AXIS - 1)
            var eastCell = ceil(maxX / GRID_STEP_METERS).toInt().coerceIn(1, GRID_CELLS_PER_AXIS)
            if (eastCell <= westCell) {
                eastCell = (westCell + 1).coerceAtMost(GRID_CELLS_PER_AXIS)
                westCell = (eastCell - 1).coerceAtLeast(0)
            }

            var southCell = floor(minY / GRID_STEP_METERS).toInt().coerceIn(0, GRID_CELLS_PER_AXIS - 1)
            var northCell = ceil(maxY / GRID_STEP_METERS).toInt().coerceIn(1, GRID_CELLS_PER_AXIS)
            if (northCell <= southCell) {
                northCell = (southCell + 1).coerceAtMost(GRID_CELLS_PER_AXIS)
                southCell = (northCell - 1).coerceAtLeast(0)
            }

            return ParcelSelectionBounds(
                west = westCell * GRID_STEP_METERS,
                south = southCell * GRID_STEP_METERS,
                east = eastCell * GRID_STEP_METERS,
                north = northCell * GRID_STEP_METERS,
            )
        }
    }
}

/**
 * Assembled 64x64 (4096-cell) region parcel overlay built from 4 inbound `ParcelOverlay` (High 24)
 * quadrants (`SequenceID` 0..3, 1024 bytes each, 16 rows x 64 columns per quadrant, south-to-north).
 */
class ParcelOverlayGrid(
    val cells: ByteArray,
    val receivedQuadrantsMask: Int,
    val revision: Long,
) {
    val isComplete: Boolean
        get() = (receivedQuadrantsMask and ALL_QUADRANTS_MASK) == ALL_QUADRANTS_MASK

    val hasAnyData: Boolean
        get() = receivedQuadrantsMask != 0

    /** Raw unsigned cell byte (`0..255`) at 4m grid coordinate `(gridX, gridY)` in `0..63`. */
    fun cellAt(gridX: Int, gridY: Int): Int {
        if (gridX !in 0 until GRID_SIZE || gridY !in 0 until GRID_SIZE) return 0
        val idx = gridY * GRID_SIZE + gridX
        if (idx >= cells.size) return 0
        return cells[idx].toInt() and 0xFF
    }

    /** Ownership color code (`ParcelOverlayFlags.OWNERSHIP_*`) at `(gridX, gridY)`. */
    fun ownershipAt(gridX: Int, gridY: Int): Int = cellAt(gridX, gridY) and ParcelOverlayFlags.COLOR_MASK

    /** True when the cell at `(gridX, gridY)` has a western parcel boundary line. */
    fun hasWestBorder(gridX: Int, gridY: Int): Boolean = (cellAt(gridX, gridY) and ParcelOverlayFlags.WEST_LINE) != 0

    /** True when the cell at `(gridX, gridY)` has a southern parcel boundary line. */
    fun hasSouthBorder(gridX: Int, gridY: Int): Boolean = (cellAt(gridX, gridY) and ParcelOverlayFlags.SOUTH_LINE) != 0

    /**
     * Return a new [ParcelOverlayGrid] with quadrant [sequenceId] (`0..3`) populated from [data].
     * Invalid sequence IDs or empty payloads return `this` unchanged.
     */
    fun withQuadrant(
        sequenceId: Int,
        data: ByteArray,
    ): ParcelOverlayGrid {
        if (sequenceId !in 0 until QUADRANT_COUNT || data.isEmpty()) return this
        val nextCells = if (cells.size == TOTAL_CELLS) {
            cells.copyOf()
        } else {
            ByteArray(TOTAL_CELLS).also { dst ->
                cells.copyInto(dst, endIndex = minOf(cells.size, TOTAL_CELLS))
            }
        }
        val copyLen = minOf(data.size, QUADRANT_SIZE)
        data.copyInto(
            destination = nextCells,
            destinationOffset = sequenceId * QUADRANT_SIZE,
            startIndex = 0,
            endIndex = copyLen,
        )
        return ParcelOverlayGrid(
            cells = nextCells,
            receivedQuadrantsMask = receivedQuadrantsMask or (1 shl sequenceId),
            revision = revision + 1L,
        )
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ParcelOverlayGrid) return false
        return receivedQuadrantsMask == other.receivedQuadrantsMask &&
            revision == other.revision &&
            cells.contentEquals(other.cells)
    }

    override fun hashCode(): Int {
        var result = cells.contentHashCode()
        result = 31 * result + receivedQuadrantsMask
        result = 31 * result + revision.hashCode()
        return result
    }

    companion object {
        const val GRID_SIZE: Int = 64
        const val QUADRANT_COUNT: Int = 4
        const val QUADRANT_SIZE: Int = 1024
        const val TOTAL_CELLS: Int = GRID_SIZE * GRID_SIZE
        const val ALL_QUADRANTS_MASK: Int = 0x0F

        val EMPTY: ParcelOverlayGrid = ParcelOverlayGrid(
            cells = ByteArray(TOTAL_CELLS),
            receivedQuadrantsMask = 0,
            revision = 0L,
        )
    }
}

/** Result of submitting a `ParcelDivide` or `ParcelJoin` request via `ViewerSession`. */
sealed class ParcelBoundaryOpResult {
    data class Sent(val bounds: ParcelSelectionBounds) : ParcelBoundaryOpResult()

    data object Disconnected : ParcelBoundaryOpResult()

    data object InvalidBounds : ParcelBoundaryOpResult()

    data object NotAuthorized : ParcelBoundaryOpResult()
}

/**
 * Outcome wrapper for optional simulator capability resource requests (`GetObjectCost`,
 * `AttachmentResources`, `LandResources`) so UI surfaces can distinguish loaded data,
 * missing/unsupported simulator capabilities, and transient request errors.
 */
sealed class CapabilityResourceResult<out T> {
    data class Available<T>(val data: T) : CapabilityResourceResult<T>()

    data object CapabilityUnavailable : CapabilityResourceResult<Nothing>()

    data class Error(val message: String) : CapabilityResourceResult<Nothing>()
}

/**
 * Aggregated script memory (bytes/KB) and HTTP-in URL usage summary returned by
 * `AttachmentResources` and `LandResources` (`ScriptResourceSummary`).
 */
data class ScriptResourceSummary(
    val usedMemoryBytes: Long = 0L,
    val availableMemoryBytes: Long? = null,
    val usedUrls: Int = 0,
    val availableUrls: Int? = null,
) {
    val usedMemoryKb: Long get() = bytesToKb(usedMemoryBytes)
    val availableMemoryKb: Long? get() = availableMemoryBytes?.let(::bytesToKb)

    companion object {
        internal fun bytesToKb(bytes: Long): Long {
            if (bytes <= 0L) return 0L
            return if (bytes < 1024L) 1L else bytes / 1024L
        }

        fun parseFromSummaryList(summaryList: List<Any?>?): ScriptResourceSummary? {
            if (summaryList.isNullOrEmpty()) return null
            var usedMem: Long? = null
            var availMem: Long? = null
            var usedUrls: Int? = null
            var availUrls: Int? = null
            for (item in summaryList) {
                val m = item.asLlsdMap() ?: continue
                val type = (m["type"] as? String)?.trim()?.lowercase() ?: continue
                val amount = readLong(m, "amount", "used")
                val available = readLong(m, "available")
                when (type) {
                    "memory" -> {
                        if (amount != null) usedMem = amount.coerceAtLeast(0L)
                        if (available != null) availMem = available.coerceAtLeast(0L)
                    }

                    "urls" -> {
                        if (amount != null) usedUrls = amount.coerceAtLeast(0L).toInt()
                        if (available != null) availUrls = available.coerceAtLeast(0L).toInt()
                    }
                }
            }
            if (usedMem == null && availMem == null && usedUrls == null && availUrls == null) return null
            return ScriptResourceSummary(
                usedMemoryBytes = usedMem ?: 0L,
                availableMemoryBytes = availMem,
                usedUrls = usedUrls ?: 0,
                availableUrls = availUrls,
            )
        }
    }
}

/** Per-attachment script memory and URL usage returned by `AttachmentResources`. */
data class AttachmentScriptEntry(
    val objectId: UUID,
    val name: String,
    val attachmentPoint: String,
    val memoryBytes: Long,
    val urls: Int,
) {
    val memoryKb: Long get() = ScriptResourceSummary.bytesToKb(memoryBytes)
}

/** Parsed response from the `AttachmentResources` capability. */
data class AttachmentResourcesReport(
    val summary: ScriptResourceSummary,
    val attachments: List<AttachmentScriptEntry>,
) {
    companion object {
        fun parseFromLlsdResponse(root: Any?): AttachmentResourcesReport? {
            val map = root.asLlsdMap() ?: return null
            val hasAttachmentsKey = map.containsKey("attachments") || map.containsKey("objects")
            val hasSummaryKey = map.containsKey("summary")
            if (!hasAttachmentsKey && !hasSummaryKey) return null

            val parsedEntries = mutableListOf<AttachmentScriptEntry>()
            val attachmentsList = map["attachments"].asLlsdList()
            if (attachmentsList != null) {
                for (bucketRaw in attachmentsList) {
                    val bucket = bucketRaw.asLlsdMap() ?: continue
                    val location = (bucket["location"] as? String)?.trim().orEmpty()
                    val objects = bucket["objects"].asLlsdList().orEmpty()
                    for (objRaw in objects) {
                        parseAttachmentObject(objRaw.asLlsdMap(), location)?.let(parsedEntries::add)
                    }
                }
            }
            // Fallback for flat top-level "objects" arrays if a grid returns them directly.
            if (parsedEntries.isEmpty()) {
                val flatObjects = map["objects"].asLlsdList().orEmpty()
                for (objRaw in flatObjects) {
                    val objMap = objRaw.asLlsdMap() ?: continue
                    val location = (objMap["location"] as? String)?.trim().orEmpty()
                    parseAttachmentObject(objMap, location)?.let(parsedEntries::add)
                }
            }

            val sorted = parsedEntries.sortedWith(
                compareByDescending<AttachmentScriptEntry> { it.memoryBytes }
                    .thenByDescending { it.urls }
                    .thenBy { it.name.lowercase() },
            )

            val parsedSummary = ScriptResourceSummary.parseFromSummaryList(map["summary"].asLlsdList())
            val summary = parsedSummary ?: ScriptResourceSummary(
                usedMemoryBytes = sorted.sumOf { it.memoryBytes },
                availableMemoryBytes = null,
                usedUrls = sorted.sumOf { it.urls },
                availableUrls = null,
            )

            return AttachmentResourcesReport(
                summary = summary,
                attachments = sorted,
            )
        }

        private fun parseAttachmentObject(obj: Map<String, Any?>?, location: String): AttachmentScriptEntry? {
            if (obj == null) return null
            val id = readUuid(obj["id"]) ?: UUID(0L, 0L)
            val name = (obj["name"] as? String)?.trim().orEmpty().ifBlank { "Unnamed Attachment" }
            val resources = obj["resources"].asLlsdMap()
            val memoryBytes = (readLong(resources, "memory") ?: readLong(obj, "memory") ?: 0L).coerceAtLeast(0L)
            val urls = (readLong(resources, "urls") ?: readLong(obj, "urls") ?: 0L).coerceAtLeast(0L).toInt()
            return AttachmentScriptEntry(
                objectId = id,
                name = name,
                attachmentPoint = location,
                memoryBytes = memoryBytes,
                urls = urls,
            )
        }
    }
}

/** Step-1 response from POSTing `parcel_id` to the `LandResources` capability. */
data class LandResourcesEndpoints(
    val summaryUrl: String?,
    val detailsUrl: String?,
) {
    companion object {
        fun parseFromLlsdResponse(root: Any?): LandResourcesEndpoints? {
            val map = root.asLlsdMap() ?: return null
            val summaryUrl = (map["ScriptResourceSummary"] as? String)?.trim()?.takeIf { it.isNotBlank() }
            val detailsUrl = (map["ScriptResourceDetails"] as? String)?.trim()?.takeIf { it.isNotBlank() }
            if (summaryUrl == null && detailsUrl == null) return null
            return LandResourcesEndpoints(
                summaryUrl = summaryUrl,
                detailsUrl = detailsUrl,
            )
        }
    }
}

/** Per-object script memory and URL usage returned by `LandResources` (`ScriptResourceDetails`). */
data class LandScriptObjectEntry(
    val objectId: UUID,
    val name: String,
    val ownerId: UUID? = null,
    val parcelId: UUID? = null,
    val parcelName: String = "",
    val location: Vec3? = null,
    val memoryBytes: Long = 0L,
    val urls: Int = 0,
) {
    val memoryKb: Long get() = ScriptResourceSummary.bytesToKb(memoryBytes)
}

/** Merged result from `ScriptResourceSummary` and `ScriptResourceDetails` in the `LandResources` flow. */
data class LandResourcesReport(
    val summary: ScriptResourceSummary,
    val objects: List<LandScriptObjectEntry>,
) {
    companion object {
        fun parseSummaryAndDetails(
            summaryRoot: Any?,
            detailsRoot: Any?,
        ): LandResourcesReport {
            val summaryMap = summaryRoot.asLlsdMap()
            val detailsMap = detailsRoot.asLlsdMap()

            val parsedObjects = mutableListOf<LandScriptObjectEntry>()
            val parcelsList = detailsMap?.get("parcels").asLlsdList()
            if (parcelsList != null) {
                for (parcelRaw in parcelsList) {
                    val parcelMap = parcelRaw.asLlsdMap() ?: continue
                    val parcelId = readUuid(parcelMap["id"])
                    val parcelName = (parcelMap["name"] as? String)?.trim().orEmpty()
                    val objects = parcelMap["objects"].asLlsdList().orEmpty()
                    for (objRaw in objects) {
                        parseLandObject(objRaw.asLlsdMap(), parcelId, parcelName)?.let(parsedObjects::add)
                    }
                }
            }
            if (parsedObjects.isEmpty()) {
                val flatObjects = detailsMap?.get("objects").asLlsdList().orEmpty()
                for (objRaw in flatObjects) {
                    parseLandObject(objRaw.asLlsdMap(), null, "")?.let(parsedObjects::add)
                }
            }

            val sortedObjects = parsedObjects.sortedWith(
                compareByDescending<LandScriptObjectEntry> { it.memoryBytes }
                    .thenByDescending { it.urls }
                    .thenBy { it.name.lowercase() },
            )

            val parsedSummary = ScriptResourceSummary.parseFromSummaryList(
                summaryMap?.get("summary").asLlsdList() ?: detailsMap?.get("summary").asLlsdList(),
            )
            val summary = parsedSummary ?: ScriptResourceSummary(
                usedMemoryBytes = sortedObjects.sumOf { it.memoryBytes },
                availableMemoryBytes = null,
                usedUrls = sortedObjects.sumOf { it.urls },
                availableUrls = null,
            )

            return LandResourcesReport(
                summary = summary,
                objects = sortedObjects,
            )
        }

        private fun parseLandObject(
            obj: Map<String, Any?>?,
            parcelId: UUID?,
            parcelName: String,
        ): LandScriptObjectEntry? {
            if (obj == null) return null
            val id = readUuid(obj["id"]) ?: UUID(0L, 0L)
            val name = (obj["name"] as? String)?.trim().orEmpty().ifBlank { "Unnamed Object" }
            val ownerId = readUuid(obj["owner"])?.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L }
            val location = parseVec3(obj["location"])
            val resources = obj["resources"].asLlsdMap()
            val memoryBytes = (readLong(resources, "memory") ?: readLong(obj, "memory") ?: 0L).coerceAtLeast(0L)
            val urls = (readLong(resources, "urls") ?: readLong(obj, "urls") ?: 0L).coerceAtLeast(0L).toInt()
            return LandScriptObjectEntry(
                objectId = id,
                name = name,
                ownerId = ownerId,
                parcelId = parcelId,
                parcelName = parcelName,
                location = location,
                memoryBytes = memoryBytes,
                urls = urls,
            )
        }
    }
}

private fun readLong(map: Map<String, Any?>?, vararg keys: String): Long? {
    if (map == null) return null
    for (k in keys) {
        when (val v = map[k]) {
            is Number -> return v.toLong()
            is String -> v.toLongOrNull()?.let { return it }
        }
    }
    return null
}

private fun readUuid(raw: Any?): UUID? = when (raw) {
    is UUID -> raw
    is String -> runCatching { UUID.fromString(raw.trim()) }.getOrNull()
    else -> null
}

private fun parseVec3(raw: Any?): Vec3? {
    val list = raw.asLlsdList() ?: return null
    if (list.size < 3) return null
    val x = (list[0] as? Number)?.toFloat() ?: return null
    val y = (list[1] as? Number)?.toFloat() ?: return null
    val z = (list[2] as? Number)?.toFloat() ?: return null
    if (!x.isFinite() || !y.isFinite() || !z.isFinite()) return null
    return Vec3(x, y, z)
}

/**
 * Pure JVM Second Life object permission constants and mask sanitization rules,
 * matching `llpermissionsflags.h` and `llpanelpermissions.cpp`.
 */
object ObjectPermissionsLogic {
    private val ZERO_UUID = UUID(0L, 0L)

    // Permission bitmasks (U32)
    const val PERM_TRANSFER: Long = 0x00002000L
    const val PERM_MODIFY: Long = 0x00004000L
    const val PERM_COPY: Long = 0x00008000L
    const val PERM_MOVE: Long = 0x00080000L
    const val PERM_ALL: Long = 0x7FFFFFFFL

    // Owner lock bitmask (revoked on lock, restored on unlock subject to baseMask)
    const val LOCK_MASK: Long = PERM_MOVE or PERM_MODIFY

    // ObjectPermissions message Field values (U8)
    const val FIELD_BASE: Int = 0x01
    const val FIELD_OWNER: Int = 0x02
    const val FIELD_GROUP: Int = 0x04
    const val FIELD_EVERYONE: Int = 0x08
    const val FIELD_NEXT_OWNER: Int = 0x10

    // Standard Group Share mask in Second Life (Move + Modify + Copy)
    const val GROUP_SHARE_MASK: Long = PERM_MOVE or PERM_MODIFY or PERM_COPY

    /** Eligibility outcome for deeding an in-world object to its assigned group. */
    enum class DeedEligibility {
        ELIGIBLE,
        NO_GROUP_ASSIGNED,
        ALREADY_GROUP_OWNED,
        MISSING_GROUP_DEED_POWER,
        NOT_SHARED_WITH_GROUP,
        NO_TRANSFER_PERMISSION,
    }

    /**
     * Derive whether an object is locked from its [ownerMask].
     * When [ownerMask] is 0 (properties not yet loaded), returns `false`.
     */
    fun isObjectLocked(ownerMask: Long): Boolean = ownerMask != 0L && (ownerMask and PERM_MOVE) == 0L

    /**
     * Compute the target [FIELD_OWNER] permission mask when locking or unlocking an object.
     * Locking clears [PERM_MOVE] and [PERM_MODIFY]; unlocking restores [PERM_MOVE] and
     * restores [PERM_MODIFY] when permitted by [baseMask] (or when [baseMask] is unknown/0).
     */
    fun computeLockOwnerMask(
        ownerMask: Long,
        baseMask: Long,
        locked: Boolean,
    ): Long {
        val current = if (ownerMask == 0L) PERM_ALL else ownerMask
        if (locked) {
            return current and LOCK_MASK.inv()
        }
        val restoreBits = if (baseMask != 0L) {
            PERM_MOVE or (baseMask and PERM_MODIFY)
        } else {
            LOCK_MASK
        }
        return current or restoreBits
    }

    /** True when the object has any standard group-share bit set in [groupMask]. */
    fun isSharedWithGroup(groupMask: Long): Boolean = (groupMask and GROUP_SHARE_MASK) != 0L

    /** True when [inspectInfo] represents a group-owned object (no individual owner, non-null group). */
    fun isGroupOwned(inspectInfo: ObjectInspectInfo?): Boolean {
        if (inspectInfo == null) return false
        val hasGroup = inspectInfo.groupId != null && inspectInfo.groupId != ZERO_UUID
        val hasOwner = inspectInfo.ownerId != null && inspectInfo.ownerId != ZERO_UUID
        return hasGroup && !hasOwner
    }

    /**
     * Evaluate whether the resident can deed the object described by [inspectInfo] to its assigned
     * group using their active [groups] memberships and powers (`GP_OBJECT_DEED`).
     */
    fun evaluateDeedEligibility(
        inspectInfo: ObjectInspectInfo?,
        groups: List<GroupInfo>,
    ): DeedEligibility {
        val groupId = inspectInfo?.groupId?.takeIf { it != ZERO_UUID }
            ?: return DeedEligibility.NO_GROUP_ASSIGNED
        if (isGroupOwned(inspectInfo)) {
            return DeedEligibility.ALREADY_GROUP_OWNED
        }
        val assignedGroup = groups.firstOrNull { it.id == groupId }
        if (assignedGroup == null || !assignedGroup.canDeedObjectsToGroup) {
            return DeedEligibility.MISSING_GROUP_DEED_POWER
        }
        val effectiveOwner = if (inspectInfo.ownerMask == 0L) PERM_ALL else inspectInfo.ownerMask
        if ((effectiveOwner and PERM_TRANSFER) == 0L) {
            return DeedEligibility.NO_TRANSFER_PERMISSION
        }
        if (!isSharedWithGroup(inspectInfo.groupMask)) {
            return DeedEligibility.NOT_SHARED_WITH_GROUP
        }
        return DeedEligibility.ELIGIBLE
    }

    /** Convenience check returning `true` only when [evaluateDeedEligibility] is [DeedEligibility.ELIGIBLE]. */
    fun canDeedObjectToGroup(
        inspectInfo: ObjectInspectInfo?,
        groups: List<GroupInfo>,
    ): Boolean = evaluateDeedEligibility(inspectInfo, groups) == DeedEligibility.ELIGIBLE

    /**
     * Enforce Second Life Next Owner permission rules:
     * 1. Next Owner cannot grant any permission bit missing from [ownerMask].
     * 2. Next Owner must keep either Copy ([PERM_COPY]) or Transfer ([PERM_TRANSFER]) enabled.
     *    If the resident turns off one while the other is off, the complementary bit is enabled
     *    (when allowed by [ownerMask]), matching `LLPanelPermissions::onCommitPerm`.
     */
    fun sanitizeNextOwnerMask(
        ownerMask: Long,
        desiredNextOwnerMask: Long,
        toggledBit: Long? = null,
    ): Long {
        val allowedOwner = if (ownerMask == 0L) PERM_ALL else ownerMask
        var sanitized = desiredNextOwnerMask and allowedOwner

        val hasCopy = (sanitized and PERM_COPY) != 0L
        val hasTransfer = (sanitized and PERM_TRANSFER) != 0L
        if (!hasCopy && !hasTransfer) {
            val ownerCanCopy = (allowedOwner and PERM_COPY) != 0L
            val ownerCanTransfer = (allowedOwner and PERM_TRANSFER) != 0L
            when (toggledBit) {
                PERM_COPY -> {
                    if (ownerCanTransfer) {
                        sanitized = sanitized or PERM_TRANSFER
                    } else if (ownerCanCopy) {
                        sanitized = sanitized or PERM_COPY
                    }
                }

                PERM_TRANSFER -> {
                    if (ownerCanCopy) {
                        sanitized = sanitized or PERM_COPY
                    } else if (ownerCanTransfer) {
                        sanitized = sanitized or PERM_TRANSFER
                    }
                }

                else -> {
                    if (ownerCanTransfer) {
                        sanitized = sanitized or PERM_TRANSFER
                    } else if (ownerCanCopy) {
                        sanitized = sanitized or PERM_COPY
                    }
                }
            }
        }
        return sanitized
    }

    /**
     * Compute a sanitized Group mask (cannot grant bits missing from [ownerMask] for Modify/Copy).
     */
    fun sanitizeGroupMask(ownerMask: Long, shareWithGroup: Boolean): Long {
        if (!shareWithGroup) return 0L
        val allowedOwner = if (ownerMask == 0L) PERM_ALL else ownerMask
        return GROUP_SHARE_MASK and (allowedOwner or PERM_MOVE)
    }

    /**
     * Compute a sanitized Everyone mask (Everyone Copy requires owner Copy).
     */
    fun sanitizeEveryoneMask(
        ownerMask: Long,
        allowCopy: Boolean,
        allowMove: Boolean,
    ): Long {
        val allowedOwner = if (ownerMask == 0L) PERM_ALL else ownerMask
        var mask = 0L
        if (allowCopy && (allowedOwner and PERM_COPY) != 0L) mask = mask or PERM_COPY
        if (allowMove) mask = mask or PERM_MOVE
        return mask
    }

    /**
     * Determines whether the current resident has modify permission for the selected object.
     * When [inspectInfo] is absent or carries no masks yet (`ObjectPropertiesFamily`), returns
     * `true` so edits remain available while the simulator stays authoritative.
     */
    fun canModifyObject(
        inspectInfo: ObjectPropertiesInfo?,
        agentId: UUID?,
        activeGroupId: UUID?,
    ): Boolean {
        if (inspectInfo == null) return true
        val hasAnyMask =
            inspectInfo.ownerMask != 0L ||
                inspectInfo.baseMask != 0L ||
                inspectInfo.groupMask != 0L ||
                inspectInfo.everyoneMask != 0L
        if (!hasAnyMask) return true
        if (inspectInfo.ownerId == null || agentId == null || inspectInfo.ownerId == agentId) {
            return (inspectInfo.ownerMask and PERM_MODIFY) != 0L
        }
        if ((inspectInfo.everyoneMask and PERM_MODIFY) != 0L) {
            return true
        }
        if (inspectInfo.groupId != null &&
            inspectInfo.groupId == activeGroupId &&
            (inspectInfo.groupMask and PERM_MODIFY) != 0L
        ) {
            return true
        }
        return false
    }

    /**
     * Determines whether the current resident can control (run, stop, reset) scripts inside
     * the selected object. In Second Life, script execution control requires modify permission
     * on the containing prim, even for owned no-modify scripts.
     */
    fun canControlTaskScripts(
        inspectInfo: ObjectPropertiesInfo?,
        agentId: UUID?,
        activeGroupId: UUID?,
    ): Boolean = canModifyObject(inspectInfo, agentId, activeGroupId)

    /**
     * Determines whether the current resident can modify a task inventory item's contents
     * (such as editing and saving an LSL script). Requires both modify permission on the
     * containing prim ([canModifyObject]) and matching resident, active group, or everyone
     * [PERM_MODIFY] bits on [item].
     */
    fun canModifyTaskItem(
        inspectInfo: ObjectPropertiesInfo?,
        item: TaskInventoryItem,
        agentId: UUID?,
        activeGroupId: UUID?,
    ): Boolean {
        if (!canModifyObject(inspectInfo, agentId, activeGroupId)) {
            return false
        }
        val effectiveOwnerId = item.ownerId?.takeIf { it != ZERO_UUID }
            ?: inspectInfo?.ownerId?.takeIf { it != ZERO_UUID }
        val effectiveGroupId = item.groupId?.takeIf { it != ZERO_UUID }
            ?: inspectInfo?.groupId?.takeIf { it != ZERO_UUID }
        if (agentId == null) {
            return (item.ownerMask and PERM_MODIFY) != 0L ||
                (item.everyoneMask and PERM_MODIFY) != 0L
        }
        if (effectiveOwnerId == agentId) {
            return (item.ownerMask and PERM_MODIFY) != 0L
        }
        if (effectiveOwnerId == null && effectiveGroupId == null) {
            return (item.ownerMask and PERM_MODIFY) != 0L
        }
        if ((item.everyoneMask and PERM_MODIFY) != 0L) {
            return true
        }
        if (effectiveGroupId != null &&
            effectiveGroupId == activeGroupId &&
            (item.groupMask and PERM_MODIFY) != 0L
        ) {
            return true
        }
        return false
    }

    /** Eligibility outcome for copying a single item from an in-world object's task inventory. */
    enum class TaskItemCopyEligibility {
        ELIGIBLE,
        NOT_OWNER,
        NO_COPY_PERMISSION,
    }

    /**
     * Evaluates whether the current resident may copy [item] out of an in-world object into their
     * personal inventory via `MoveTaskInventory`.
     *
     * Matches [canModifyObject]'s fallback pattern: when [objectProperties] is absent or carries
     * neither owner nor permission masks yet, object-level checks degrade gracefully and rely on
     * item-level checks plus delivery verification as the final source of truth.
     */
    fun evaluateTaskItemCopyEligibility(
        objectProperties: ObjectPropertiesInfo?,
        objectOwnerId: UUID?,
        item: TaskInventoryItem,
        agentId: UUID?,
        activeGroupId: UUID? = null,
    ): TaskItemCopyEligibility {
        if (agentId != null) {
            if (objectProperties != null && isGroupOwned(objectProperties)) {
                val hasAnyMask =
                    objectProperties.ownerMask != 0L ||
                        objectProperties.baseMask != 0L ||
                        objectProperties.groupMask != 0L ||
                        objectProperties.everyoneMask != 0L
                val sameActiveGroup =
                    objectProperties.groupId != null && objectProperties.groupId == activeGroupId
                val groupCanModify = !hasAnyMask || (objectProperties.groupMask and PERM_MODIFY) != 0L
                if (!sameActiveGroup || !groupCanModify) {
                    return TaskItemCopyEligibility.NOT_OWNER
                }
            } else {
                val resolvedObjectOwner =
                    objectProperties?.ownerId?.takeIf { it != ZERO_UUID }
                        ?: objectOwnerId?.takeIf { it != ZERO_UUID }
                if (resolvedObjectOwner != null && resolvedObjectOwner != agentId) {
                    return TaskItemCopyEligibility.NOT_OWNER
                }
            }

            val resolvedItemOwner = item.ownerId?.takeIf { it != ZERO_UUID }
            if (resolvedItemOwner != null && resolvedItemOwner != agentId) {
                return TaskItemCopyEligibility.NOT_OWNER
            }
        }

        if ((item.ownerMask and PERM_COPY) == 0L) {
            return TaskItemCopyEligibility.NO_COPY_PERMISSION
        }

        return TaskItemCopyEligibility.ELIGIBLE
    }
}

/**
 * Active simulator region restart countdown state maintained by [app.linkpoint.core.ViewerSession].
 *
 * Pure JVM model (no Android imports): [restartAtMs] is computed from `ViewerSession`'s injected
 * clock so countdowns remain deterministic and testable.
 */
data class RegionRestartState(
    val regionName: String,
    val restartAtMs: Long?,
    val rawMessage: String,
    val notificationId: String,
    val updatedAtMs: Long,
) {
    /**
     * Remaining seconds until [restartAtMs] at [nowMs], clamped to `0L` and rounded up to whole
     * seconds so 1-second UI ticks never skip a second due to minor timer jitter. Returns `null`
     * when the simulator did not include a parseable duration.
     */
    fun remainingSeconds(nowMs: Long): Long? {
        val targetMs = restartAtMs ?: return null
        val diffMs = (targetMs - nowMs).coerceAtLeast(0L)
        return if (diffMs == 0L) 0L else (diffMs + 999L) / 1000L
    }
}

/** Classification of a simulator `AlertMessage` with respect to region restarts. */
sealed class RegionRestartAlertResult {
    data object None : RegionRestartAlertResult()

    data class Restarting(
        val regionName: String,
        val remainingSeconds: Long?,
    ) : RegionRestartAlertResult()

    data class Cancelled(
        val regionName: String,
    ) : RegionRestartAlertResult()
}

/**
 * Pure-JVM parser for Second Life / OpenSimulator region restart and restart-cancellation alerts.
 *
 * Prefers structured `AlertInfo` key-value parameters (`extraParams`) from UDP `AlertMessage` or
 * EventQueue `AlertMessage`, and falls back to plain-text duration and region-name extraction when
 * structured parameters are absent.
 */
object RegionRestartAlertParser {
    private val RESTART_PATTERNS = listOf(
        "region restart",
        "region is restarting",
        "region will restart",
        "region restarts in",
        "simulator is restarting",
        "simulator will restart",
        "will restart in",
        "restarting in",
        "restarts in",
        "restart for maintenance",
        "shutting down",
        "shut down in",
        "going down for",
        "rolling restart",
    )

    private val CANCEL_PATTERNS = listOf(
        "restart has been cancel",
        "restart was cancel",
        "restart is cancel",
        "restart cancel",
        "cancelled the restart",
        "canceled the restart",
        "shutdown has been cancel",
        "shutdown was cancel",
        "shutdown cancel",
        "will not restart",
        "restart aborted",
    )

    private val CANCEL_PARAM_TOKENS = setOf(
        "regionrestartcancelled",
        "regionrestartcanceled",
        "restartcancelled",
        "restartcanceled",
        "regionrestartabort",
        "regionrestartaborted",
    )

    private val RESTART_PARAM_TOKENS = setOf(
        "regionrestart",
        "regionrestarting",
        "simulatorrestart",
    )

    private val SECONDS_PARAM_KEYS = setOf(
        "seconds",
        "time",
        "remaining",
        "restart_seconds",
        "countdown",
        "sec",
    )

    private val MINUTES_PARAM_KEYS = setOf(
        "minutes",
        "mins",
        "min",
    )

    private val REGION_NAME_PARAM_KEYS = setOf(
        "name",
        "region",
        "region_name",
        "regionname",
        "sim",
        "sim_name",
        "simname",
    )

    private val GENERIC_PREFIXES = setOf(
        "this region",
        "the region",
        "region",
        "this simulator",
        "the simulator",
        "simulator",
        "this sim",
        "the sim",
        "sim",
        "alert",
        "notice",
        "warning",
    )

    private val HMS_REGEX = Regex("""\b(\d{1,2}):([0-5]\d):([0-5]\d)\b""")
    private val MS_REGEX = Regex("""\b(\d{1,3}):([0-5]\d)\b""")
    private val HOURS_REGEX = Regex("""\b(\d+)\s*(?:hours?|hrs?|h)\b""", RegexOption.IGNORE_CASE)
    private val MINUTES_REGEX = Regex("""\b(\d+)\s*(?:minutes?|mins?|m)\b""", RegexOption.IGNORE_CASE)
    private val SECONDS_REGEX = Regex("""\b(\d+)\s*(?:seconds?|secs?|s)\b""", RegexOption.IGNORE_CASE)
    private val REGION_PREFIX_REGEX = Regex(
        """^\s*([A-Za-z0-9][A-Za-z0-9 .,'_-]{1,48}?)\s+(?:will restart|is restarting|restarts in|is shutting down)\b""",
        RegexOption.IGNORE_CASE,
    )

    /** Returns true if [title] + [body] represents a restart cancellation alert. */
    fun isCancellationMessage(title: String = "", body: String): Boolean {
        val combined = "${title.lowercase(Locale.ROOT)} ${body.lowercase(Locale.ROOT)}".trim()
        return CANCEL_PATTERNS.any { combined.contains(it) }
    }

    /** Returns true if [title] + [body] represents an active region restart alert (excluding cancellations). */
    fun isRestartMessage(title: String = "", body: String): Boolean {
        if (isCancellationMessage(title, body)) return false
        val combined = "${title.lowercase(Locale.ROOT)} ${body.lowercase(Locale.ROOT)}".trim()
        if (combined == "regionrestart") return true
        return RESTART_PATTERNS.any { combined.contains(it) }
    }

    /**
     * Parses a simulator `AlertMessage` (with optional `AlertInfo` [extraParams]) into a
     * [RegionRestartAlertResult].
     */
    fun parse(
        message: String,
        extraParams: List<Pair<String, String>> = emptyList(),
        currentRegionName: String? = null,
    ): RegionRestartAlertResult {
        val cleanMessage = message.trim()
        val normalizedParams = extraParams
            .map { (k, v) -> k.trim().trimEnd('\u0000') to v.trim().trimEnd('\u0000') }
            .filter { (k, v) -> k.isNotEmpty() || v.isNotEmpty() }

        val regionName = extractRegionName(cleanMessage, normalizedParams, currentRegionName)

        if (isCancellationParams(normalizedParams) || isCancellationMessage(body = cleanMessage)) {
            return RegionRestartAlertResult.Cancelled(regionName = regionName)
        }

        val structuredSeconds = extractStructuredSeconds(normalizedParams)
        val hasRestartParam = isRestartParams(normalizedParams)
        val isRestartText = isRestartMessage(body = cleanMessage)

        if (!hasRestartParam && !isRestartText) {
            return RegionRestartAlertResult.None
        }

        val remainingSeconds = structuredSeconds ?: extractTextSeconds(cleanMessage)
        return RegionRestartAlertResult.Restarting(
            regionName = regionName,
            remainingSeconds = remainingSeconds,
        )
    }

    /**
     * Extracts `AlertInfo` key-value pairs from an EventQueue `AlertMessage` LLSD body.
     * Supports standard SL LLSD `AlertInfo` lists of `{Message, ExtraParams}` maps as well as
     * flat key-value maps.
     */
    fun extractAlertExtraParams(body: Map<String, Any?>): List<Pair<String, String>> {
        val result = ArrayList<Pair<String, String>>()

        fun valueToString(raw: Any?): String = when (raw) {
            null -> ""
            is ByteArray -> raw.toString(Charsets.UTF_8).trimEnd('\u0000').trim()
            else -> raw.toString().trimEnd('\u0000').trim()
        }

        fun ingestMap(map: Map<*, *>) {
            val msgKey = map["Message"] ?: map["Key"]
            val hasExtra = map.containsKey("ExtraParams") || map.containsKey("Value")
            if (msgKey != null && hasExtra) {
                val k = valueToString(msgKey)
                val v = valueToString(map["ExtraParams"] ?: map["Value"])
                if (k.isNotEmpty() || v.isNotEmpty()) {
                    result += k to v
                }
                return
            }
            for ((rawK, rawV) in map) {
                val k = valueToString(rawK)
                val v = valueToString(rawV)
                if (k.isNotEmpty()) {
                    result += k to v
                }
            }
        }

        when (val alertInfo = body["AlertInfo"]) {
            is List<*> -> {
                for (entry in alertInfo) {
                    if (entry is Map<*, *>) {
                        ingestMap(entry)
                    }
                }
            }

            is Map<*, *> -> ingestMap(alertInfo)
        }

        val topExtra = body["ExtraParams"]
        if (topExtra is Map<*, *>) {
            ingestMap(topExtra)
        }

        return result
    }

    /** Formats [remainingSeconds] as `MM:SS` (or `H:MM:SS` when >= 1 hour). */
    fun formatCountdown(remainingSeconds: Long): String {
        val clamped = remainingSeconds.coerceAtLeast(0L)
        val hours = clamped / 3600L
        val minutes = (clamped % 3600L) / 60L
        val seconds = clamped % 60L
        return if (hours > 0L) {
            String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.ROOT, "%02d:%02d", minutes, seconds)
        }
    }

    private fun isCancellationParams(params: List<Pair<String, String>>): Boolean = params.any { (k, v) ->
        val lk = k.lowercase(Locale.ROOT)
        val lv = v.lowercase(Locale.ROOT)
        lk in CANCEL_PARAM_TOKENS ||
            lv in CANCEL_PARAM_TOKENS ||
            (lk == "message" && CANCEL_PATTERNS.any { lv.contains(it) })
    }

    private fun isRestartParams(params: List<Pair<String, String>>): Boolean = params.any { (k, v) ->
        val lk = k.lowercase(Locale.ROOT)
        val lv = v.lowercase(Locale.ROOT)
        lk in RESTART_PARAM_TOKENS || lv in RESTART_PARAM_TOKENS
    }

    private fun extractStructuredSeconds(params: List<Pair<String, String>>): Long? {
        for ((k, v) in params) {
            val lk = k.lowercase(Locale.ROOT)
            if (lk in SECONDS_PARAM_KEYS) {
                parseNonNegativeLong(v)?.let { return it }
            }
            if (lk in MINUTES_PARAM_KEYS) {
                parseNonNegativeLong(v)?.let { return it * 60L }
            }
            if (lk in RESTART_PARAM_TOKENS) {
                parseNonNegativeLong(v)?.let { return it }
            }
        }
        return null
    }

    private fun parseNonNegativeLong(raw: String): Long? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        trimmed.toLongOrNull()?.let { return it.coerceAtLeast(0L) }
        trimmed.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 }?.let { return it.toLong() }
        return null
    }

    internal fun extractTextSeconds(message: String): Long? {
        if (message.isBlank()) return null

        HMS_REGEX.find(message)?.let { match ->
            val h = match.groupValues[1].toLongOrNull() ?: return@let
            val m = match.groupValues[2].toLongOrNull() ?: return@let
            val s = match.groupValues[3].toLongOrNull() ?: return@let
            return h * 3600L + m * 60L + s
        }

        MS_REGEX.find(message)?.let { match ->
            val m = match.groupValues[1].toLongOrNull() ?: return@let
            val s = match.groupValues[2].toLongOrNull() ?: return@let
            return m * 60L + s
        }

        val hours = HOURS_REGEX.find(message)?.groupValues?.get(1)?.toLongOrNull()
        val minutes = MINUTES_REGEX.find(message)?.groupValues?.get(1)?.toLongOrNull()
        val seconds = SECONDS_REGEX.find(message)?.groupValues?.get(1)?.toLongOrNull()

        if (hours == null && minutes == null && seconds == null) return null
        return (hours ?: 0L) * 3600L + (minutes ?: 0L) * 60L + (seconds ?: 0L)
    }

    private fun extractRegionName(
        message: String,
        params: List<Pair<String, String>>,
        currentRegionName: String?,
    ): String {
        for ((k, v) in params) {
            if (k.lowercase(Locale.ROOT) in REGION_NAME_PARAM_KEYS && v.isNotBlank()) {
                return v
            }
        }
        val fromSession = currentRegionName?.trim().orEmpty()
        if (fromSession.isNotEmpty()) return fromSession

        REGION_PREFIX_REGEX.find(message)?.groupValues?.get(1)?.trim()?.let { candidate ->
            if (candidate.isNotEmpty() && candidate.lowercase(Locale.ROOT) !in GENERIC_PREFIXES) {
                return candidate
            }
        }
        return ""
    }
}
