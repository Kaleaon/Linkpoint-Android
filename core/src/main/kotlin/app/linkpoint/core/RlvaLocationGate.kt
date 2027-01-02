package app.linkpoint.core

import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.tools.RlvaEngine

/**
 * Thrown when an active RLVa `@showloc=n` restriction blocks an action that would capture or
 * transmit the resident's live region, parcel, or coordinates.
 *
 * Subclasses [IllegalStateException] so existing callers catching [IllegalStateException] remain
 * compatible while UI error formatters can map [reason] to a localized notice.
 */
class RlvaLocationRestrictedException(
    val reason: SessionNoticeReason = SessionNoticeReason.RlvaLocationRestricted,
    message: String = RlvaLocationGate.LOCATION_RESTRICTED_MESSAGE,
) : IllegalStateException(message)

/**
 * Unified RLVa `@showloc` enforcement helper for `:core` and `:app`.
 *
 * Preserves the opt-in guarantee: when [RlvaEngine.enabled] is `false`, every gate returns
 * allowed immediately with no behavior change.
 */
object RlvaLocationGate {
    internal const val LOCATION_RESTRICTED_MESSAGE = "Location actions are restricted by RLVa"

    /**
     * True if reading, capturing, or transmitting the resident's live location is allowed under
     * the current [rlva] state.
     */
    fun canShowLocation(rlva: RlvaEngine): Boolean = !rlva.enabled || rlva.canShowLocation()

    /**
     * True if saving a pick or classified is allowed under [rlva]. Updating an existing record
     * that preserves an explicit saved [hasExplicitSavedPosition] remains allowed even under
     * `@showloc=n`.
     */
    fun canSaveLocationRecord(
        rlva: RlvaEngine,
        hasExplicitSavedPosition: Boolean,
    ): Boolean = hasExplicitSavedPosition || canShowLocation(rlva)

    /**
     * Resolves the effective `includeLocation` flag for Profile Feed or snapshot exports under
     * [rlva], forcing `false` whenever `@showloc=n` is active.
     */
    fun effectiveIncludeSnapshotLocation(
        rlva: RlvaEngine,
        requestedIncludeLocation: Boolean,
    ): Boolean = requestedIncludeLocation && canShowLocation(rlva)

    internal fun checkShowLocationOrNotice(session: ViewerSession): Boolean {
        if (canShowLocation(session.rlva)) return true
        emitLocationRestrictedNotice(session)
        return false
    }

    internal fun requireShowLocationOrNotice(session: ViewerSession) {
        if (!checkShowLocationOrNotice(session)) {
            throw RlvaLocationRestrictedException()
        }
    }

    internal fun emitLocationRestrictedNotice(session: ViewerSession) {
        val _ = session._notices.tryEmit(
            ViewerNotice.Error(
                LOCATION_RESTRICTED_MESSAGE,
                typedReason = SessionNoticeReason.RlvaLocationRestricted,
            ),
        )
    }
}
