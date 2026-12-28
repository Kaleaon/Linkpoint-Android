package app.linkpoint.core.sim

import java.util.UUID

/**
 * Authoritative session-lifetime bytes for locally imported `.oar`/`.iar` assets, not a disposable
 * cache. Rejects an entire batch before mutating inventory if the retained store cannot admit it.
 */
internal class LocalGridImportedAssetStore(
    private val maxBytes: Long,
    private val maxCount: Int,
) {
    private val lock = Any()
    private val entries = HashMap<UUID, ByteArray>()
    private var totalBytes: Long = 0L

    fun putBatchCopy(assets: Map<UUID, IarArchiveAsset>) = synchronized(lock) {
        var resultingCount = entries.size.toLong()
        var resultingBytes = totalBytes
        for ((id, asset) in assets) {
            val prior = entries[id]
            if (prior == null) {
                resultingCount++
            } else {
                resultingBytes -= prior.size
            }
            val size = asset.data.size.toLong()
            if (size > maxBytes || resultingBytes > Long.MAX_VALUE - size) {
                throw IarLimitExceededException(
                    IarLimitType.MAX_IMPORTED_ASSET_BYTES,
                    maxBytes,
                    "Local imported asset byte capacity exceeded",
                )
            }
            resultingBytes += size
        }
        if (resultingCount > maxCount) {
            throw IarLimitExceededException(
                IarLimitType.MAX_IMPORTED_ASSET_COUNT,
                maxCount.toLong(),
                "Local imported asset count capacity exceeded",
            )
        }
        if (resultingBytes > maxBytes) {
            throw IarLimitExceededException(
                IarLimitType.MAX_IMPORTED_ASSET_BYTES,
                maxBytes,
                "Local imported asset byte capacity exceeded",
            )
        }
        val copies = assets.mapValues { (_, asset) -> asset.data.copyOf() }
        entries.putAll(copies)
        totalBytes = resultingBytes
    }

    /**
     * Stores as many entries from [assets] as fit within [maxBytes] and [maxCount], making
     * defensive byte copies under [lock] and returning the set of committed asset UUIDs.
     */
    fun putWithinBudget(assets: Map<UUID, ByteArray>): Set<UUID> = synchronized(lock) {
        if (assets.isEmpty()) return@synchronized emptySet()
        val committed = LinkedHashSet<UUID>(assets.size)
        for ((id, raw) in assets) {
            if (raw.isEmpty()) continue
            val prior = entries[id]
            val nextCount = if (prior == null) entries.size + 1 else entries.size
            if (nextCount > maxCount) continue
            val priorSize = prior?.size?.toLong() ?: 0L
            val size = raw.size.toLong()
            if (size > maxBytes || (totalBytes - priorSize) > maxBytes - size) continue
            entries[id] = raw.copyOf()
            totalBytes = totalBytes - priorSize + size
            committed += id
        }
        committed
    }

    fun get(assetId: UUID): ByteArray? = synchronized(lock) {
        entries[assetId]
    }

    fun retainedBytes(): Long = synchronized(lock) { totalBytes }

    fun size(): Int = synchronized(lock) { entries.size }
}
