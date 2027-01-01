package app.linkpoint.core.scene

import app.linkpoint.core.model.LandResourcesReport
import app.linkpoint.core.model.LandScriptObjectEntry
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ScriptResourceSummary
import app.linkpoint.core.util.LocaleCollation
import java.util.Locale
import java.util.UUID
import kotlin.math.sqrt

/** Active ranking and 3D heatmap metric for the Parcel Budget Inspector. */
enum class ParcelBudgetMetric {
    LAND_IMPACT,
    SCRIPT_KB,
    TEXTURE_VRAM,
    COMBINED,
}

/**
 * Resource consumption severity tier paired with numeric text and short labels so colorblind
 * users can distinguish every hotspot without relying on color alone.
 *
 * [badgeArgb] is retained only as a pure-JVM fallback metadata hint for non-UI projection structs;
 * Compose UI surfaces must map [ParcelBudgetSeverity] to theme-aware semantic tokens and enforce
 * WCAG contrast floors rather than rendering raw [badgeArgb].
 */
enum class ParcelBudgetSeverity(
    val shortLabel: String,
    val badgeArgb: Int,
) {
    LOW("Low", 0xFF2E7D32.toInt()),
    MEDIUM("Med", 0xFFEF6C00.toInt()),
    HIGH("High", 0xFFD84315.toInt()),
    CRITICAL("Crit", 0xFFC62828.toInt()),
}

/** Progress snapshot emitted while running a chunked batch `GetObjectCost` scan. */
data class BatchObjectCostProgress(
    val completedCount: Int,
    val totalCount: Int,
    val cachedCount: Int,
    val fetchedCount: Int,
) {
    val fraction: Float
        get() = if (totalCount <= 0) 1f else (completedCount.toFloat() / totalCount.toFloat()).coerceIn(0f, 1f)
}

/** Deduplicated resident GPU texture VRAM estimate for one linkset. */
data class LinksetTextureVramEstimate(
    val residentBytes: Long,
    val uniqueTextureCount: Int,
    val residentTextureCount: Int,
) {
    val residentKb: Long
        get() = ScriptResourceSummary.bytesToKb(residentBytes)
}

/**
 * Unified resource budget row for one root linkset (or unmatched scripted parcel entry)
 * combining `GetObjectCost`, `LandResourcesReport`, and resident `GpuTextures` VRAM estimates.
 */
data class ParcelBudgetObjectRow(
    val localId: Long,
    val fullId: UUID?,
    val name: String,
    val ownerId: UUID?,
    val ownerName: String?,
    val worldPos: Vec3?,
    val distanceMeters: Float?,
    val primCount: Int,
    val landImpact: Int?,
    val costData: ObjectCostData?,
    val scriptMemoryBytes: Long?,
    val scriptMemoryKb: Long?,
    val scriptUrls: Int?,
    val estimatedTextureVramBytes: Long,
    val uniqueTextureCount: Int,
    val residentTextureCount: Int,
    val combinedScore: Double,
) {
    val estimatedTextureVramKb: Long
        get() = ScriptResourceSummary.bytesToKb(estimatedTextureVramBytes)

    fun severityFor(metric: ParcelBudgetMetric): ParcelBudgetSeverity = ParcelBudgetAggregator.classifySeverity(
        metric = metric,
        landImpact = landImpact,
        scriptMemoryKb = scriptMemoryKb,
        textureVramBytes = estimatedTextureVramBytes,
        combinedScore = combinedScore,
    )

    fun formatMetricValue(
        metric: ParcelBudgetMetric,
        locale: Locale = Locale.getDefault(),
    ): String = ParcelBudgetAggregator.formatMetricValue(
        metric = metric,
        landImpact = landImpact,
        primCount = primCount,
        scriptMemoryKb = scriptMemoryKb,
        textureVramBytes = estimatedTextureVramBytes,
        combinedScore = combinedScore,
        locale = locale,
    )
}

/** Aggregated parcel budget snapshot produced by [ParcelBudgetAggregator.buildSnapshot]. */
data class ParcelBudgetSnapshot(
    val rows: List<ParcelBudgetObjectRow>,
    val totalLinksetCount: Int,
    val costScannedCount: Int,
    val totalPrimCount: Int,
    val totalLandImpact: Int,
    val totalScriptMemoryBytes: Long?,
    val totalScriptMemoryKb: Long?,
    val totalScriptUrls: Int?,
    val totalEstimatedTextureVramBytes: Long,
    val uniqueParcelTextureCount: Int,
    val residentParcelTextureCount: Int,
) {
    fun sortedBy(metric: ParcelBudgetMetric): List<ParcelBudgetObjectRow> = ParcelBudgetAggregator.sortRows(rows, metric)

    companion object {
        val EMPTY = ParcelBudgetSnapshot(
            rows = emptyList(),
            totalLinksetCount = 0,
            costScannedCount = 0,
            totalPrimCount = 0,
            totalLandImpact = 0,
            totalScriptMemoryBytes = null,
            totalScriptMemoryKb = null,
            totalScriptUrls = null,
            totalEstimatedTextureVramBytes = 0L,
            uniqueParcelTextureCount = 0,
            residentParcelTextureCount = 0,
        )
    }
}

/**
 * Pure-Kotlin aggregator that joins `SceneStore` linksets, cached `ObjectCostData`,
 * `LandResourcesReport` (`LandScriptObjectEntry`) by `objectId`, and lock-free resident
 * GPU texture byte lookups into ranked [ParcelBudgetSnapshot] rows.
 */
object ParcelBudgetAggregator {
    private val NULL_UUID = UUID(0L, 0L)

    // Reference normalization scales for the combined score (1.0 == notable hotspot threshold).
    private const val COMBINED_LI_SCALE = 50.0
    private const val COMBINED_SCRIPT_KB_SCALE = 256.0
    private const val COMBINED_VRAM_MB_SCALE = 8.0
    private const val BYTES_PER_MB = 1024.0 * 1024.0

    /**
     * Collects all unique fetchable texture UUIDs referenced across every prim in [root]'s
     * linkset, counting shared textures once per linkset and excluding null, blank-white,
     * and Bakes-on-Mesh sentinel UUIDs.
     */
    fun collectUniqueTextureIds(
        scene: SceneStore,
        root: SimObject,
    ): Set<UUID> {
        val members = scene.linksetMembers(root)
        val unique = LinkedHashSet<UUID>()
        for (member in members) {
            collectObjectTextureIds(member, unique)
        }
        return unique
    }

    private fun collectObjectTextureIds(
        obj: SimObject,
        out: MutableSet<UUID>,
    ) {
        obj.textures?.let { te ->
            addTextureIdIfTrackable(te.default.textureId, out)
            for (faceIdx in te.explicitFaces) {
                addTextureIdIfTrackable(te.face(faceIdx).textureId, out)
            }
        }
        for (mediaTexId in obj.mediaTextureIds) {
            addTextureIdIfTrackable(mediaTexId, out)
        }
        obj.sculpt?.takeIf { it.kind == SculptKind.SCULPT }?.assetId?.let { addTextureIdIfTrackable(it, out) }
        obj.lightImage?.texture?.let { addTextureIdIfTrackable(it, out) }
        obj.particles?.textureId?.let { addTextureIdIfTrackable(it, out) }
    }

    private fun addTextureIdIfTrackable(
        id: UUID,
        out: MutableSet<UUID>,
    ) {
        if (id == FaceAppearance.NULL_ID || id == FaceAppearance.BLANK_ID || AvatarTextureSlots.isBomSentinel(id)) {
            return
        }
        val _ = out.add(id)
    }

    /**
     * Estimates resident GPU texture VRAM for [root]'s linkset by summing [residentBytesLookup]
     * once per unique texture UUID across all faces of all linkset members.
     */
    fun estimateLinksetTextureVram(
        scene: SceneStore,
        root: SimObject,
        residentBytesLookup: (UUID) -> Long?,
    ): LinksetTextureVramEstimate {
        val uniqueIds = collectUniqueTextureIds(scene, root)
        if (uniqueIds.isEmpty()) {
            return LinksetTextureVramEstimate(
                residentBytes = 0L,
                uniqueTextureCount = 0,
                residentTextureCount = 0,
            )
        }
        var residentBytes = 0L
        var residentCount = 0
        for (texId in uniqueIds) {
            val bytes = residentBytesLookup(texId)?.takeIf { it > 0L } ?: continue
            residentBytes += bytes
            residentCount++
        }
        return LinksetTextureVramEstimate(
            residentBytes = residentBytes,
            uniqueTextureCount = uniqueIds.size,
            residentTextureCount = residentCount,
        )
    }

    /**
     * Builds a unified [ParcelBudgetSnapshot] across visible root linksets in [scene], joining
     * [landResourcesReport] entries by `objectId` and deduplicated resident texture bytes via
     * [residentTextureBytesLookup].
     */
    fun buildSnapshot(
        scene: SceneStore,
        referencePos: Vec3?,
        landResourcesReport: LandResourcesReport? = null,
        residentTextureBytesLookup: (UUID) -> Long? = { null },
        nameLookup: (UUID) -> String? = { null },
        inspectLookup: (Long, UUID?) -> ObjectInspectInfo? = { _, _ -> null },
        sortMetric: ParcelBudgetMetric = ParcelBudgetMetric.LAND_IMPACT,
        includeRoot: (SimObject) -> Boolean = { true },
    ): ParcelBudgetSnapshot {
        val scriptByObjectId = HashMap<UUID, LandScriptObjectEntry>()
        if (landResourcesReport != null) {
            for (entry in landResourcesReport.objects) {
                if (entry.objectId == NULL_UUID) continue
                val existing = scriptByObjectId[entry.objectId]
                if (existing == null) {
                    scriptByObjectId[entry.objectId] = entry
                } else {
                    scriptByObjectId[entry.objectId] = existing.copy(
                        memoryBytes = existing.memoryBytes + entry.memoryBytes,
                        urls = existing.urls + entry.urls,
                    )
                }
            }
        }

        val rows = ArrayList<ParcelBudgetObjectRow>()
        val parcelUniqueTextures = LinkedHashSet<UUID>()
        var totalPrimCount = 0
        var totalLandImpact = 0
        var costScannedCount = 0

        scene.forEachObject { obj ->
            if (obj.isAvatar) return@forEachObject
            val attachRoot = scene.attachmentRoot(obj)
            if (attachRoot != null) return@forEachObject
            if (obj.parentId != 0L || !includeRoot(obj)) return@forEachObject

            val wt = scene.worldTransform(obj)
            val worldPos = wt?.first ?: obj.position
            val distMeters = referencePos?.let { ref ->
                val dx = worldPos.x - ref.x
                val dy = worldPos.y - ref.y
                val dz = worldPos.z - ref.z
                sqrt(dx * dx + dy * dy + dz * dz)
            }

            val members = scene.linksetMembers(obj)
            val primCount = members.size.coerceAtLeast(1)
            val uniqueTexIds = LinkedHashSet<UUID>()
            for (member in members) {
                collectObjectTextureIds(member, uniqueTexIds)
            }
            val _ = parcelUniqueTextures.addAll(uniqueTexIds)
            var residentBytes = 0L
            var residentCount = 0
            for (texId in uniqueTexIds) {
                val bytes = residentTextureBytesLookup(texId)?.takeIf { it > 0L } ?: continue
                residentBytes += bytes
                residentCount++
            }

            val fullId = obj.fullId?.takeUnless { it == NULL_UUID }
            val scriptEntry = fullId?.let { scriptByObjectId[it] }
            val inspectInfo = inspectLookup(obj.localId, fullId)
            val ownerId = (inspectInfo?.ownerId ?: scriptEntry?.ownerId ?: obj.ownerId)?.takeUnless { it == NULL_UUID }
            val ownerName = ownerId?.let(nameLookup)?.takeIf { it.isNotBlank() }
            val resolvedName = fullId?.let(nameLookup)?.takeIf { it.isNotBlank() }
                ?: inspectInfo?.name?.takeIf { it.isNotBlank() }
                ?: scriptEntry?.name?.takeIf { it.isNotBlank() }
                ?: obj.text?.lineSequence()?.firstOrNull()?.take(48)?.takeIf { it.isNotBlank() }
                ?: ""

            val costData = obj.costData
            val landImpact = costData?.landImpact
            if (costData != null) {
                costScannedCount++
                totalLandImpact += costData.landImpact
            }
            totalPrimCount += primCount

            val scriptBytes = when {
                scriptEntry != null -> scriptEntry.memoryBytes
                landResourcesReport != null -> 0L
                else -> null
            }
            val scriptKb = scriptBytes?.let(ScriptResourceSummary::bytesToKb)
            val scriptUrls = when {
                scriptEntry != null -> scriptEntry.urls
                landResourcesReport != null -> 0
                else -> null
            }

            val combinedScore = computeCombinedScore(
                landImpact = landImpact,
                primCount = primCount,
                scriptMemoryKb = scriptKb,
                textureVramBytes = residentBytes,
            )

            rows += ParcelBudgetObjectRow(
                localId = obj.localId,
                fullId = fullId,
                name = resolvedName,
                ownerId = ownerId,
                ownerName = ownerName,
                worldPos = worldPos,
                distanceMeters = distMeters,
                primCount = primCount,
                landImpact = landImpact,
                costData = costData,
                scriptMemoryBytes = scriptBytes,
                scriptMemoryKb = scriptKb,
                scriptUrls = scriptUrls,
                estimatedTextureVramBytes = residentBytes,
                uniqueTextureCount = uniqueTexIds.size,
                residentTextureCount = residentCount,
                combinedScore = combinedScore,
            )
        }

        var totalParcelVramBytes = 0L
        var residentParcelTextureCount = 0
        for (texId in parcelUniqueTextures) {
            val bytes = residentTextureBytesLookup(texId)?.takeIf { it > 0L } ?: continue
            totalParcelVramBytes += bytes
            residentParcelTextureCount++
        }

        val sorted = sortRows(rows, sortMetric)
        return ParcelBudgetSnapshot(
            rows = sorted,
            totalLinksetCount = sorted.size,
            costScannedCount = costScannedCount,
            totalPrimCount = totalPrimCount,
            totalLandImpact = totalLandImpact,
            totalScriptMemoryBytes = landResourcesReport?.summary?.usedMemoryBytes,
            totalScriptMemoryKb = landResourcesReport?.summary?.usedMemoryKb,
            totalScriptUrls = landResourcesReport?.summary?.usedUrls,
            totalEstimatedTextureVramBytes = totalParcelVramBytes,
            uniqueParcelTextureCount = parcelUniqueTextures.size,
            residentParcelTextureCount = residentParcelTextureCount,
        )
    }

    fun computeCombinedScore(
        landImpact: Int?,
        primCount: Int,
        scriptMemoryKb: Long?,
        textureVramBytes: Long,
    ): Double {
        val liComponent = (landImpact ?: primCount).coerceAtLeast(0).toDouble() / COMBINED_LI_SCALE
        val scriptComponent = (scriptMemoryKb ?: 0L).coerceAtLeast(0L).toDouble() / COMBINED_SCRIPT_KB_SCALE
        val vramComponent = (textureVramBytes.coerceAtLeast(0L).toDouble() / BYTES_PER_MB) / COMBINED_VRAM_MB_SCALE
        return liComponent + scriptComponent + vramComponent
    }

    fun classifySeverity(
        metric: ParcelBudgetMetric,
        landImpact: Int?,
        scriptMemoryKb: Long?,
        textureVramBytes: Long,
        combinedScore: Double,
    ): ParcelBudgetSeverity = when (metric) {
        ParcelBudgetMetric.LAND_IMPACT -> {
            val li = landImpact ?: 0
            when {
                li >= 100 -> ParcelBudgetSeverity.CRITICAL
                li >= 35 -> ParcelBudgetSeverity.HIGH
                li >= 10 -> ParcelBudgetSeverity.MEDIUM
                else -> ParcelBudgetSeverity.LOW
            }
        }

        ParcelBudgetMetric.SCRIPT_KB -> {
            val kb = scriptMemoryKb ?: 0L
            when {
                kb >= 512L -> ParcelBudgetSeverity.CRITICAL
                kb >= 192L -> ParcelBudgetSeverity.HIGH
                kb >= 64L -> ParcelBudgetSeverity.MEDIUM
                else -> ParcelBudgetSeverity.LOW
            }
        }

        ParcelBudgetMetric.TEXTURE_VRAM -> {
            val mb = textureVramBytes.toDouble() / BYTES_PER_MB
            when {
                mb >= 16.0 -> ParcelBudgetSeverity.CRITICAL
                mb >= 6.0 -> ParcelBudgetSeverity.HIGH
                mb >= 2.0 -> ParcelBudgetSeverity.MEDIUM
                else -> ParcelBudgetSeverity.LOW
            }
        }

        ParcelBudgetMetric.COMBINED -> when {
            combinedScore >= 3.0 -> ParcelBudgetSeverity.CRITICAL
            combinedScore >= 1.5 -> ParcelBudgetSeverity.HIGH
            combinedScore >= 0.5 -> ParcelBudgetSeverity.MEDIUM
            else -> ParcelBudgetSeverity.LOW
        }
    }

    fun formatBytesCompact(
        bytes: Long,
        locale: Locale = Locale.getDefault(),
    ): String {
        val clamped = bytes.coerceAtLeast(0L)
        return when {
            clamped >= 1024L * 1024L -> String.format(locale, "%.1f MB", clamped.toDouble() / BYTES_PER_MB)
            clamped >= 1024L -> "${clamped / 1024L} KB"
            clamped > 0L -> "1 KB"
            else -> "0 KB"
        }
    }

    fun formatMetricValue(
        metric: ParcelBudgetMetric,
        landImpact: Int?,
        primCount: Int,
        scriptMemoryKb: Long?,
        textureVramBytes: Long,
        combinedScore: Double,
        locale: Locale = Locale.getDefault(),
    ): String = when (metric) {
        ParcelBudgetMetric.LAND_IMPACT -> landImpact?.let { "$it LI" } ?: "$primCount prim"
        ParcelBudgetMetric.SCRIPT_KB -> scriptMemoryKb?.let { "$it KB" } ?: "—"
        ParcelBudgetMetric.TEXTURE_VRAM -> formatBytesCompact(textureVramBytes, locale)
        ParcelBudgetMetric.COMBINED -> String.format(locale, "%.1fx", combinedScore)
    }

    fun sortRows(
        rows: List<ParcelBudgetObjectRow>,
        metric: ParcelBudgetMetric,
    ): List<ParcelBudgetObjectRow> {
        if (rows.size <= 1) return rows
        val nameComparator = LocaleCollation.stringComparator()
        val comparator = when (metric) {
            ParcelBudgetMetric.LAND_IMPACT -> compareByDescending<ParcelBudgetObjectRow> { it.landImpact != null }
                .thenByDescending { it.landImpact ?: it.primCount }
                .thenByDescending { it.primCount }
                .thenByDescending { it.estimatedTextureVramBytes }
                .thenBy(nameComparator) { it.name }

            ParcelBudgetMetric.SCRIPT_KB -> compareByDescending<ParcelBudgetObjectRow> { it.scriptMemoryBytes != null }
                .thenByDescending { it.scriptMemoryBytes ?: -1L }
                .thenByDescending { it.scriptUrls ?: -1 }
                .thenByDescending { it.landImpact ?: it.primCount }
                .thenBy(nameComparator) { it.name }

            ParcelBudgetMetric.TEXTURE_VRAM -> compareByDescending<ParcelBudgetObjectRow> { it.estimatedTextureVramBytes }
                .thenByDescending { it.uniqueTextureCount }
                .thenByDescending { it.landImpact ?: it.primCount }
                .thenBy(nameComparator) { it.name }

            ParcelBudgetMetric.COMBINED -> compareByDescending<ParcelBudgetObjectRow> { it.combinedScore }
                .thenByDescending { it.landImpact ?: it.primCount }
                .thenByDescending { it.estimatedTextureVramBytes }
                .thenBy(nameComparator) { it.name }
        }
        return rows.sortedWith(comparator)
    }
}
