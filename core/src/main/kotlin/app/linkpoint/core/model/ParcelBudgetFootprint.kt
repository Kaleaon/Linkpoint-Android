package app.linkpoint.core.model

import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.scene.Vec3

/** Exact 4m parcel bitmap for a standard 256m region. Never infer membership from an AABB. */
class ParcelBudgetFootprint private constructor(
    private val cells: List<Byte>,
) {
    fun contains(position: Vec3): Boolean {
        if (!position.x.isFinite() || !position.y.isFinite() ||
            position.x < 0f || position.y < 0f || position.x >= 256f || position.y >= 256f
        ) {
            return false
        }
        val index = (position.y / 4f).toInt() * 64 + (position.x / 4f).toInt()
        return (cells[index / 8].toInt() and (1 shl (index % 8))) != 0
    }

    override fun equals(other: Any?): Boolean = other is ParcelBudgetFootprint && cells == other.cells

    override fun hashCode(): Int = cells.hashCode()

    companion object {
        fun fromBitmap(bitmap: ByteArray?): ParcelBudgetFootprint? = bitmap?.takeIf { it.size == 512 && it.any { byte -> byte != 0.toByte() } }
            ?.let { ParcelBudgetFootprint(it.toList()) }
    }
}

/** A confirmed current parcel, scoped to a particular grid, region, resident and parcel-properties revision. */
data class ParcelBudgetScope(
    val agentId: java.util.UUID,
    val regionHandle: Long,
    val localId: Int,
    val revision: Long,
    val footprint: ParcelBudgetFootprint,
    val gridKey: String = GridCacheKey.DEFAULT,
) {
    private val canonicalGridKey: String = GridCacheKey.sanitize(gridKey)

    fun containsRoot(obj: app.linkpoint.core.scene.SimObject): Boolean = !obj.isAvatar && obj.parentId == 0L && obj.fullId != null &&
        obj.fullId != java.util.UUID(0L, 0L) && footprint.contains(obj.position)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ParcelBudgetScope) return false
        return agentId == other.agentId &&
            regionHandle == other.regionHandle &&
            localId == other.localId &&
            revision == other.revision &&
            footprint == other.footprint &&
            canonicalGridKey == other.canonicalGridKey
    }

    override fun hashCode(): Int {
        var result = agentId.hashCode()
        result = 31 * result + regionHandle.hashCode()
        result = 31 * result + localId
        result = 31 * result + revision.hashCode()
        result = 31 * result + footprint.hashCode()
        result = 31 * result + canonicalGridKey.hashCode()
        return result
    }
}
