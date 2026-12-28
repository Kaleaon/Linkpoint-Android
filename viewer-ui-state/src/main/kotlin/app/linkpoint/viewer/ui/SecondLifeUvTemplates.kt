package app.linkpoint.viewer.ui

import app.linkpoint.core.scene.AvatarTextureSlots

/**
 * Toggleable Second Life classic avatar UV wireframe guide channels for Bakes on Mesh alignment.
 */
enum class SecondLifeUvOverlay {
    NONE,
    HEAD,
    UPPER,
    LOWER,
    ;

    companion object {
        /** Map a Second Life `ETextureIndex` baked slot to its matching classic UV wireframe guide. */
        fun fromBakedSlot(bakedSlot: Int?): SecondLifeUvOverlay = when (bakedSlot) {
            AvatarTextureSlots.HEAD_BAKED -> HEAD
            AvatarTextureSlots.UPPER_BAKED -> UPPER
            AvatarTextureSlots.LOWER_BAKED -> LOWER
            else -> NONE
        }
    }
}

/** Normalized `[0..1]` UV point (`u` left-to-right, `v` top-to-bottom in canvas coordinates). */
data class UvPoint(
    val u: Float,
    val v: Float,
)

/** One wireframe guide polyline (open or closed) in normalized `[0..1]` UV space. */
data class UvWireframePolyline(
    val points: List<UvPoint>,
    val closed: Boolean = false,
)

/**
 * Pure, non-destructive Second Life classic avatar UV wireframe guide templates for Head, Upper
 * Body, and Lower Body BoM channels. Drawn only as a canvas HUD overlay and never baked into
 * exported texture pixels.
 */
object SecondLifeUvTemplates {

    fun polylinesFor(overlay: SecondLifeUvOverlay): List<UvWireframePolyline> = when (overlay) {
        SecondLifeUvOverlay.NONE -> emptyList()
        SecondLifeUvOverlay.HEAD -> HEAD_POLYLINES
        SecondLifeUvOverlay.UPPER -> UPPER_POLYLINES
        SecondLifeUvOverlay.LOWER -> LOWER_POLYLINES
    }

    private fun poly(closed: Boolean, vararg coords: Float): UvWireframePolyline {
        require(coords.size >= 4 && coords.size % 2 == 0) { "UV polyline requires at least 2 (u, v) pairs" }
        val pts = ArrayList<UvPoint>(coords.size / 2)
        var i = 0
        while (i < coords.size) {
            val _ = pts.add(UvPoint(coords[i], coords[i + 1]))
            i += 2
        }
        return UvWireframePolyline(pts, closed = closed)
    }

    /**
     * Classic Second Life Head UV layout:
     * - Center face region (forehead, brow, eyes, nose bridge, lips, chin)
     * - Left & right cheek/ear/jawline seams
     * - Upper scalp/cranium & lower neck seam guides
     */
    private val HEAD_POLYLINES: List<UvWireframePolyline> = listOf(
        // Outer head/scalp UV boundary
        poly(true, 0.10f, 0.14f, 0.30f, 0.06f, 0.70f, 0.06f, 0.90f, 0.14f, 0.92f, 0.50f, 0.80f, 0.84f, 0.50f, 0.94f, 0.20f, 0.84f, 0.08f, 0.50f),
        // Face oval
        poly(true, 0.30f, 0.26f, 0.50f, 0.20f, 0.70f, 0.26f, 0.74f, 0.52f, 0.66f, 0.74f, 0.50f, 0.82f, 0.34f, 0.74f, 0.26f, 0.52f),
        // Center symmetry axis
        poly(false, 0.50f, 0.06f, 0.50f, 0.94f),
        // Brow line
        poly(false, 0.28f, 0.38f, 0.44f, 0.36f, 0.50f, 0.38f, 0.56f, 0.36f, 0.72f, 0.38f),
        // Left eye socket
        poly(true, 0.31f, 0.45f, 0.37f, 0.42f, 0.44f, 0.45f, 0.37f, 0.48f),
        // Right eye socket
        poly(true, 0.56f, 0.45f, 0.63f, 0.42f, 0.69f, 0.45f, 0.63f, 0.48f),
        // Nose bridge & nostrils
        poly(false, 0.48f, 0.44f, 0.46f, 0.57f, 0.50f, 0.59f, 0.54f, 0.57f, 0.52f, 0.44f),
        // Lips / mouth contour
        poly(true, 0.39f, 0.67f, 0.46f, 0.64f, 0.50f, 0.66f, 0.54f, 0.64f, 0.61f, 0.67f, 0.54f, 0.71f, 0.46f, 0.71f),
        // Left & right ear guides
        poly(true, 0.14f, 0.44f, 0.21f, 0.42f, 0.22f, 0.58f, 0.15f, 0.56f),
        poly(true, 0.79f, 0.42f, 0.86f, 0.44f, 0.85f, 0.56f, 0.78f, 0.58f),
        // Neck seam
        poly(false, 0.24f, 0.86f, 0.50f, 0.90f, 0.76f, 0.86f),
    )

    /**
     * Classic Second Life Upper Body UV layout (top-down canvas coordinates, `v = 1.0 - v_gl`):
     * - Upper arm / forearm & hand UV islands along top half (`v = 0.02..0.42`)
     * - Front torso (bottom-left) and Back torso (bottom-right) (`v = 0.46..0.96`)
     * - Neckline, chest/shoulder-blade seams, waist seam
     */
    private val UPPER_POLYLINES: List<UvWireframePolyline> = listOf(
        // Arm / sleeve UV island (upper-left)
        poly(true, 0.04f, 0.02f, 0.60f, 0.02f, 0.60f, 0.42f, 0.04f, 0.42f),
        // Elbow & wrist seams on arm
        poly(false, 0.28f, 0.02f, 0.28f, 0.42f),
        poly(false, 0.48f, 0.02f, 0.48f, 0.42f),
        // Hand UV island (upper-right)
        poly(true, 0.64f, 0.02f, 0.96f, 0.02f, 0.96f, 0.42f, 0.64f, 0.42f),
        poly(false, 0.80f, 0.02f, 0.80f, 0.42f),
        // Front torso island (lower-left quadrant)
        poly(true, 0.06f, 0.46f, 0.46f, 0.46f, 0.48f, 0.96f, 0.04f, 0.96f),
        // Front torso centerline & bust/chest guide
        poly(false, 0.26f, 0.46f, 0.26f, 0.96f),
        poly(false, 0.06f, 0.66f, 0.46f, 0.66f),
        // Front neckline
        poly(false, 0.18f, 0.46f, 0.26f, 0.54f, 0.34f, 0.46f),
        // Back torso island (lower-right quadrant)
        poly(true, 0.54f, 0.46f, 0.94f, 0.46f, 0.96f, 0.96f, 0.52f, 0.96f),
        // Back torso centerline & shoulder blade guide
        poly(false, 0.74f, 0.46f, 0.74f, 0.96f),
        poly(false, 0.54f, 0.64f, 0.94f, 0.64f),
        // Back neckline
        poly(false, 0.66f, 0.46f, 0.74f, 0.51f, 0.82f, 0.46f),
    )

    /**
     * Classic Second Life Lower Body UV layout:
     * - Front pelvis & legs (left half), Back pelvis & legs (right half)
     * - Waist, hip, knee, and ankle seams
     * - Foot UV islands along bottom edge
     */
    private val LOWER_POLYLINES: List<UvWireframePolyline> = listOf(
        // Front lower body / legs island (left half)
        poly(true, 0.06f, 0.08f, 0.46f, 0.08f, 0.46f, 0.78f, 0.06f, 0.78f),
        // Front center leg split
        poly(false, 0.26f, 0.24f, 0.26f, 0.78f),
        // Front hip & knee seams
        poly(false, 0.06f, 0.24f, 0.46f, 0.24f),
        poly(false, 0.06f, 0.52f, 0.46f, 0.52f),
        // Back lower body / legs island (right half)
        poly(true, 0.54f, 0.08f, 0.94f, 0.08f, 0.94f, 0.78f, 0.54f, 0.78f),
        // Back center leg split
        poly(false, 0.74f, 0.24f, 0.74f, 0.78f),
        // Back hip & knee seams
        poly(false, 0.54f, 0.24f, 0.94f, 0.24f),
        poly(false, 0.54f, 0.52f, 0.94f, 0.52f),
        // Left & right foot UV islands
        poly(true, 0.08f, 0.82f, 0.44f, 0.82f, 0.44f, 0.99f, 0.08f, 0.99f),
        poly(true, 0.56f, 0.82f, 0.92f, 0.82f, 0.92f, 0.99f, 0.56f, 0.99f),
    )
}
