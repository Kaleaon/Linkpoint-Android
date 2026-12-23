package app.linkpoint.viewer.world

import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Durable user-pinned 3D HUD button tap shortcut.
 *
 * Anchors to a worn HUD root via [HudStableKey.AttachItem] or [HudStableKey.ObjectUuid] so it
 * survives teleports and region crossings when simulator `localId` values change. Within the
 * linkset, replay resolves the target child prim by [childFullId] first, then [childName], then
 * nearest linkset-relative transform ([relativePosition], [relativeRotation]), and dispatches
 * standard Second Life `beginTouchObject` / `endTouchObject` surface coordinates.
 */
data class HudTapMacro(
    val id: String,
    val label: String,
    val hudKey: HudStableKey,
    val hudLabel: String,
    val childFullId: UUID? = null,
    val childName: String? = null,
    val relativePosition: Vec3 = Vec3.ZERO,
    val relativeRotation: Quat = Quat.IDENTITY,
    val faceIndex: Int = 0,
    val hitPosition: Vec3 = Vec3.ZERO,
    val uv: Vec3 = Vec3.ZERO,
    val st: Vec3 = Vec3.ZERO,
    val normal: Vec3 = Vec3.ZERO,
    val binormal: Vec3 = Vec3.ZERO,
    val pinned: Boolean = true,
) {
    val isDurable: Boolean
        get() = hudKey.isDurable && id.isNotBlank() && label.isNotBlank()
}

/** Result of resolving a [HudTapMacro] against the currently worn HUD linksets and RLVa guards. */
sealed interface HudTapMacroResolution {
    data class Resolved(
        val rootLocalId: Long,
        val rootFullId: UUID?,
        val targetLocalId: Long,
        val faceIndex: Int,
        val hitPosition: Vec3,
        val uv: Vec3,
        val st: Vec3,
        val normal: Vec3,
        val binormal: Vec3,
        val matchStrategy: MatchStrategy,
    ) : HudTapMacroResolution

    data class BlockedByRlva(val hudHidden: Boolean) : HudTapMacroResolution

    data class HudNotWorn(val hudLabel: String) : HudTapMacroResolution

    data class ChildPrimNotFound(val macroLabel: String) : HudTapMacroResolution

    enum class MatchStrategy {
        CHILD_FULL_ID,
        CHILD_NAME,
        RELATIVE_TRANSFORM,
    }
}

/**
 * Pure-Kotlin cross-region resolver and capture helper for [HudTapMacro].
 */
object HudTapMacroResolver {
    private val ZERO_UUID = UUID(0L, 0L)

    /** Maximum Euclidean distance (in HUD-space meters) allowed for transform fallback matching. */
    const val DEFAULT_TRANSFORM_MATCH_TOLERANCE_M: Float = 0.25f

    /**
     * Captures a durable [HudTapMacro] from a committed [HudPickHit] against [scene].
     * Returns `null` if the HUD root lacks a durable [HudStableKey] (`AttachItem` or `ObjectUuid`).
     */
    fun captureFromHit(
        hit: HudPickHit,
        scene: SceneStore,
        knownName: (UUID) -> String?,
        label: String,
        id: String = UUID.randomUUID().toString(),
        fallbackHudOption: HudOption? = null,
    ): HudTapMacro? {
        val root = scene.get(hit.hudRootId)
        val identity = WornHudIdentity(
            localId = hit.hudRootId,
            attachItemId = root?.attachItemId ?: fallbackHudOption?.attachItemId,
            fullId = root?.fullId ?: fallbackHudOption?.fullId,
        )
        val stableKey = identity.stableKey()
        if (!stableKey.isDurable) return null

        val target = scene.get(hit.pick.localId)
        val rel = if (root != null && target != null) {
            scene.relativeTransform(target, root)
        } else {
            null
        }
        val childFullId = target?.fullId?.takeIf { it != ZERO_UUID }
        val childName = childFullId?.let(knownName)?.trim()?.takeIf { it.isNotEmpty() }
        val hudLabel = root?.fullId?.let(knownName)?.trim()?.takeIf { it.isNotEmpty() }
            ?: fallbackHudOption?.label?.trim()?.takeIf { it.isNotEmpty() }
            ?: "HUD · ${hit.point.name}"
        val cleanLabel = label.trim().take(64).ifEmpty {
            childName ?: hudLabel
        }
        return HudTapMacro(
            id = id.trim().ifEmpty { UUID.randomUUID().toString() },
            label = cleanLabel,
            hudKey = stableKey,
            hudLabel = hudLabel.take(64),
            childFullId = childFullId,
            childName = childName?.take(64),
            relativePosition = rel?.first ?: Vec3.ZERO,
            relativeRotation = rel?.second ?: Quat.IDENTITY,
            faceIndex = hit.pick.faceIndex,
            hitPosition = hit.position,
            uv = hit.pick.uv,
            st = hit.pick.st,
            normal = hit.pick.normal,
            binormal = hit.pick.binormal,
            pinned = true,
        )
    }

    /**
     * Resolves [macro] to a live worn HUD prim in [scene] while enforcing [canShowHud] and
     * [canTouchHud] RLVa guards.
     *
     * Resolution priority within the matched linkset:
     * 1. Exact child prim `fullId` match ([HudTapMacroResolution.MatchStrategy.CHILD_FULL_ID]).
     * 2. Exact child prim name match ([HudTapMacroResolution.MatchStrategy.CHILD_NAME]), tie-broken
     *    by nearest linkset-relative position.
     * 3. Nearest linkset-relative transform within [transformToleranceMeters]
     *    ([HudTapMacroResolution.MatchStrategy.RELATIVE_TRANSFORM]).
     */
    fun resolve(
        macro: HudTapMacro,
        scene: SceneStore,
        ownLocalId: Long,
        knownName: (UUID) -> String?,
        canShowHud: () -> Boolean,
        canTouchHud: (UUID?) -> Boolean,
        transformToleranceMeters: Float = DEFAULT_TRANSFORM_MATCH_TOLERANCE_M,
    ): HudTapMacroResolution {
        if (!canShowHud()) {
            return HudTapMacroResolution.BlockedByRlva(hudHidden = true)
        }
        val wornRoots = scene.wornHudCandidates(ownLocalId)
        val root = wornRoots.firstOrNull { candidate -> matchesHudKey(candidate, macro.hudKey) }
            ?: return HudTapMacroResolution.HudNotWorn(macro.hudLabel)

        if (!canTouchHud(root.fullId)) {
            return HudTapMacroResolution.BlockedByRlva(hudHidden = false)
        }

        val membersWithTransform = scene.members(root).mapNotNull { member ->
            val rel = scene.relativeTransform(member, root) ?: return@mapNotNull null
            Triple(member, rel.first, rel.second)
        }
        if (membersWithTransform.isEmpty()) {
            return HudTapMacroResolution.ChildPrimNotFound(macro.label)
        }

        // 1. Match by child fullId first.
        val wantedFullId = macro.childFullId?.takeIf { it != ZERO_UUID }
        if (wantedFullId != null) {
            val byFullId = membersWithTransform.firstOrNull { (member, _, _) -> member.fullId == wantedFullId }
            if (byFullId != null) {
                return buildResolved(
                    root = root,
                    target = byFullId.first,
                    macro = macro,
                    strategy = HudTapMacroResolution.MatchStrategy.CHILD_FULL_ID,
                )
            }
        }

        // 2. Fall back to child prim name (tie-broken by nearest linkset-relative position).
        val wantedName = macro.childName?.trim()?.takeIf { it.isNotEmpty() }
        if (wantedName != null) {
            val byName = membersWithTransform
                .filter { (member, _, _) ->
                    val memberName = member.fullId?.let(knownName)?.trim()
                    memberName != null && memberName.equals(wantedName, ignoreCase = true)
                }
                .minByOrNull { (_, pos, rot) -> transformDistanceScore(pos, rot, macro.relativePosition, macro.relativeRotation) }
            if (byName != null) {
                return buildResolved(
                    root = root,
                    target = byName.first,
                    macro = macro,
                    strategy = HudTapMacroResolution.MatchStrategy.CHILD_NAME,
                )
            }
        }

        // 3. Fall back to nearest linkset-relative transform within tolerance.
        val safeTolerance = transformToleranceMeters.coerceAtLeast(0.001f)
        val bestByTransform = membersWithTransform
            .map { entry ->
                val posDist = positionDistance(entry.second, macro.relativePosition)
                val score = transformDistanceScore(entry.second, entry.third, macro.relativePosition, macro.relativeRotation)
                Triple(entry.first, posDist, score)
            }
            .filter { (_, posDist, _) -> posDist <= safeTolerance }
            .minByOrNull { (_, _, score) -> score }

        if (bestByTransform != null) {
            return buildResolved(
                root = root,
                target = bestByTransform.first,
                macro = macro,
                strategy = HudTapMacroResolution.MatchStrategy.RELATIVE_TRANSFORM,
            )
        }

        return HudTapMacroResolution.ChildPrimNotFound(macro.label)
    }

    private fun matchesHudKey(candidate: SimObject, key: HudStableKey): Boolean = when (key) {
        is HudStableKey.AttachItem ->
            candidate.attachItemId != null &&
                candidate.attachItemId != ZERO_UUID &&
                candidate.attachItemId == key.attachItemId

        is HudStableKey.ObjectUuid ->
            candidate.fullId != null &&
                candidate.fullId != ZERO_UUID &&
                candidate.fullId == key.fullId

        is HudStableKey.Local -> candidate.localId == key.localId
    }

    private fun buildResolved(
        root: SimObject,
        target: SimObject,
        macro: HudTapMacro,
        strategy: HudTapMacroResolution.MatchStrategy,
    ): HudTapMacroResolution.Resolved = HudTapMacroResolution.Resolved(
        rootLocalId = root.localId,
        rootFullId = root.fullId,
        targetLocalId = target.localId,
        faceIndex = macro.faceIndex,
        hitPosition = macro.hitPosition,
        uv = macro.uv,
        st = macro.st,
        normal = macro.normal,
        binormal = macro.binormal,
        matchStrategy = strategy,
    )

    private fun positionDistance(a: Vec3, b: Vec3): Float {
        val dx = a.x - b.x
        val dy = a.y - b.y
        val dz = a.z - b.z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    private fun transformDistanceScore(
        posA: Vec3,
        rotA: Quat,
        posB: Vec3,
        rotB: Quat,
    ): Float {
        val posDist = positionDistance(posA, posB)
        val dot = abs(rotA.x * rotB.x + rotA.y * rotB.y + rotA.z * rotB.z + rotA.w * rotB.w).coerceIn(0f, 1f)
        val rotPenalty = (1f - dot) * 0.05f
        return posDist + rotPenalty
    }
}
