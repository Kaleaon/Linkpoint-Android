package app.linkpoint.viewer.ui

import app.linkpoint.core.inventory.NotecardEmbeddedItem

/**
 * In-memory snapshot of an active notecard edit session kept off Android's saved-instance Binder
 * [android.os.Bundle] so large bodies and embedded item lists survive configuration changes without
 * risking `TransactionTooLargeException`.
 */
data class NotecardEditorSessionSnapshot(
    val initialText: String,
    val body: String,
    val initialAttachments: List<NotecardEmbeddedItem> = emptyList(),
    val attachments: List<NotecardEmbeddedItem> = emptyList(),
    val embeddedItemsBlock: ByteArray? = null,
    val embeddedItemCount: Int = maxOf(initialAttachments.size, attachments.size),
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is NotecardEditorSessionSnapshot) return false
        if (initialText != other.initialText) return false
        if (body != other.body) return false
        if (initialAttachments != other.initialAttachments) return false
        if (attachments != other.attachments) return false
        if (embeddedItemCount != other.embeddedItemCount) return false
        if (embeddedItemsBlock != null) {
            if (other.embeddedItemsBlock == null) return false
            if (!embeddedItemsBlock.contentEquals(other.embeddedItemsBlock)) return false
        } else if (other.embeddedItemsBlock != null) {
            return false
        }
        return true
    }

    override fun hashCode(): Int {
        var result = initialText.hashCode()
        result = 31 * result + body.hashCode()
        result = 31 * result + initialAttachments.hashCode()
        result = 31 * result + attachments.hashCode()
        result = 31 * result + (embeddedItemsBlock?.contentHashCode() ?: 0)
        result = 31 * result + embeddedItemCount
        return result
    }
}

/**
 * Bounded, account-scoped in-memory LRU holder for active notecard edit sessions so configuration
 * changes and Activity recreation preserve full text and embedded attachments without overflowing
 * Android's saved-instance Binder Bundle.
 */
class NotecardEditorSessionStore(
    maxEntries: Int = DEFAULT_MAX_ENTRIES,
    maxTotalBytes: Int = DEFAULT_MAX_TOTAL_BYTES,
) {
    private val maxEntriesLimit = maxEntries.coerceAtLeast(1)
    private val maxTotalBytesLimit = maxTotalBytes.coerceAtLeast(0)
    private val lock = Any()
    private val snapshots = LinkedHashMap<String, NotecardEditorSessionSnapshot>(16, 0.75f, true)
    private var totalBytes = 0
    private var boundAccountKey: String? = null
    private var activeEditorKey: String? = null

    val entryCount: Int
        get() = synchronized(lock) { snapshots.size }

    val retainedBytes: Int
        get() = synchronized(lock) { totalBytes }

    fun markActive(key: String) {
        synchronized(lock) {
            activeEditorKey = key
        }
    }

    fun clearActive(key: String) {
        synchronized(lock) {
            if (activeEditorKey == key) {
                activeEditorKey = null
            }
        }
    }

    fun put(key: String, snapshot: NotecardEditorSessionSnapshot) {
        synchronized(lock) {
            val previous = snapshots.remove(key)
            if (previous != null) {
                totalBytes = (totalBytes - estimateSnapshotBytes(previous)).coerceAtLeast(0)
            }
            val nextBytes = estimateSnapshotBytes(snapshot)
            if (nextBytes > maxTotalBytesLimit) {
                evictToBudgetLocked(
                    protectedKey = activeEditorKey,
                    maxEntries = maxEntriesLimit,
                    maxBytes = maxTotalBytesLimit,
                )
                return
            }
            snapshots[key] = snapshot
            totalBytes += nextBytes
            evictToBudgetLocked(
                protectedKey = key,
                maxEntries = maxEntriesLimit,
                maxBytes = maxTotalBytesLimit,
            )
        }
    }

    fun get(key: String): NotecardEditorSessionSnapshot? = synchronized(lock) { snapshots[key] }

    fun remove(key: String) {
        synchronized(lock) {
            val removed = snapshots.remove(key)
            if (removed != null) {
                totalBytes = (totalBytes - estimateSnapshotBytes(removed)).coerceAtLeast(0)
            }
            if (activeEditorKey == key) {
                activeEditorKey = null
            }
        }
    }

    fun trim(aggressive: Boolean, protectedKey: String? = null) {
        synchronized(lock) {
            val effectiveProtectedKey = protectedKey ?: activeEditorKey
            if (aggressive) {
                val iterator = snapshots.entries.iterator()
                while (iterator.hasNext()) {
                    val entry = iterator.next()
                    if (entry.key != effectiveProtectedKey) {
                        totalBytes = (totalBytes - estimateSnapshotBytes(entry.value)).coerceAtLeast(0)
                        iterator.remove()
                    }
                }
            } else {
                val targetEntries = (maxEntriesLimit / 2).coerceAtLeast(1)
                val targetBytes = maxTotalBytesLimit / 2
                evictToBudgetLocked(
                    protectedKey = effectiveProtectedKey,
                    maxEntries = targetEntries,
                    maxBytes = targetBytes,
                )
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            boundAccountKey = null
            activeEditorKey = null
            snapshots.clear()
            totalBytes = 0
        }
    }

    /**
     * Binds the store to the connected resident account key.
     *
     * Same-account reconnects preserve existing notecard session snapshots; connecting under a
     * different account clears all previously stored snapshots and resets [retainedBytes] to zero.
     */
    fun bindAccount(accountKey: String) {
        val normalized = accountKey.trim()
        if (normalized.isEmpty()) return
        synchronized(lock) {
            val previous = boundAccountKey
            if (previous != null && previous != normalized) {
                activeEditorKey = null
                snapshots.clear()
                totalBytes = 0
            }
            boundAccountKey = normalized
        }
    }

    private fun evictToBudgetLocked(protectedKey: String?, maxEntries: Int, maxBytes: Int) {
        while (snapshots.size > maxEntries || totalBytes > maxBytes) {
            val victimKey = snapshots.keys.firstOrNull { it != protectedKey } ?: break
            val removed = snapshots.remove(victimKey) ?: break
            totalBytes = (totalBytes - estimateSnapshotBytes(removed)).coerceAtLeast(0)
        }
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 8
        const val DEFAULT_MAX_TOTAL_BYTES = 4 * 1024 * 1024

        private const val EMBEDDED_ITEM_OVERHEAD_BYTES = 64L

        internal fun estimateSnapshotBytes(snapshot: NotecardEditorSessionSnapshot): Int {
            var total = 0L
            total += snapshot.initialText.length.toLong() * 2L
            total += snapshot.body.length.toLong() * 2L
            total += snapshot.embeddedItemsBlock?.size?.toLong() ?: 0L
            total += estimateAttachmentsBytes(snapshot.initialAttachments)
            if (snapshot.attachments !== snapshot.initialAttachments) {
                total += estimateAttachmentsBytes(snapshot.attachments)
            }
            return total.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }

        private fun estimateAttachmentsBytes(items: List<NotecardEmbeddedItem>): Long {
            var total = 0L
            for (item in items) {
                total += EMBEDDED_ITEM_OVERHEAD_BYTES
                total += item.name.length.toLong() * 2L
                total += item.description.length.toLong() * 2L
                total += (item.rawInvItemBlock?.length?.toLong() ?: 0L) * 2L
            }
            return total
        }
    }
}
