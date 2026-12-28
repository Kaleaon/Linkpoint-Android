package app.linkpoint.viewer.ui

import java.util.UUID

/**
 * Bounded session-scoped LRU holder for oversized active script drafts so configuration changes
 * preserve edits without placing large UTF-16 strings into Android's saved-instance Binder bundle.
 */
class ScriptEditorDraftStore(
    maxEntries: Int = DEFAULT_MAX_ENTRIES,
    maxTotalBytes: Int = DEFAULT_MAX_TOTAL_BYTES,
) {
    private val maxEntriesLimit = maxEntries.coerceAtLeast(1)
    private val maxTotalBytesLimit = maxTotalBytes.coerceAtLeast(0)
    private val lock = Any()
    private val drafts = LinkedHashMap<UUID, String>(16, 0.75f, true)
    private var totalBytes = 0
    private var boundAccountKey: String? = null

    val entryCount: Int
        get() = synchronized(lock) { drafts.size }

    val retainedBytes: Int
        get() = synchronized(lock) { totalBytes }

    fun put(itemId: UUID, source: String) {
        synchronized(lock) {
            val previous = drafts.remove(itemId)
            if (previous != null) {
                totalBytes = (totalBytes - estimateUtf16Bytes(previous)).coerceAtLeast(0)
            }
            val nextBytes = estimateUtf16Bytes(source)
            if (nextBytes > maxTotalBytesLimit) {
                evictToBudgetLocked(protectedItemId = null, maxEntries = maxEntriesLimit, maxBytes = maxTotalBytesLimit)
                return
            }
            drafts[itemId] = source
            totalBytes += nextBytes
            evictToBudgetLocked(protectedItemId = itemId, maxEntries = maxEntriesLimit, maxBytes = maxTotalBytesLimit)
        }
    }

    fun get(itemId: UUID): String? = synchronized(lock) { drafts[itemId] }

    fun remove(itemId: UUID) {
        synchronized(lock) {
            val removed = drafts.remove(itemId)
            if (removed != null) {
                totalBytes = (totalBytes - estimateUtf16Bytes(removed)).coerceAtLeast(0)
            }
        }
    }

    fun trim(aggressive: Boolean, protectedItemId: UUID? = null) {
        synchronized(lock) {
            if (aggressive) {
                val iterator = drafts.entries.iterator()
                while (iterator.hasNext()) {
                    val entry = iterator.next()
                    if (entry.key != protectedItemId) {
                        totalBytes = (totalBytes - estimateUtf16Bytes(entry.value)).coerceAtLeast(0)
                        iterator.remove()
                    }
                }
            } else {
                val targetEntries = (maxEntriesLimit / 2).coerceAtLeast(1)
                val targetBytes = maxTotalBytesLimit / 2
                evictToBudgetLocked(
                    protectedItemId = protectedItemId,
                    maxEntries = targetEntries,
                    maxBytes = targetBytes,
                )
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            boundAccountKey = null
            drafts.clear()
            totalBytes = 0
        }
    }

    /**
     * Binds the store to the connected resident account key.
     *
     * Same-account reconnects preserve existing script drafts; connecting under a different
     * account clears all previously stored drafts and resets [retainedBytes] to zero.
     */
    fun bindAccount(accountKey: String) {
        val normalized = accountKey.trim()
        if (normalized.isEmpty()) return
        synchronized(lock) {
            val previous = boundAccountKey
            if (previous != null && previous != normalized) {
                drafts.clear()
                totalBytes = 0
            }
            boundAccountKey = normalized
        }
    }

    private fun evictToBudgetLocked(protectedItemId: UUID?, maxEntries: Int, maxBytes: Int) {
        while (drafts.size > maxEntries || totalBytes > maxBytes) {
            val victimKey = drafts.keys.firstOrNull { it != protectedItemId } ?: break
            val removed = drafts.remove(victimKey) ?: break
            totalBytes = (totalBytes - estimateUtf16Bytes(removed)).coerceAtLeast(0)
        }
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 8
        const val DEFAULT_MAX_TOTAL_BYTES = 1 * 1024 * 1024

        private fun estimateUtf16Bytes(text: String): Int = text.length * 2
    }
}
