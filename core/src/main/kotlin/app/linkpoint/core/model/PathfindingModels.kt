package app.linkpoint.core.model

import app.linkpoint.core.scene.Vec3
import java.util.Locale
import java.util.UUID

/**
 * Second Life Pathfinding linkset use type (`use_type` field in `ObjectNavMeshProperties` / `RegionObjects`).
 * Values match Firestorm `LLPathfindingLinkset::ELinksetUse`.
 */
enum class PathfindingLinksetUseType(val wireValue: Int) {
    WALKABLE(0),
    STATIC_OBSTACLE(1),
    DYNAMIC_OBSTACLE(2),
    MATERIAL_VOLUME(3),
    EXCLUSION_VOLUME(4),
    DYNAMIC_PHANTOM(5),
    UNKNOWN(-1),
    ;

    /** True when per-character-type walkability percentages (A/B/C/D) apply to this linkset type. */
    val supportsWalkability: Boolean
        get() = this == WALKABLE || this == MATERIAL_VOLUME

    companion object {
        val EDITABLE_ENTRIES: List<PathfindingLinksetUseType> = listOf(
            WALKABLE,
            STATIC_OBSTACLE,
            DYNAMIC_OBSTACLE,
            MATERIAL_VOLUME,
            EXCLUSION_VOLUME,
            DYNAMIC_PHANTOM,
        )

        fun fromWire(value: Int?): PathfindingLinksetUseType = entries.firstOrNull {
            it.wireValue == value && it != UNKNOWN
        } ?: UNKNOWN
    }
}

/**
 * Region navmesh generation state reported by `NavMeshGenerationStatus` and `NavMeshStatusUpdate`.
 */
enum class NavMeshStatusState {
    UNKNOWN,
    PENDING,
    BUILDING,
    COMPLETE,
    REPENDING,
    ;

    val isDirty: Boolean
        get() = this == PENDING || this == REPENDING

    companion object {
        fun fromWire(raw: String?): NavMeshStatusState = when (raw?.trim()?.lowercase(Locale.US)) {
            "pending" -> PENDING
            "building" -> BUILDING
            "complete" -> COMPLETE
            "repending" -> REPENDING
            else -> UNKNOWN
        }
    }
}

/** Live navmesh generation status snapshot for the current region. */
data class NavMeshStatus(
    val state: NavMeshStatusState = NavMeshStatusState.UNKNOWN,
    val version: Int = 0,
    val regionId: UUID? = null,
)

/**
 * Walkability percentages (0..100) for Second Life Pathfinding character types A, B, C, and D.
 * Used for both walkable/material-volume linksets and region terrain (`TerrainNavMeshProperties`).
 */
data class PathfindingWalkability(
    val a: Int = 100,
    val b: Int = 100,
    val c: Int = 100,
    val d: Int = 100,
) {
    fun clamped(): PathfindingWalkability = PathfindingWalkability(
        a = a.coerceIn(MIN_PERCENT, MAX_PERCENT),
        b = b.coerceIn(MIN_PERCENT, MAX_PERCENT),
        c = c.coerceIn(MIN_PERCENT, MAX_PERCENT),
        d = d.coerceIn(MIN_PERCENT, MAX_PERCENT),
    )

    companion object {
        const val MIN_PERCENT: Int = 0
        const val MAX_PERCENT: Int = 100
    }
}

/** A region linkset entry merged from `RegionObjects` and `ObjectNavMeshProperties`. */
data class PathfindingLinkset(
    val objectId: UUID,
    val name: String = "",
    val description: String = "",
    val ownerId: UUID? = null,
    val isGroupOwned: Boolean = false,
    val isModifiable: Boolean = false,
    val isPhantom: Boolean = false,
    val isScripted: Boolean = false,
    val landImpact: Int = 0,
    val useType: PathfindingLinksetUseType = PathfindingLinksetUseType.UNKNOWN,
    val walkability: PathfindingWalkability = PathfindingWalkability(),
    val location: Vec3? = null,
)

/** An active Pathfinding character entry from `CharacterProperties`. */
data class PathfindingCharacter(
    val objectId: UUID,
    val name: String = "",
    val description: String = "",
    val ownerId: UUID? = null,
    val isGroupOwned: Boolean = false,
    val cpuTimeUs: Double = 0.0,
    val isHorizontal: Boolean = false,
    val length: Float = 0f,
    val radius: Float = 0f,
    val location: Vec3? = null,
    val localId: Long? = null,
) {
    /** Frame CPU time in milliseconds (Second Life reports `cpu_time` in microseconds). */
    val cpuTimeMs: Double
        get() = cpuTimeUs / 1000.0
}

/** Typed failure reason for Second Life Pathfinding capability operations (pure JVM, localized in `:app`). */
sealed interface PathfindingError {
    data object UnavailableInRegion : PathfindingError
    data object PermissionDeniedNavMesh : PathfindingError
    data object PermissionDeniedTerrain : PathfindingError
    data class CapabilityUnavailable(val capabilityName: String) : PathfindingError
    data object InvalidLinksetUseType : PathfindingError
    data class HttpError(val capabilityName: String, val statusCode: Int) : PathfindingError
    data object AgentStateLoadFailed : PathfindingError
    data object NavMeshStatusLoadFailed : PathfindingError
    data object RefreshFailed : PathfindingError
    data object RebakeFailed : PathfindingError
    data object LinksetUpdateFailed : PathfindingError
    data object TerrainWalkabilityUpdateFailed : PathfindingError
    data object RlvaEditRestricted : PathfindingError
    data object RlvaInteractRestricted : PathfindingError
}

/**
 * Typed exception raised by Pathfinding capability actions.
 *
 * [message] carries an English diagnostic trace for logs; UI surfaces must localize [error] instead.
 */
class PathfindingException(
    val error: PathfindingError,
    override val message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** Reactive Pathfinding state for the current region exposed by [app.linkpoint.core.ViewerSession]. */
data class PathfindingState(
    val isAvailable: Boolean = false,
    val canModifyNavMesh: Boolean = false,
    val navMeshStatus: NavMeshStatus = NavMeshStatus(),
    val linksets: List<PathfindingLinkset> = emptyList(),
    val terrainWalkability: PathfindingWalkability = PathfindingWalkability(),
    val characters: List<PathfindingCharacter> = emptyList(),
    val loading: Boolean = false,
    val rebaking: Boolean = false,
    /** Non-UI diagnostic error message; UI surfaces must localize [lastErrorReason] instead. */
    val lastError: String? = null,
    val lastErrorReason: PathfindingError? = null,
    val loaded: Boolean = false,
)
