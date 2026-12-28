package app.linkpoint.core.model

import app.linkpoint.core.scene.AttachmentPoint
import java.util.UUID

/** High-level body or HUD region grouping for Second Life's 55 positive attachment points (`1..55`). */
enum class AttachmentBodyRegion {
    HEAD,
    TORSO,
    ARMS_AND_HANDS,
    LEGS_AND_FEET,
    EXTRA,
    HUD,
    ;

    companion object {
        private val TORSO_IDS: Set<Int> = setOf(1, 3, 4, 9, 10, 28, 29, 30, 39, 53)
        private val ARMS_AND_HANDS_IDS: Set<Int> = setOf(5, 6, 18, 19, 20, 21, 41, 42)
        private val LEGS_AND_FEET_IDS: Set<Int> = setOf(7, 8, 22, 23, 24, 25, 26, 27, 54, 55)
        private val EXTRA_IDS: Set<Int> = setOf(40, 43, 44, 45, 46)

        /** Ordered body regions shown in the Currently Worn Slots view (excludes [HUD], rendered in its own 3x3 grid). */
        val BODY_REGIONS: List<AttachmentBodyRegion> = listOf(
            HEAD,
            TORSO,
            ARMS_AND_HANDS,
            LEGS_AND_FEET,
            EXTRA,
        )

        /** Map a positive Second Life attachment point ID (`1..55`) to its [AttachmentBodyRegion]. */
        fun forPointId(pointId: Int): AttachmentBodyRegion = when {
            AttachmentPoint.isHud(pointId) -> HUD
            pointId in AttachmentPoint.HEAD_REGION_IDS -> HEAD
            pointId in TORSO_IDS -> TORSO
            pointId in ARMS_AND_HANDS_IDS -> ARMS_AND_HANDS
            pointId in LEGS_AND_FEET_IDS -> LEGS_AND_FEET
            pointId in EXTRA_IDS -> EXTRA
            else -> EXTRA
        }
    }
}

/** A single worn attachment item occupying an attachment point in [AttachmentOccupancySnapshot]. */
data class OccupiedAttachmentEntry(
    val itemId: UUID,
    val name: String,
    val localId: Long? = null,
    val isTemporary: Boolean = false,
)

/** Live occupancy state for one of the 55 positive Second Life attachment points (`1..55`). */
data class AttachmentSlotOccupancy(
    val pointId: Int,
    val pointName: String,
    val isHud: Boolean,
    val region: AttachmentBodyRegion,
    val items: List<OccupiedAttachmentEntry>,
) {
    val count: Int get() = items.size
    val isOccupied: Boolean get() = items.isNotEmpty()
    val isStacked: Boolean get() = items.size > 1
}

/**
 * Read-only point-in-time snapshot of local avatar attachment occupancy across all 55 positive
 * attachment points (47 body + 8 HUD), plus any worn attachments whose point is not yet known.
 */
data class AttachmentOccupancySnapshot(
    val totalWorn: Int,
    val maxAttachments: Int = MAX_ATTACHMENTS,
    val slots: List<AttachmentSlotOccupancy>,
    val unknownPointItems: List<OccupiedAttachmentEntry> = emptyList(),
) {
    val slotsByPointId: Map<Int, AttachmentSlotOccupancy> = slots.associateBy { it.pointId }
    val hudSlots: List<AttachmentSlotOccupancy> = slots.filter { it.isHud }
    val bodySlots: List<AttachmentSlotOccupancy> = slots.filter { !it.isHud }
    val usedHudAnchorCount: Int = hudSlots.count { it.isOccupied }
    val remainingCapacity: Int get() = (maxAttachments - totalWorn).coerceAtLeast(0)
    val isAtCap: Boolean get() = totalWorn >= maxAttachments
    val isWarning: Boolean get() = totalWorn in WARNING_THRESHOLD until maxAttachments

    /** Return all body slots belonging to [region], preserving canonical point order. */
    fun slotsForRegion(region: AttachmentBodyRegion): List<AttachmentSlotOccupancy> = slots.filter { it.region == region }

    companion object {
        /** Second Life's hard per-avatar attachment limit (body + HUD combined). */
        const val MAX_ATTACHMENTS: Int = 38

        /** Threshold at which the UI meter transitions from normal to amber warning state. */
        const val WARNING_THRESHOLD: Int = 34

        val EMPTY: AttachmentOccupancySnapshot = AttachmentOccupancySnapshot(
            totalWorn = 0,
            maxAttachments = MAX_ATTACHMENTS,
            slots = AttachmentPoint.ALL.map { pt ->
                AttachmentSlotOccupancy(
                    pointId = pt.id,
                    pointName = AttachmentPoints.nameOf(pt.id),
                    isHud = pt.isHud,
                    region = AttachmentBodyRegion.forPointId(pt.id),
                    items = emptyList(),
                )
            },
            unknownPointItems = emptyList(),
        )
    }
}

/**
 * Preflight conflict and 38-item attachment cap preview computed before transmitting
 * `RezSingleAttachmentFromInv`.
 */
data class AttachConflictPreview(
    val item: InventoryItem,
    val resolvedTargetId: UUID,
    val targetPointId: Int,
    val targetPointName: String?,
    val add: Boolean,
    val currentWornCount: Int,
    val maxAttachments: Int = AttachmentOccupancySnapshot.MAX_ATTACHMENTS,
    val projectedWornCount: Int,
    val alreadyWorn: Boolean,
    val displacedItems: List<OccupiedAttachmentEntry>,
    val exceedsAttachmentCap: Boolean,
) {
    /** True when a Replace action would displace one or more currently worn items on [targetPointId]. */
    val hasReplacementConflict: Boolean get() = !add && displacedItems.isNotEmpty()

    /** True when the UI should open the Conflict Resolver sheet before transmitting the attach packet. */
    val requiresResolution: Boolean get() = exceedsAttachmentCap || hasReplacementConflict

    /** True when stacking (Add) instead of replacing stays within [maxAttachments]. */
    val canStackWithinCap: Boolean get() = alreadyWorn || currentWornCount < maxAttachments

    /** Projected total attachment count if the user chooses `Add (Stack)` instead of `Replace`. */
    val stackedProjectedCount: Int get() = if (alreadyWorn) currentWornCount else currentWornCount + 1
}
