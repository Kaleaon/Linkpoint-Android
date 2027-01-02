package app.linkpoint.core.scene

/**
 * The offscreen GPU render passes coordinated by [OffscreenPassBudgetArbiter] within a single
 * frame's command buffer.
 */
enum class OffscreenPassKind(
    /** Visual urgency band: 0 = camera-coupled, 1 = projector passes, 2 = amortized background / optional post-FX. */
    val urgencyBand: Int,
) {
    SUN_SHADOW(urgencyBand = 0),
    WATER_REFRACTION(urgencyBand = 0),
    PLANAR_MIRROR(urgencyBand = 0),
    WATER_PLANAR_REFLECTION(urgencyBand = 0),
    SCENE_DEPTH(urgencyBand = 0),
    PROJECTOR_SHADOW(urgencyBand = 1),
    PROJECTOR_GOBO_ATLAS(urgencyBand = 1),
    LOCAL_PROBE(urgencyBand = 2),
    SKY_GGX_PREFILTER(urgencyBand = 2),
    GOD_RAYS(urgencyBand = 2),
}

/**
 * Pure-Kotlin budget tier mirroring `AdaptiveFrameGovernor.BudgetTier` without coupling `:core`
 * to Android/world classes.
 */
enum class OffscreenPassBudgetTier {
    FULL,
    BALANCED,
    CONSERVE,
}

/**
 * Candidate offscreen pass submitted to [OffscreenPassBudgetArbiter.planFrame] for the current frame.
 */
data class OffscreenPassRequest(
    val pass: OffscreenPassKind,
    val eligible: Boolean,
    val costUnits: Int = FilamentRenderPolicy.OFFSCREEN_PASS_SINGLE_VIEW_COST,
    val missingOrInvalidTarget: Boolean = false,
    val isOptional: Boolean = true,
)

/**
 * Arbitrated per-frame offscreen pass execution plan produced by [OffscreenPassBudgetArbiter].
 */
data class OffscreenPassFramePlan(
    val budgetCapUnits: Int,
    val usedCostUnits: Int,
    val executedPasses: Set<OffscreenPassKind>,
    val deferredPasses: Set<OffscreenPassKind>,
    val starvedPromotedPasses: Set<OffscreenPassKind> = emptySet(),
) {
    /** True when [pass] was granted budget to execute on this frame. */
    fun shouldExecute(pass: OffscreenPassKind): Boolean = pass in executedPasses

    /** True when [pass] was eligible on this frame but deferred to a subsequent frame. */
    fun isDeferred(pass: OffscreenPassKind): Boolean = pass in deferredPasses
}

/**
 * Pure-Kotlin per-frame offscreen pass budget arbiter coordinating offscreen passes across
 * Filament and GLES: sun shadows, sky GGX prefilter, projector shadows, projector gobo atlas
 * compositing, water refraction, planar mirrors, water planar reflections, scene depth, local
 * reflection probe capture/prefilter, and half-resolution crepuscular god rays.
 *
 * Guarantees:
 * - Bounds total offscreen pass cost per frame to the tier-scaled cap (with a single-pass floor
 *   when `budgetCapUnits >= 1` so 2-unit passes never deadlock under `BALANCED`).
 * - Orders eligible passes by visual urgency: starved promotions -> missing/invalid targets ->
 *   camera-coupled passes -> projector shadows -> amortized background passes, with deferral-age
 *   fairness within each urgency band.
 * - Tracks consecutive deferred frames per pass and promotes any pass that reaches its starvation
 *   ceiling to top priority so background passes always converge under continuous camera motion.
 */
class OffscreenPassBudgetArbiter(
    private val starvationCeilings: Map<OffscreenPassKind, Int> = emptyMap(),
) {
    private val consecutiveDeferred = IntArray(OffscreenPassKind.entries.size)

    /** Current consecutive deferred frame count for [pass]. */
    fun consecutiveDeferredFrames(pass: OffscreenPassKind): Int = consecutiveDeferred[pass.ordinal]

    /** Configured starvation promotion ceiling (frames) for [pass]. */
    fun starvationCeilingFor(pass: OffscreenPassKind): Int = (starvationCeilings[pass] ?: FilamentRenderPolicy.defaultOffscreenPassStarvationCeiling(pass))
        .coerceAtLeast(1)

    /** Reset all per-pass deferral counters (e.g. on surface/world reset). */
    fun reset() {
        consecutiveDeferred.fill(0)
    }

    /**
     * Arbitrate [requests] for a single frame under [budgetCapUnits] and update internal
     * consecutive-deferral counters.
     */
    fun planFrame(
        budgetCapUnits: Int,
        requests: List<OffscreenPassRequest>,
    ): OffscreenPassFramePlan {
        val safeCap = budgetCapUnits.coerceAtLeast(0)
        val byPass = arrayOfNulls<OffscreenPassRequest>(OffscreenPassKind.entries.size)
        for (i in requests.indices) {
            val req = requests[i]
            byPass[req.pass.ordinal] = req
        }

        val eligible = ArrayList<OffscreenPassRequest>(OffscreenPassKind.entries.size)
        val starvedSet = LinkedHashSet<OffscreenPassKind>()
        for (pass in OffscreenPassKind.entries) {
            val req = byPass[pass.ordinal]
            if (req == null || !req.eligible) {
                consecutiveDeferred[pass.ordinal] = 0
                continue
            }
            eligible.add(req)
            if (consecutiveDeferred[pass.ordinal] >= starvationCeilingFor(pass)) {
                starvedSet.add(pass)
            }
        }

        if (eligible.isEmpty()) {
            return OffscreenPassFramePlan(
                budgetCapUnits = safeCap,
                usedCostUnits = 0,
                executedPasses = emptySet(),
                deferredPasses = emptySet(),
                starvedPromotedPasses = emptySet(),
            )
        }

        eligible.sortWith { a, b -> compareCandidates(a, b, starvedSet) }

        val executed = LinkedHashSet<OffscreenPassKind>()
        val deferred = LinkedHashSet<OffscreenPassKind>()
        var usedCost = 0

        if (safeCap == 0) {
            for (i in eligible.indices) {
                val req = eligible[i]
                val cost = req.costUnits.coerceAtLeast(1)
                if (!req.isOptional && executed.isEmpty()) {
                    executed.add(req.pass)
                    usedCost += cost
                } else {
                    deferred.add(req.pass)
                }
            }
        } else {
            for (i in eligible.indices) {
                val req = eligible[i]
                val cost = req.costUnits.coerceAtLeast(1)
                val starvedSinglePassFloor = executed.isEmpty() && req.pass in starvedSet
                if (usedCost + cost <= safeCap || starvedSinglePassFloor) {
                    executed.add(req.pass)
                    usedCost += cost
                } else {
                    deferred.add(req.pass)
                }
            }
            // Single-pass floor: when budgetCap >= 1 and no eligible pass fit within safeCap
            // (e.g. only 2-unit passes are eligible under a 1-unit BALANCED cap), execute the
            // highest-priority pass so multi-view passes never deadlock.
            if (executed.isEmpty() && eligible.isNotEmpty()) {
                val top = eligible[0]
                executed.add(top.pass)
                deferred.remove(top.pass)
                usedCost += top.costUnits.coerceAtLeast(1)
            }
        }

        for (pass in executed) {
            consecutiveDeferred[pass.ordinal] = 0
        }
        for (pass in deferred) {
            consecutiveDeferred[pass.ordinal]++
        }

        return OffscreenPassFramePlan(
            budgetCapUnits = safeCap,
            usedCostUnits = usedCost,
            executedPasses = executed,
            deferredPasses = deferred,
            starvedPromotedPasses = starvedSet,
        )
    }

    private fun compareCandidates(
        a: OffscreenPassRequest,
        b: OffscreenPassRequest,
        starvedSet: Set<OffscreenPassKind>,
    ): Int {
        val aStarved = a.pass in starvedSet
        val bStarved = b.pass in starvedSet
        if (aStarved != bStarved) return if (aStarved) -1 else 1
        if (aStarved && bStarved) {
            val aExcess = consecutiveDeferred[a.pass.ordinal] - starvationCeilingFor(a.pass)
            val bExcess = consecutiveDeferred[b.pass.ordinal] - starvationCeilingFor(b.pass)
            if (aExcess != bExcess) return bExcess.compareTo(aExcess)
            val aDef = consecutiveDeferred[a.pass.ordinal]
            val bDef = consecutiveDeferred[b.pass.ordinal]
            if (aDef != bDef) return bDef.compareTo(aDef)
        }
        if (a.missingOrInvalidTarget != b.missingOrInvalidTarget) {
            return if (a.missingOrInvalidTarget) -1 else 1
        }
        if (a.pass.urgencyBand != b.pass.urgencyBand) {
            return a.pass.urgencyBand.compareTo(b.pass.urgencyBand)
        }
        val aDef = consecutiveDeferred[a.pass.ordinal]
        val bDef = consecutiveDeferred[b.pass.ordinal]
        if (aDef != bDef) return bDef.compareTo(aDef)
        return a.pass.ordinal.compareTo(b.pass.ordinal)
    }
}
