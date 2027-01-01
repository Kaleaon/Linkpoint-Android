package app.linkpoint.core.scene

import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.LandScriptObjectEntry
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.util.LocaleCollation
import java.util.UUID
import kotlin.math.atan2
import kotlin.math.sqrt

/** Sort ordering for Firestorm-style Area Search results including cached parcel budget metrics. */
enum class AreaSearchSortMode {
    DISTANCE,
    NAME,
    LAND_IMPACT,
    SCRIPT_KB,
    TEXTURE_VRAM,
    COMBINED,
}

/** Filter criteria for Firestorm-style in-region **Area Search**. */
data class AreaSearchQuery(
    val text: String = "",
    val includeObjects: Boolean = true,
    val includeAvatars: Boolean = true,
    val onlyScripted: Boolean = false,
    val onlyWithHoverText: Boolean = false,
    val onlyLights: Boolean = false,
    val onlyAttachments: Boolean = false,
    val onlyPhysical: Boolean = false,
    val onlyTemporary: Boolean = false,
    val onlyPhantom: Boolean = false,
    val onlyLocked: Boolean = false,
    val clickActionFilter: Int? = null,
    val minDistanceMeters: Float = 0f,
    val maxDistanceMeters: Float = Float.POSITIVE_INFINITY,
    val excludePhysical: Boolean = false,
    val excludeTemporary: Boolean = false,
    val excludeAttachments: Boolean = false,
    val sortByDistance: Boolean = true,
    val descriptionQuery: String = "",
    val ownerQuery: String = "",
    val creatorQuery: String = "",
    val groupQuery: String = "",
    val onlyMine: Boolean = false,
    val requireCopy: Boolean = false,
    val requireModify: Boolean = false,
    val requireTransfer: Boolean = false,
    val onlyForSale: Boolean = false,
    val minSalePrice: Int? = null,
    val maxSalePrice: Int? = null,
    val sortMode: AreaSearchSortMode? = null,
    val minLandImpact: Int? = null,
    val minScriptMemoryKb: Long? = null,
    val minTextureVramKb: Long? = null,
) {
    /** Effective sort mode, falling back to [sortByDistance] when [sortMode] is unset. */
    val effectiveSortMode: AreaSearchSortMode
        get() = sortMode ?: if (sortByDistance) AreaSearchSortMode.DISTANCE else AreaSearchSortMode.NAME

    /** Number of active structured filter-sheet criteria (used for the Filter button badge). */
    fun activeStructuredFilterCount(): Int {
        var count = 0
        if (descriptionQuery.isNotBlank()) count++
        if (ownerQuery.isNotBlank()) count++
        if (creatorQuery.isNotBlank()) count++
        if (groupQuery.isNotBlank()) count++
        if (onlyMine) count++
        if (onlyAttachments) count++
        if (onlyPhysical) count++
        if (onlyTemporary) count++
        if (onlyPhantom) count++
        if (onlyLocked) count++
        if (clickActionFilter != null) count++
        if (minDistanceMeters > 0f) count++
        if (maxDistanceMeters.isFinite()) count++
        if (excludePhysical) count++
        if (excludeTemporary) count++
        if (excludeAttachments) count++
        if (requireCopy) count++
        if (requireModify) count++
        if (requireTransfer) count++
        if (onlyForSale) count++
        if (minSalePrice != null) count++
        if (maxSalePrice != null) count++
        if (minLandImpact != null) count++
        if (minScriptMemoryKb != null) count++
        if (minTextureVramKb != null) count++
        if (effectiveSortMode != AreaSearchSortMode.DISTANCE) count++
        return count
    }
}

/** One matched object or avatar in Area Search results. */
data class AreaSearchItem(
    val localId: Long,
    val fullId: UUID?,
    val name: String,
    val hoverText: String?,
    val ownerName: String?,
    val isAvatar: Boolean,
    val isAttachment: Boolean,
    val isScripted: Boolean,
    val isLight: Boolean,
    val worldPos: Vec3,
    val distanceMeters: Float,
    val description: String? = null,
    val creatorName: String? = null,
    val groupName: String? = null,
    val saleType: Int = 0,
    val salePrice: Int = 0,
    val isForSale: Boolean = false,
    val isPhysical: Boolean = false,
    val isTemporary: Boolean = false,
    val isPhantom: Boolean = false,
    val primCount: Int = 1,
    val landImpact: Int? = null,
    val ownerId: UUID? = null,
    val bearingDegrees: Float = 0f,
    val altitudeDeltaMeters: Float = 0f,
    val scriptMemoryKb: Long? = null,
    val scriptUrls: Int? = null,
    val estimatedTextureVramBytes: Long? = null,
)

/** Active 3D in-world beacon target (rendered as a translucent vertical beam in `WorldRenderer`). */
data class WorldBeacon(
    val label: String,
    val position: Vec3,
    val localId: Long? = null,
)

/**
 * Pure-Kotlin Area Search indexer & filter over [SceneStore].
 */
object AreaSearchEngine {
    /** Bit 0x00000001 in ObjectUpdate `UpdateFlags` (`FLAGS_USE_PHYSICS`). */
    private const val FLAG_PHYSICAL = 0x00000001L

    /** Bit 0x00000004 in ObjectUpdate `UpdateFlags` (`FLAGS_SCRIPTED`). */
    private const val FLAG_SCRIPTED = 0x00000004L

    /** Bit 0x00000010 in ObjectUpdate `UpdateFlags` (`FLAGS_TEMPORARY`). */
    private const val FLAG_TEMPORARY = 0x00000010L

    /** Bit 0x00000400 in ObjectUpdate `UpdateFlags` (`FLAGS_PHANTOM`). */
    private const val FLAG_PHANTOM = 0x00000400L

    private val NULL_UUID = UUID(0L, 0L)

    fun search(
        scene: SceneStore,
        referencePos: Vec3,
        query: AreaSearchQuery,
        nameLookup: (UUID) -> String? = { null },
        inspectLookup: (Long, UUID?) -> ObjectInspectInfo? = { _, _ -> null },
        groupNameLookup: (UUID) -> String? = { null },
        selfId: UUID? = null,
        landResourcesLookup: (UUID) -> LandScriptObjectEntry? = { null },
        residentTextureBytesLookup: ((UUID) -> Long?)? = null,
        canShowHoverText: (UUID?) -> Boolean = { true },
    ): List<AreaSearchItem> {
        if (query.minDistanceMeters.isNaN() ||
            query.maxDistanceMeters.isNaN() ||
            query.minDistanceMeters > query.maxDistanceMeters
        ) {
            return emptyList()
        }
        val needle = query.text.trim().lowercase()
        val descNeedle = query.descriptionQuery.trim().lowercase()
        val ownerNeedle = query.ownerQuery.trim().lowercase()
        val creatorNeedle = query.creatorQuery.trim().lowercase()
        val groupNeedle = query.groupQuery.trim().lowercase()
        val requiresObjectOnlyFilter = query.onlyPhysical ||
            query.onlyTemporary ||
            query.onlyPhantom ||
            query.onlyLocked ||
            query.clickActionFilter != null
        val requiresPermissions = query.requireCopy || query.requireModify || query.requireTransfer
        val requiresSaleFilter = query.onlyForSale || query.minSalePrice != null || query.maxSalePrice != null
        val out = ArrayList<AreaSearchItem>()

        scene.forEachObject { obj ->
            val isAv = obj.isAvatar
            if (isAv && (!query.includeAvatars || requiresObjectOnlyFilter)) return@forEachObject
            if (!isAv && !query.includeObjects) return@forEachObject

            val attachRoot = scene.attachmentRoot(obj)
            val isAttachment = attachRoot != null
            if (isAttachment && AttachmentPoint.isHud(attachRoot.attachmentPoint)) return@forEachObject
            if (query.excludeAttachments && isAttachment) return@forEachObject
            if (query.onlyAttachments && !isAttachment) return@forEachObject
            if (!query.onlyAttachments && isAttachment && !isAv) return@forEachObject // Keep top-level world objects clean unless requested
            if (!isAv && obj.parentId != 0L && !isAttachment) return@forEachObject // Group linksets under their root prim

            val wt = scene.worldTransform(obj) ?: return@forEachObject
            val wp = wt.first
            val dx = wp.x - referencePos.x
            val dy = wp.y - referencePos.y
            val dz = wp.z - referencePos.z
            val dist = sqrt(dx * dx + dy * dy + dz * dz)
            if (dist < query.minDistanceMeters || dist > query.maxDistanceMeters) return@forEachObject

            val scripted = (obj.updateFlags and FLAG_SCRIPTED) != 0L
            val visibleHoverText = obj.text?.takeIf { canShowHoverText(obj.fullId) }
            if (query.onlyScripted && !scripted) return@forEachObject
            if (query.onlyWithHoverText && visibleHoverText.isNullOrBlank()) return@forEachObject
            if (query.onlyLights && !obj.isLight) return@forEachObject

            val physical = !isAv && (obj.updateFlags and FLAG_PHYSICAL) != 0L
            val temporary = !isAv && ((obj.updateFlags and FLAG_TEMPORARY) != 0L || obj.isTemporaryOnRez)
            val phantom = !isAv && (obj.updateFlags and FLAG_PHANTOM) != 0L
            if (query.onlyPhysical && !physical) return@forEachObject
            if (query.onlyTemporary && !temporary) return@forEachObject
            if (query.onlyPhantom && !phantom) return@forEachObject
            if (query.excludePhysical && physical) return@forEachObject
            if (query.excludeTemporary && temporary) return@forEachObject
            if (query.clickActionFilter != null && (isAv || obj.clickAction != query.clickActionFilter)) {
                return@forEachObject
            }

            val inspectInfo = if (!isAv) inspectLookup(obj.localId, obj.fullId) else null
            if (query.onlyLocked) {
                val locked = !isAv && inspectInfo != null && ObjectPermissionsLogic.isObjectLocked(inspectInfo.ownerMask)
                if (!locked) return@forEachObject
            }
            val ownerId = (inspectInfo?.ownerId ?: obj.ownerId)?.takeUnless { it == NULL_UUID }
            val creatorId = inspectInfo?.creatorId?.takeUnless { it == NULL_UUID }
            val groupId = inspectInfo?.groupId?.takeUnless { it == NULL_UUID }
            val description = inspectInfo?.description?.takeIf { it.isNotBlank() }

            if (query.onlyMine) {
                if (isAv || selfId == null || ownerId != selfId) return@forEachObject
            }

            val resolvedName = obj.fullId?.let(nameLookup)?.takeIf { it.isNotBlank() }
                ?: inspectInfo?.name?.takeIf { it.isNotBlank() }
                ?: visibleHoverText?.lineSequence()?.firstOrNull()?.take(48)?.takeIf { it.isNotBlank() }
                ?: if (isAv) "Resident #${obj.localId}" else "Object #${obj.localId}"
            val ownerName = ownerId?.let(nameLookup)?.takeIf { it.isNotBlank() }
            val creatorName = creatorId?.let(nameLookup)?.takeIf { it.isNotBlank() }
            val groupName = groupId?.let(groupNameLookup)?.takeIf { it.isNotBlank() }

            if (descNeedle.isNotEmpty()) {
                if (isAv || description == null || descNeedle !in description.lowercase()) return@forEachObject
            }
            if (ownerNeedle.isNotEmpty()) {
                val matchesOwnerName = ownerName?.lowercase()?.contains(ownerNeedle) == true
                val matchesOwnerId = ownerId?.toString()?.lowercase()?.contains(ownerNeedle) == true
                if (!matchesOwnerName && !matchesOwnerId) return@forEachObject
            }
            if (creatorNeedle.isNotEmpty()) {
                if (isAv) return@forEachObject
                val matchesCreatorName = creatorName?.lowercase()?.contains(creatorNeedle) == true
                val matchesCreatorId = creatorId?.toString()?.lowercase()?.contains(creatorNeedle) == true
                if (!matchesCreatorName && !matchesCreatorId) return@forEachObject
            }
            if (groupNeedle.isNotEmpty()) {
                if (isAv) return@forEachObject
                val matchesGroupName = groupName?.lowercase()?.contains(groupNeedle) == true
                val matchesGroupId = groupId?.toString()?.lowercase()?.contains(groupNeedle) == true
                if (!matchesGroupName && !matchesGroupId) return@forEachObject
            }

            if (requiresPermissions) {
                if (isAv || inspectInfo == null) return@forEachObject
                val effectiveMask = effectivePermissionMask(inspectInfo, ownerId, selfId)
                if (query.requireCopy && (effectiveMask and InventoryPermissions.PERM_COPY) == 0L) return@forEachObject
                if (query.requireModify && (effectiveMask and InventoryPermissions.PERM_MODIFY) == 0L) return@forEachObject
                if (query.requireTransfer && (effectiveMask and InventoryPermissions.PERM_TRANSFER) == 0L) return@forEachObject
            }

            val isForSale = !isAv && inspectInfo?.isForSale == true
            val saleType = if (isForSale) inspectInfo.saleType else 0
            val salePrice = if (isForSale) inspectInfo.salePrice else 0

            if (requiresSaleFilter) {
                if (!isForSale) return@forEachObject
                if (query.minSalePrice != null && salePrice < query.minSalePrice) return@forEachObject
                if (query.maxSalePrice != null && salePrice > query.maxSalePrice) return@forEachObject
            }

            if (needle.isNotEmpty()) {
                val hay = buildString {
                    append(resolvedName.lowercase())
                    if (!visibleHoverText.isNullOrBlank()) {
                        append(' ')
                        append(visibleHoverText.lowercase())
                    }
                    if (!description.isNullOrBlank()) {
                        append(' ')
                        append(description.lowercase())
                    }
                    if (!ownerName.isNullOrBlank()) {
                        append(' ')
                        append(ownerName.lowercase())
                    }
                    if (!creatorName.isNullOrBlank()) {
                        append(' ')
                        append(creatorName.lowercase())
                    }
                    if (!groupName.isNullOrBlank()) {
                        append(' ')
                        append(groupName.lowercase())
                    }
                    obj.fullId?.let {
                        append(' ')
                        append(it.toString().lowercase())
                    }
                }
                if (needle !in hay) return@forEachObject
            }

            val primCount = if (isAv) 0 else scene.linksetMembers(obj).size.coerceAtLeast(1)
            val landImpact = if (!isAv) obj.costData?.landImpact else null
            val scriptEntry = if (!isAv) obj.fullId?.let(landResourcesLookup) else null
            val scriptMemoryKb = scriptEntry?.memoryKb
            val scriptUrls = scriptEntry?.urls
            val estimatedTextureVramBytes = if (!isAv && residentTextureBytesLookup != null) {
                ParcelBudgetAggregator.estimateLinksetTextureVram(scene, obj, residentTextureBytesLookup).residentBytes
            } else {
                null
            }
            if (query.minLandImpact != null && (landImpact == null || landImpact < query.minLandImpact)) {
                return@forEachObject
            }
            if (query.minScriptMemoryKb != null && (scriptMemoryKb == null || scriptMemoryKb < query.minScriptMemoryKb)) {
                return@forEachObject
            }
            if (query.minTextureVramKb != null) {
                val vramKb = estimatedTextureVramBytes?.let { app.linkpoint.core.model.ScriptResourceSummary.bytesToKb(it) }
                if (vramKb == null || vramKb < query.minTextureVramKb) return@forEachObject
            }
            val bearingDegrees = if (dx == 0f && dy == 0f) {
                0f
            } else {
                val rawDeg = Math.toDegrees(atan2(dx.toDouble(), dy.toDouble())).toFloat()
                ((rawDeg % 360f) + 360f) % 360f
            }

            out += AreaSearchItem(
                localId = obj.localId,
                fullId = obj.fullId,
                name = resolvedName,
                hoverText = visibleHoverText,
                ownerName = ownerName,
                isAvatar = isAv,
                isAttachment = isAttachment,
                isScripted = scripted,
                isLight = obj.isLight,
                worldPos = wp,
                distanceMeters = dist,
                description = description,
                creatorName = creatorName,
                groupName = groupName,
                saleType = saleType,
                salePrice = salePrice,
                isForSale = isForSale,
                isPhysical = physical,
                isTemporary = temporary,
                isPhantom = phantom,
                primCount = primCount,
                landImpact = landImpact,
                ownerId = ownerId,
                bearingDegrees = bearingDegrees,
                altitudeDeltaMeters = dz,
                scriptMemoryKb = scriptMemoryKb,
                scriptUrls = scriptUrls,
                estimatedTextureVramBytes = estimatedTextureVramBytes,
            )
        }

        when (query.effectiveSortMode) {
            AreaSearchSortMode.DISTANCE -> out.sortBy { it.distanceMeters }

            AreaSearchSortMode.NAME -> out.sortWith(compareBy(LocaleCollation.stringComparator()) { it.name })

            AreaSearchSortMode.LAND_IMPACT -> out.sortWith(
                compareByDescending<AreaSearchItem> { it.landImpact != null }
                    .thenByDescending { it.landImpact ?: it.primCount }
                    .thenBy { it.distanceMeters },
            )

            AreaSearchSortMode.SCRIPT_KB -> out.sortWith(
                compareByDescending<AreaSearchItem> { it.scriptMemoryKb != null }
                    .thenByDescending { it.scriptMemoryKb ?: -1L }
                    .thenBy { it.distanceMeters },
            )

            AreaSearchSortMode.TEXTURE_VRAM -> out.sortWith(
                compareByDescending<AreaSearchItem> { it.estimatedTextureVramBytes != null }
                    .thenByDescending { it.estimatedTextureVramBytes ?: -1L }
                    .thenBy { it.distanceMeters },
            )

            AreaSearchSortMode.COMBINED -> out.sortWith(
                compareByDescending<AreaSearchItem> {
                    ParcelBudgetAggregator.computeCombinedScore(
                        landImpact = it.landImpact,
                        primCount = it.primCount,
                        scriptMemoryKb = it.scriptMemoryKb,
                        textureVramBytes = it.estimatedTextureVramBytes ?: 0L,
                    )
                }.thenBy { it.distanceMeters },
            )
        }
        return out
    }

    /**
     * Evaluates effective permission bits for [inspectInfo]:
     * - Self-owned objects use [ObjectInspectInfo.ownerMask].
     * - Objects owned by another resident use [ObjectInspectInfo.nextOwnerMask] (what a buyer/recipient receives).
     * - When [selfId] or [ownerId] is unknown, prefers [ObjectInspectInfo.nextOwnerMask] when non-zero, otherwise [ObjectInspectInfo.ownerMask].
     */
    private fun effectivePermissionMask(
        inspectInfo: ObjectInspectInfo,
        ownerId: UUID?,
        selfId: UUID?,
    ): Long = when {
        selfId != null && ownerId == selfId -> inspectInfo.ownerMask
        selfId != null && ownerId != null -> inspectInfo.nextOwnerMask
        inspectInfo.nextOwnerMask != 0L -> inspectInfo.nextOwnerMask
        else -> inspectInfo.ownerMask
    }
}
