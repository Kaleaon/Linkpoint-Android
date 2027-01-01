package app.linkpoint.viewer.ui

import androidx.compose.runtime.Immutable
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.RegionRatingKind
import kotlin.math.roundToInt

/**
 * Priority-ordered parcel status flags derived from Second Life [ParcelFlags].
 */
@Immutable
enum class ParcelRestrictionFlag {
    NO_FLY,
    NO_BUILD,
    NO_SCRIPTS,
    NO_VOICE,
    NO_PUSH,
    DAMAGE,
    FOR_SALE,
}

/**
 * Immutable snapshot of the current region maturity, parcel identity, coordinates, and active
 * parcel restriction flags for display in the top bar location cluster and quick status sheet.
 */
@Immutable
data class ParcelStatusSnapshot(
    val regionName: String?,
    val parcelName: String?,
    val maturityKind: RegionRatingKind,
    val maturityBadge: String?,
    val maturityLabel: String?,
    val coordinates: Triple<Int, Int, Int>?,
    val activeRestrictions: List<ParcelRestrictionFlag>,
    val hideLocation: Boolean,
    val isConnected: Boolean,
) {
    /** Returns up to [maxIcons] highest-priority active restriction flags for compact display. */
    fun visibleRestrictions(maxIcons: Int = DEFAULT_MAX_TOP_BAR_ICONS): List<ParcelRestrictionFlag> {
        if (hideLocation || maxIcons <= 0) return emptyList()
        return activeRestrictions.take(maxIcons)
    }

    /** Returns the count of additional active restrictions beyond [maxIcons], or `0` if all fit. */
    fun overflowRestrictionCount(maxIcons: Int = DEFAULT_MAX_TOP_BAR_ICONS): Int {
        if (hideLocation || maxIcons <= 0) return 0
        return (activeRestrictions.size - maxIcons).coerceAtLeast(0)
    }

    /**
     * Builds a canonical `secondlife://<region>/<x>/<y>/<z>` SLurl when location is visible and a
     * non-blank region name is available; returns `null` when hidden or unavailable.
     */
    fun buildSlurl(): String? {
        if (hideLocation) return null
        val region = regionName?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val encodedRegion = region.replace(" ", "%20")
        val (x, y, z) = coordinates ?: DEFAULT_SLURL_COORDINATES
        return "secondlife://$encodedRegion/$x/$y/$z"
    }

    companion object {
        const val DEFAULT_MAX_TOP_BAR_ICONS: Int = 3
        private val DEFAULT_SLURL_COORDINATES = Triple(128, 128, 24)

        /**
         * Derives active [ParcelRestrictionFlag]s in priority order from a [ParcelFlags] bitmask.
         */
        fun decodeRestrictions(parcelFlags: Long): List<ParcelRestrictionFlag> = buildList(7) {
            if ((parcelFlags and ParcelFlags.ALLOW_FLY) == 0L) add(ParcelRestrictionFlag.NO_FLY)
            if ((parcelFlags and ParcelFlags.CREATE_OBJECTS) == 0L) add(ParcelRestrictionFlag.NO_BUILD)
            if ((parcelFlags and ParcelFlags.ALLOW_OTHER_SCRIPTS) == 0L) add(ParcelRestrictionFlag.NO_SCRIPTS)
            if ((parcelFlags and ParcelFlags.ALLOW_VOICE_CHAT) == 0L) add(ParcelRestrictionFlag.NO_VOICE)
            if ((parcelFlags and ParcelFlags.RESTRICT_PUSHOBJECT) != 0L) add(ParcelRestrictionFlag.NO_PUSH)
            if ((parcelFlags and ParcelFlags.ALLOW_DAMAGE) != 0L) add(ParcelRestrictionFlag.DAMAGE)
            if ((parcelFlags and ParcelFlags.FOR_SALE) != 0L) add(ParcelRestrictionFlag.FOR_SALE)
        }

        /** Maps [RegionRatingKind] to its compact single-letter maturity badge (`G`, `M`, `A`). */
        fun maturityBadgeFor(kind: RegionRatingKind): String? = when (kind) {
            RegionRatingKind.GENERAL -> "G"

            RegionRatingKind.MODERATE -> "M"

            RegionRatingKind.ADULT -> "A"

            RegionRatingKind.OFFLINE,
            RegionRatingKind.WATER,
            RegionRatingKind.UNKNOWN,
            -> null
        }

        /** Computes a [ParcelStatusSnapshot] from live session region, parcel, and position state. */
        fun from(
            region: RegionInfo?,
            parcel: ParcelInfo?,
            agentPosition: Vec3?,
            hideLocation: Boolean,
            isConnected: Boolean,
        ): ParcelStatusSnapshot {
            val access = region?.access
            val maturityKind = MapTiles.ratingKind(access)
            val maturityBadge = if (hideLocation) null else maturityBadgeFor(maturityKind)
            val maturityLabel = if (hideLocation || maturityBadge == null) {
                null
            } else {
                MapTiles.ratingName(access)
            }
            val coords = if (hideLocation || agentPosition == null) {
                null
            } else {
                Triple(
                    agentPosition.x.roundToInt(),
                    agentPosition.y.roundToInt(),
                    agentPosition.z.roundToInt(),
                )
            }
            val restrictions = if (parcel != null) decodeRestrictions(parcel.parcelFlags) else emptyList()
            return ParcelStatusSnapshot(
                regionName = if (hideLocation) null else region?.name?.trim()?.takeIf { it.isNotEmpty() },
                parcelName = if (hideLocation) null else parcel?.name?.trim()?.takeIf { it.isNotEmpty() },
                maturityKind = if (hideLocation) RegionRatingKind.UNKNOWN else maturityKind,
                maturityBadge = maturityBadge,
                maturityLabel = maturityLabel,
                coordinates = coords,
                activeRestrictions = restrictions,
                hideLocation = hideLocation,
                isConnected = isConnected,
            )
        }
    }
}
