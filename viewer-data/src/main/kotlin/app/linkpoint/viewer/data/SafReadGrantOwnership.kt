package app.linkpoint.viewer.data

/**
 * Android persisted URI grants are app-wide, not reference counted by feature. Only a
 * newly acquired, unchanged grant with no other observed consumer can be released.
 * Ownership is deliberately process-local: legacy, restored and prior-process grants
 * have unknown provenance and must not be revoked by a single feature.
 */
class SafReadGrantOwnership {
    data class Grant(val readable: Boolean, val writable: Boolean, val persistedTime: Long)

    enum class Acquisition { EXISTING, NEW_EXCLUSIVE, NEW_SHARED, MISSING }

    private val ownedByLsl = mutableMapOf<String, Long>()
    private val otherConsumers = mutableSetOf<String>()

    /** Marks a URI as potentially shared before another feature tries to read or persist it. */
    @Synchronized
    fun retainForOtherConsumer(uri: String) {
        val _ = otherConsumers.add(uri)
        val _ = ownedByLsl.remove(uri)
    }

    /**
     * Reuses a current read grant without claiming ownership, or records new LSL-only
     * ownership when no grant existed. Verify actual persistence before changing settings.
     */
    @Synchronized
    fun ensureLslReadGrant(uri: String, inspect: () -> Grant?, takeRead: () -> Unit): Acquisition {
        val before = inspect()
        if (before?.readable == true) return Acquisition.EXISTING
        val _ = ownedByLsl.remove(uri)
        takeRead()
        val after = inspect() ?: return Acquisition.MISSING
        if (!after.readable) return Acquisition.MISSING
        if (before == null && !after.writable && uri !in otherConsumers) {
            ownedByLsl[uri] = after.persistedTime
            return Acquisition.NEW_EXCLUSIVE
        }
        return Acquisition.NEW_SHARED
    }

    /** Release read only when current grant identity, exclusive ownership and consumers agree. */
    @Synchronized
    fun releaseLslIfExclusive(uri: String, inspect: () -> Grant?, isShared: () -> Boolean, releaseRead: () -> Unit) {
        val ownedTime = ownedByLsl.remove(uri) ?: return
        if (uri in otherConsumers || isShared()) return
        val current = inspect() ?: return
        if (current.readable && !current.writable && current.persistedTime == ownedTime) {
            releaseRead()
        }
    }

    companion object {
        val process = SafReadGrantOwnership()
    }
}
