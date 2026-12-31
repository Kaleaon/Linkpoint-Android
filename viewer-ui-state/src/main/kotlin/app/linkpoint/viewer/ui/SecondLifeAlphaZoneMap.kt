package app.linkpoint.viewer.ui

import app.linkpoint.core.image.J2kEncodeOptions
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.WearablePermissions
import app.linkpoint.core.scene.WearableSaleInfo
import java.util.UUID
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Orientation of the 2D anatomical body-zone silhouette map. */
enum class AlphaBodyView {
    FRONT,
    BACK,
}

/** Anatomical lateral side for symmetry mirroring. */
enum class AlphaBodySide {
    CENTER,
    LEFT,
    RIGHT,
}

/**
 * All five `WearableType.ALPHA` texture slots registered in [AvatarTextureSlots.WEARABLE_SLOTS].
 *
 * `HEAD`, `UPPER`, and `LOWER` support per-zone UV polygon masking; `EYES` and `HAIR` support
 * full-channel alpha toggles.
 */
enum class AlphaMaskChannel(
    val teIndex: Int,
    val bakedSlot: Int,
    val bakedIndex: Int,
    val isFullChannelOnly: Boolean = false,
) {
    HEAD(
        teIndex = AvatarTextureSlots.HEAD_ALPHA,
        bakedSlot = AvatarTextureSlots.HEAD_BAKED,
        bakedIndex = AvatarTextureSlots.BAKED_HEAD,
    ),
    UPPER(
        teIndex = AvatarTextureSlots.UPPER_ALPHA,
        bakedSlot = AvatarTextureSlots.UPPER_BAKED,
        bakedIndex = AvatarTextureSlots.BAKED_UPPER,
    ),
    LOWER(
        teIndex = AvatarTextureSlots.LOWER_ALPHA,
        bakedSlot = AvatarTextureSlots.LOWER_BAKED,
        bakedIndex = AvatarTextureSlots.BAKED_LOWER,
    ),
    EYES(
        teIndex = AvatarTextureSlots.EYES_ALPHA,
        bakedSlot = AvatarTextureSlots.EYES_BAKED,
        bakedIndex = AvatarTextureSlots.BAKED_EYES,
        isFullChannelOnly = true,
    ),
    HAIR(
        teIndex = AvatarTextureSlots.HAIR_ALPHA,
        bakedSlot = AvatarTextureSlots.HAIR_BAKED,
        bakedIndex = AvatarTextureSlots.BAKED_HAIR,
        isFullChannelOnly = true,
    ),
    ;

    companion object {
        fun fromTeIndex(teIndex: Int): AlphaMaskChannel? = entries.firstOrNull { it.teIndex == teIndex }
    }
}

/**
 * Tappable anatomical body zones mapped to closed normalized UV polygons on `HEAD_ALPHA`,
 * `UPPER_ALPHA`, or `LOWER_ALPHA`.
 */
enum class AlphaBodyZone(
    val channel: AlphaMaskChannel,
    val side: AlphaBodySide,
) {
    HEAD(AlphaMaskChannel.HEAD, AlphaBodySide.CENTER),
    NECK(AlphaMaskChannel.UPPER, AlphaBodySide.CENTER),
    CHEST(AlphaMaskChannel.UPPER, AlphaBodySide.CENTER),
    ABDOMEN(AlphaMaskChannel.UPPER, AlphaBodySide.CENTER),
    BACK(AlphaMaskChannel.UPPER, AlphaBodySide.CENTER),
    PELVIS(AlphaMaskChannel.LOWER, AlphaBodySide.CENTER),
    SHOULDER_L(AlphaMaskChannel.UPPER, AlphaBodySide.LEFT),
    SHOULDER_R(AlphaMaskChannel.UPPER, AlphaBodySide.RIGHT),
    UPPER_ARM_L(AlphaMaskChannel.UPPER, AlphaBodySide.LEFT),
    UPPER_ARM_R(AlphaMaskChannel.UPPER, AlphaBodySide.RIGHT),
    FOREARM_L(AlphaMaskChannel.UPPER, AlphaBodySide.LEFT),
    FOREARM_R(AlphaMaskChannel.UPPER, AlphaBodySide.RIGHT),
    HAND_L(AlphaMaskChannel.UPPER, AlphaBodySide.LEFT),
    HAND_R(AlphaMaskChannel.UPPER, AlphaBodySide.RIGHT),
    THIGH_L(AlphaMaskChannel.LOWER, AlphaBodySide.LEFT),
    THIGH_R(AlphaMaskChannel.LOWER, AlphaBodySide.RIGHT),
    CALF_L(AlphaMaskChannel.LOWER, AlphaBodySide.LEFT),
    CALF_R(AlphaMaskChannel.LOWER, AlphaBodySide.RIGHT),
    FOOT_L(AlphaMaskChannel.LOWER, AlphaBodySide.LEFT),
    FOOT_R(AlphaMaskChannel.LOWER, AlphaBodySide.RIGHT),
    ;

    /** Opposite lateral partner when `Mirror L/R` symmetry is enabled, or `null` for center zones. */
    val mirrorPartner: AlphaBodyZone?
        get() = when (this) {
            SHOULDER_L -> SHOULDER_R
            SHOULDER_R -> SHOULDER_L
            UPPER_ARM_L -> UPPER_ARM_R
            UPPER_ARM_R -> UPPER_ARM_L
            FOREARM_L -> FOREARM_R
            FOREARM_R -> FOREARM_L
            HAND_L -> HAND_R
            HAND_R -> HAND_L
            THIGH_L -> THIGH_R
            THIGH_R -> THIGH_L
            CALF_L -> CALF_R
            CALF_R -> CALF_L
            FOOT_L -> FOOT_R
            FOOT_R -> FOOT_L
            HEAD, NECK, CHEST, ABDOMEN, BACK, PELVIS -> null
        }
}

/** One-tap quick presets for common mesh clothing / footwear / glove cutouts. */
enum class AlphaQuickPreset {
    HIDE_FEET,
    HIDE_LEGS,
    HIDE_TORSO,
    HIDE_ARMS,
    CLEAR_ALL,
}

/** Closed polygon in normalized `[0..1]` UV or body-map coordinates (`>= 3` vertices). */
data class UvPolygon(
    val points: List<UvPoint>,
) {
    init {
        require(points.size >= 3) { "UvPolygon requires at least 3 points, got ${points.size}" }
    }

    /** Ray-casting point-in-polygon hit test in normalized `[0..1]` space. */
    fun contains(u: Float, v: Float): Boolean {
        if (!u.isFinite() || !v.isFinite()) return false
        var inside = false
        var j = points.lastIndex
        for (i in points.indices) {
            val xi = points[i].u
            val yi = points[i].v
            val xj = points[j].u
            val yj = points[j].v
            val intersects = ((yi > v) != (yj > v)) &&
                (u < (xj - xi) * (v - yi) / (yj - yi) + xi)
            if (intersects) {
                inside = !inside
            }
            j = i
        }
        return inside
    }
}

/** A tappable 2D silhouette zone polygon in normalized `[0..1]` viewport coordinates (`260x460` aspect). */
data class BodyMapSilhouettePolygon(
    val zone: AlphaBodyZone,
    val view: AlphaBodyView,
    val polygon: UvPolygon,
)

/**
 * Anatomical body-zone UV polygon registry aligned with [SecondLifeUvTemplates] (`HEAD`, `UPPER`,
 * and `LOWER` classic avatar UV layouts) plus 2D Front/Back silhouette polygons for touch hit testing.
 */
object SecondLifeAlphaZoneMap {

    /** Aspect ratio (`width / height`) of the canonical 2D body silhouette (`260 / 460`). */
    const val SILHOUETTE_ASPECT_RATIO: Float = 260f / 460f

    private fun uvPoly(vararg coords: Float): UvPolygon {
        require(coords.size >= 6 && coords.size % 2 == 0) { "UvPolygon requires at least 3 (u, v) pairs" }
        val pts = ArrayList<UvPoint>(coords.size / 2)
        var i = 0
        while (i < coords.size) {
            val _ = pts.add(UvPoint(coords[i], coords[i + 1]))
            i += 2
        }
        return UvPolygon(pts)
    }

    private fun svgPoly(vararg coords: Float): UvPolygon {
        require(coords.size >= 6 && coords.size % 2 == 0) { "SVG polygon requires at least 3 (x, y) pairs" }
        val pts = ArrayList<UvPoint>(coords.size / 2)
        var i = 0
        while (i < coords.size) {
            val _ = pts.add(UvPoint(coords[i] / 260f, coords[i + 1] / 460f))
            i += 2
        }
        return UvPolygon(pts)
    }

    private fun mirrorSvgX(polygon: UvPolygon): UvPolygon = UvPolygon(
        polygon.points.map { UvPoint(1f - it.u, it.v) },
    )

    /**
     * Closed normalized UV polygons per [AlphaBodyZone] aligned to [SecondLifeUvTemplates] in
     * canonical top-down Second Life UV coordinates (`p.v = 1.0 - v_gl`):
     * - `HEAD_ALPHA`: full head/scalp UV island (`0.04..0.96, 0.04..0.96`).
     * - `UPPER_ALPHA`:
     *   - Arm island: `u = 0.04..0.60, v = 0.01..0.42` (canonical overlapping left/right SL arm
     *     island: `u = 0.04..0.30` upper arm, `0.28..0.60` forearm/wrist)
     *   - Hand island: `u = 0.64..0.96, v = 0.01..0.42` (canonical overlapping left/right SL hand island)
     *   - Front torso island: `u = 0.04..0.48, v = 0.45..0.96`
     *   - Back torso island: `u = 0.52..0.96, v = 0.45..0.96`
     * - `LOWER_ALPHA`:
     *   - Front pelvis/legs island: `u = 0.04..0.48, v = 0.06..0.80`
     *   - Back pelvis/legs island: `u = 0.52..0.96, v = 0.06..0.80`
     *   - Foot islands: Left `0.07..0.45, 0.81..0.995`, Right `0.55..0.93, 0.81..0.995`
     */
    private val UV_POLYGONS_BY_ZONE: Map<AlphaBodyZone, List<UvPolygon>> = mapOf(
        // HEAD_ALPHA
        AlphaBodyZone.HEAD to listOf(
            uvPoly(0.06f, 0.12f, 0.28f, 0.04f, 0.72f, 0.04f, 0.94f, 0.12f, 0.95f, 0.52f, 0.82f, 0.88f, 0.50f, 0.96f, 0.18f, 0.88f, 0.05f, 0.52f),
        ),
        // UPPER_ALPHA
        AlphaBodyZone.NECK to listOf(
            // Front neckline
            uvPoly(0.16f, 0.45f, 0.36f, 0.45f, 0.36f, 0.55f, 0.16f, 0.55f),
            // Back neckline
            uvPoly(0.64f, 0.45f, 0.84f, 0.45f, 0.84f, 0.53f, 0.64f, 0.53f),
        ),
        AlphaBodyZone.SHOULDER_L to listOf(
            // Front left shoulder cap
            uvPoly(0.05f, 0.45f, 0.17f, 0.45f, 0.17f, 0.59f, 0.05f, 0.59f),
            // Back left shoulder cap
            uvPoly(0.83f, 0.45f, 0.95f, 0.45f, 0.95f, 0.59f, 0.83f, 0.59f),
        ),
        AlphaBodyZone.SHOULDER_R to listOf(
            // Front right shoulder cap
            uvPoly(0.35f, 0.45f, 0.47f, 0.45f, 0.47f, 0.59f, 0.35f, 0.59f),
            // Back right shoulder cap
            uvPoly(0.53f, 0.45f, 0.65f, 0.45f, 0.65f, 0.59f, 0.53f, 0.59f),
        ),
        AlphaBodyZone.CHEST to listOf(
            uvPoly(0.06f, 0.55f, 0.46f, 0.55f, 0.47f, 0.73f, 0.05f, 0.73f),
        ),
        AlphaBodyZone.ABDOMEN to listOf(
            uvPoly(0.05f, 0.72f, 0.47f, 0.72f, 0.48f, 0.96f, 0.04f, 0.96f),
        ),
        AlphaBodyZone.BACK to listOf(
            uvPoly(0.53f, 0.53f, 0.95f, 0.53f, 0.96f, 0.96f, 0.52f, 0.96f),
        ),
        AlphaBodyZone.UPPER_ARM_L to listOf(
            uvPoly(0.04f, 0.01f, 0.30f, 0.01f, 0.30f, 0.42f, 0.04f, 0.42f),
        ),
        AlphaBodyZone.UPPER_ARM_R to listOf(
            uvPoly(0.04f, 0.01f, 0.30f, 0.01f, 0.30f, 0.42f, 0.04f, 0.42f),
        ),
        AlphaBodyZone.FOREARM_L to listOf(
            uvPoly(0.28f, 0.01f, 0.60f, 0.01f, 0.60f, 0.42f, 0.28f, 0.42f),
        ),
        AlphaBodyZone.FOREARM_R to listOf(
            uvPoly(0.28f, 0.01f, 0.60f, 0.01f, 0.60f, 0.42f, 0.28f, 0.42f),
        ),
        AlphaBodyZone.HAND_L to listOf(
            uvPoly(0.64f, 0.01f, 0.96f, 0.01f, 0.96f, 0.42f, 0.64f, 0.42f),
        ),
        AlphaBodyZone.HAND_R to listOf(
            uvPoly(0.64f, 0.01f, 0.96f, 0.01f, 0.96f, 0.42f, 0.64f, 0.42f),
        ),
        // LOWER_ALPHA
        AlphaBodyZone.PELVIS to listOf(
            // Front pelvis
            uvPoly(0.05f, 0.07f, 0.47f, 0.07f, 0.47f, 0.25f, 0.05f, 0.25f),
            // Back pelvis
            uvPoly(0.53f, 0.07f, 0.95f, 0.07f, 0.95f, 0.25f, 0.53f, 0.25f),
        ),
        AlphaBodyZone.THIGH_L to listOf(
            // Front left thigh
            uvPoly(0.05f, 0.24f, 0.26f, 0.24f, 0.26f, 0.53f, 0.05f, 0.53f),
            // Back left thigh
            uvPoly(0.74f, 0.24f, 0.95f, 0.24f, 0.95f, 0.53f, 0.74f, 0.53f),
        ),
        AlphaBodyZone.THIGH_R to listOf(
            // Front right thigh
            uvPoly(0.26f, 0.24f, 0.47f, 0.24f, 0.47f, 0.53f, 0.26f, 0.53f),
            // Back right thigh
            uvPoly(0.53f, 0.24f, 0.74f, 0.24f, 0.74f, 0.53f, 0.53f, 0.53f),
        ),
        AlphaBodyZone.CALF_L to listOf(
            // Front left calf
            uvPoly(0.05f, 0.52f, 0.26f, 0.52f, 0.26f, 0.79f, 0.05f, 0.79f),
            // Back left calf
            uvPoly(0.74f, 0.52f, 0.95f, 0.52f, 0.95f, 0.79f, 0.74f, 0.79f),
        ),
        AlphaBodyZone.CALF_R to listOf(
            // Front right calf
            uvPoly(0.26f, 0.52f, 0.47f, 0.52f, 0.47f, 0.79f, 0.26f, 0.79f),
            // Back right calf
            uvPoly(0.53f, 0.52f, 0.74f, 0.52f, 0.74f, 0.79f, 0.53f, 0.79f),
        ),
        // Extend to 0.995 so toe texels at p.v = 0.99 (v_gl = 0.01) are masked across all power-of-two sizes.
        AlphaBodyZone.FOOT_L to listOf(
            uvPoly(0.07f, 0.81f, 0.45f, 0.81f, 0.45f, 0.995f, 0.07f, 0.995f),
        ),
        AlphaBodyZone.FOOT_R to listOf(
            uvPoly(0.55f, 0.81f, 0.93f, 0.81f, 0.93f, 0.995f, 0.55f, 0.995f),
        ),
    )

    private val HEAD_SILHOUETTE = svgPoly(
        130f, 18f, 114f, 22f, 106f, 34f, 106f, 52f, 115f, 67f,
        130f, 72f, 145f, 67f, 154f, 52f, 154f, 34f, 146f, 22f,
    )
    private val NECK_SILHOUETTE = svgPoly(119f, 71f, 141f, 71f, 144f, 88f, 116f, 88f)
    private val SHOULDER_LEFT_SHAPE = svgPoly(116f, 88f, 88f, 94f, 76f, 103f, 72f, 117f, 90f, 122f, 100f, 104f, 116f, 102f)
    private val SHOULDER_RIGHT_SHAPE = mirrorSvgX(SHOULDER_LEFT_SHAPE)
    private val CHEST_SILHOUETTE = svgPoly(116f, 88f, 144f, 88f, 160f, 104f, 164f, 152f, 96f, 152f, 100f, 104f)
    private val ABDOMEN_SILHOUETTE = svgPoly(96f, 152f, 164f, 152f, 159f, 204f, 101f, 204f)
    private val BACK_SILHOUETTE = svgPoly(116f, 88f, 144f, 88f, 160f, 104f, 164f, 152f, 159f, 204f, 101f, 204f, 96f, 152f, 100f, 104f)
    private val PELVIS_SILHOUETTE = svgPoly(101f, 204f, 159f, 204f, 166f, 238f, 136f, 248f, 130f, 244f, 124f, 248f, 94f, 238f)
    private val UPPER_ARM_LEFT_SHAPE = svgPoly(72f, 117f, 90f, 122f, 84f, 176f, 64f, 174f)
    private val UPPER_ARM_RIGHT_SHAPE = mirrorSvgX(UPPER_ARM_LEFT_SHAPE)
    private val FOREARM_LEFT_SHAPE = svgPoly(64f, 174f, 84f, 176f, 76f, 230f, 56f, 226f)
    private val FOREARM_RIGHT_SHAPE = mirrorSvgX(FOREARM_LEFT_SHAPE)
    private val HAND_LEFT_SHAPE = svgPoly(56f, 226f, 76f, 230f, 74f, 254f, 66f, 261f, 56f, 258f, 52f, 244f)
    private val HAND_RIGHT_SHAPE = mirrorSvgX(HAND_LEFT_SHAPE)
    private val THIGH_LEFT_SHAPE = svgPoly(94f, 238f, 124f, 248f, 122f, 326f, 94f, 326f)
    private val THIGH_RIGHT_SHAPE = mirrorSvgX(THIGH_LEFT_SHAPE)
    private val CALF_LEFT_SHAPE = svgPoly(94f, 326f, 122f, 326f, 118f, 408f, 98f, 408f)
    private val CALF_RIGHT_SHAPE = mirrorSvgX(CALF_LEFT_SHAPE)
    private val FOOT_LEFT_SHAPE = svgPoly(98f, 408f, 118f, 408f, 120f, 434f, 112f, 442f, 96f, 442f, 87f, 434f, 89f, 424f)
    private val FOOT_RIGHT_SHAPE = mirrorSvgX(FOOT_LEFT_SHAPE)

    private val FRONT_SILHOUETTE_POLYGONS: List<BodyMapSilhouettePolygon> = listOf(
        BodyMapSilhouettePolygon(AlphaBodyZone.HEAD, AlphaBodyView.FRONT, HEAD_SILHOUETTE),
        BodyMapSilhouettePolygon(AlphaBodyZone.NECK, AlphaBodyView.FRONT, NECK_SILHOUETTE),
        BodyMapSilhouettePolygon(AlphaBodyZone.SHOULDER_L, AlphaBodyView.FRONT, SHOULDER_LEFT_SHAPE),
        BodyMapSilhouettePolygon(AlphaBodyZone.SHOULDER_R, AlphaBodyView.FRONT, SHOULDER_RIGHT_SHAPE),
        BodyMapSilhouettePolygon(AlphaBodyZone.CHEST, AlphaBodyView.FRONT, CHEST_SILHOUETTE),
        BodyMapSilhouettePolygon(AlphaBodyZone.ABDOMEN, AlphaBodyView.FRONT, ABDOMEN_SILHOUETTE),
        BodyMapSilhouettePolygon(AlphaBodyZone.PELVIS, AlphaBodyView.FRONT, PELVIS_SILHOUETTE),
        BodyMapSilhouettePolygon(AlphaBodyZone.UPPER_ARM_L, AlphaBodyView.FRONT, UPPER_ARM_LEFT_SHAPE),
        BodyMapSilhouettePolygon(AlphaBodyZone.UPPER_ARM_R, AlphaBodyView.FRONT, UPPER_ARM_RIGHT_SHAPE),
        BodyMapSilhouettePolygon(AlphaBodyZone.FOREARM_L, AlphaBodyView.FRONT, FOREARM_LEFT_SHAPE),
        BodyMapSilhouettePolygon(AlphaBodyZone.FOREARM_R, AlphaBodyView.FRONT, FOREARM_RIGHT_SHAPE),
        BodyMapSilhouettePolygon(AlphaBodyZone.HAND_L, AlphaBodyView.FRONT, HAND_LEFT_SHAPE),
        BodyMapSilhouettePolygon(AlphaBodyZone.HAND_R, AlphaBodyView.FRONT, HAND_RIGHT_SHAPE),
        BodyMapSilhouettePolygon(AlphaBodyZone.THIGH_L, AlphaBodyView.FRONT, THIGH_LEFT_SHAPE),
        BodyMapSilhouettePolygon(AlphaBodyZone.THIGH_R, AlphaBodyView.FRONT, THIGH_RIGHT_SHAPE),
        BodyMapSilhouettePolygon(AlphaBodyZone.CALF_L, AlphaBodyView.FRONT, CALF_LEFT_SHAPE),
        BodyMapSilhouettePolygon(AlphaBodyZone.CALF_R, AlphaBodyView.FRONT, CALF_RIGHT_SHAPE),
        BodyMapSilhouettePolygon(AlphaBodyZone.FOOT_L, AlphaBodyView.FRONT, FOOT_LEFT_SHAPE),
        BodyMapSilhouettePolygon(AlphaBodyZone.FOOT_R, AlphaBodyView.FRONT, FOOT_RIGHT_SHAPE),
    )

    private val BACK_SILHOUETTE_POLYGONS: List<BodyMapSilhouettePolygon> = listOf(
        BodyMapSilhouettePolygon(AlphaBodyZone.HEAD, AlphaBodyView.BACK, HEAD_SILHOUETTE),
        BodyMapSilhouettePolygon(AlphaBodyZone.NECK, AlphaBodyView.BACK, NECK_SILHOUETTE),
        // Anatomically mirrored left/right on Back view
        BodyMapSilhouettePolygon(AlphaBodyZone.SHOULDER_R, AlphaBodyView.BACK, SHOULDER_LEFT_SHAPE),
        BodyMapSilhouettePolygon(AlphaBodyZone.SHOULDER_L, AlphaBodyView.BACK, SHOULDER_RIGHT_SHAPE),
        BodyMapSilhouettePolygon(AlphaBodyZone.BACK, AlphaBodyView.BACK, BACK_SILHOUETTE),
        BodyMapSilhouettePolygon(AlphaBodyZone.PELVIS, AlphaBodyView.BACK, PELVIS_SILHOUETTE),
        BodyMapSilhouettePolygon(AlphaBodyZone.UPPER_ARM_R, AlphaBodyView.BACK, UPPER_ARM_LEFT_SHAPE),
        BodyMapSilhouettePolygon(AlphaBodyZone.UPPER_ARM_L, AlphaBodyView.BACK, UPPER_ARM_RIGHT_SHAPE),
        BodyMapSilhouettePolygon(AlphaBodyZone.FOREARM_R, AlphaBodyView.BACK, FOREARM_LEFT_SHAPE),
        BodyMapSilhouettePolygon(AlphaBodyZone.FOREARM_L, AlphaBodyView.BACK, FOREARM_RIGHT_SHAPE),
        BodyMapSilhouettePolygon(AlphaBodyZone.HAND_R, AlphaBodyView.BACK, HAND_LEFT_SHAPE),
        BodyMapSilhouettePolygon(AlphaBodyZone.HAND_L, AlphaBodyView.BACK, HAND_RIGHT_SHAPE),
        BodyMapSilhouettePolygon(AlphaBodyZone.THIGH_R, AlphaBodyView.BACK, THIGH_LEFT_SHAPE),
        BodyMapSilhouettePolygon(AlphaBodyZone.THIGH_L, AlphaBodyView.BACK, THIGH_RIGHT_SHAPE),
        BodyMapSilhouettePolygon(AlphaBodyZone.CALF_R, AlphaBodyView.BACK, CALF_LEFT_SHAPE),
        BodyMapSilhouettePolygon(AlphaBodyZone.CALF_L, AlphaBodyView.BACK, CALF_RIGHT_SHAPE),
        BodyMapSilhouettePolygon(AlphaBodyZone.FOOT_R, AlphaBodyView.BACK, FOOT_LEFT_SHAPE),
        BodyMapSilhouettePolygon(AlphaBodyZone.FOOT_L, AlphaBodyView.BACK, FOOT_RIGHT_SHAPE),
    )

    /** Return all closed normalized UV polygons mapped to [zone]. */
    fun uvPolygonsFor(zone: AlphaBodyZone): List<UvPolygon> = UV_POLYGONS_BY_ZONE[zone].orEmpty()

    /** Return all anatomical zones mapped to [channel]. */
    fun zonesForChannel(channel: AlphaMaskChannel): List<AlphaBodyZone> = AlphaBodyZone.entries.filter { it.channel == channel }

    /** Return all 2D body-map silhouette polygons for [view]. */
    fun silhouettePolygonsFor(view: AlphaBodyView): List<BodyMapSilhouettePolygon> = when (view) {
        AlphaBodyView.FRONT -> FRONT_SILHOUETTE_POLYGONS
        AlphaBodyView.BACK -> BACK_SILHOUETTE_POLYGONS
    }

    /**
     * Coerce [zone] to a visible anatomical zone in [view] when switching between
     * [AlphaBodyView.FRONT] and [AlphaBodyView.BACK].
     */
    fun coerceZoneForView(view: AlphaBodyView, zone: AlphaBodyZone): AlphaBodyZone = when (view) {
        AlphaBodyView.BACK -> when (zone) {
            AlphaBodyZone.CHEST, AlphaBodyZone.ABDOMEN -> AlphaBodyZone.BACK
            else -> zone
        }

        AlphaBodyView.FRONT -> when (zone) {
            AlphaBodyZone.BACK -> AlphaBodyZone.CHEST
            else -> zone
        }
    }

    /**
     * Return the nearest silhouette zone in [view] from [current] along the requested screen
     * direction `(dx, dy)` (positive `dx` = right, positive `dy` = down), or the view-coerced
     * [current] zone if no candidate lies further in that direction.
     */
    fun nextZoneInDirection(
        view: AlphaBodyView,
        current: AlphaBodyZone,
        dx: Int,
        dy: Int,
    ): AlphaBodyZone {
        val originZone = coerceZoneForView(view, current)
        if (dx == 0 && dy == 0) return originZone
        val polygons = silhouettePolygonsFor(view)
        val originEntry = polygons.firstOrNull { it.zone == originZone } ?: return originZone
        val length = hypot(dx.toFloat(), dy.toFloat())
        val dirX = dx.toFloat() / length
        val dirY = dy.toFloat() / length

        val (originX, originY) = polygonCentroidAspectCorrected(originEntry.polygon)
        var bestZone = originZone
        var bestScore = Float.POSITIVE_INFINITY

        for (candidate in polygons) {
            if (candidate.zone == originZone) continue
            val (candX, candY) = polygonCentroidAspectCorrected(candidate.polygon)
            val vx = candX - originX
            val vy = candY - originY
            val forward = vx * dirX + vy * dirY
            if (forward <= DIRECTION_EPSILON) continue
            val lateral = abs(vx * dirY - vy * dirX)
            val weightedLateral = lateral * LATERAL_WEIGHT
            val score = forward * forward + weightedLateral * weightedLateral
            if (score < bestScore) {
                bestScore = score
                bestZone = candidate.zone
            }
        }
        return bestZone
    }

    private fun polygonCentroidAspectCorrected(polygon: UvPolygon): Pair<Float, Float> {
        var sumU = 0f
        var sumV = 0f
        val pts = polygon.points
        for (pt in pts) {
            sumU += pt.u
            sumV += pt.v
        }
        val invCount = 1f / pts.size.toFloat()
        return (sumU * invCount * SILHOUETTE_ASPECT_RATIO) to (sumV * invCount)
    }

    private const val DIRECTION_EPSILON: Float = 1e-4f
    private const val LATERAL_WEIGHT: Float = 2.0f

    /** Hit-test normalized `[0..1]` silhouette coordinates in [view] and return the tapped zone. */
    fun hitTestBodyMap(view: AlphaBodyView, normX: Float, normY: Float): AlphaBodyZone? {
        for (entry in silhouettePolygonsFor(view)) {
            if (entry.polygon.contains(normX, normY)) {
                return entry.zone
            }
        }
        return null
    }

    /** Hit-test normalized `[0..1]` UV coordinates on [channel] and return the matching zone. */
    fun hitTestUv(channel: AlphaMaskChannel, u: Float, v: Float): AlphaBodyZone? {
        for (zone in zonesForChannel(channel)) {
            for (poly in uvPolygonsFor(zone)) {
                if (poly.contains(u, v)) {
                    return zone
                }
            }
        }
        return null
    }

    /** Return the set of zones hidden by a given [AlphaQuickPreset]. */
    fun presetHiddenZones(preset: AlphaQuickPreset): Set<AlphaBodyZone> = when (preset) {
        AlphaQuickPreset.HIDE_FEET -> setOf(AlphaBodyZone.FOOT_L, AlphaBodyZone.FOOT_R)

        AlphaQuickPreset.HIDE_LEGS -> setOf(
            AlphaBodyZone.THIGH_L,
            AlphaBodyZone.THIGH_R,
            AlphaBodyZone.CALF_L,
            AlphaBodyZone.CALF_R,
            AlphaBodyZone.FOOT_L,
            AlphaBodyZone.FOOT_R,
        )

        AlphaQuickPreset.HIDE_TORSO -> setOf(
            AlphaBodyZone.CHEST,
            AlphaBodyZone.ABDOMEN,
            AlphaBodyZone.BACK,
            AlphaBodyZone.PELVIS,
        )

        AlphaQuickPreset.HIDE_ARMS -> setOf(
            AlphaBodyZone.SHOULDER_L,
            AlphaBodyZone.SHOULDER_R,
            AlphaBodyZone.UPPER_ARM_L,
            AlphaBodyZone.UPPER_ARM_R,
            AlphaBodyZone.FOREARM_L,
            AlphaBodyZone.FOREARM_R,
            AlphaBodyZone.HAND_L,
            AlphaBodyZone.HAND_R,
        )

        AlphaQuickPreset.CLEAR_ALL -> emptySet()
    }
}

/** Snapshot of hidden zones and full-channel toggles for Undo/Redo history. */
data class AlphaBodyMapSnapshot(
    val hiddenZones: Set<AlphaBodyZone> = emptySet(),
    val hiddenFullChannels: Set<AlphaMaskChannel> = emptySet(),
)

/**
 * Pure immutable UI state and reducer for the interactive 2D Alpha Body Map.
 */
data class AlphaBodyMapState(
    val hiddenZones: Set<AlphaBodyZone> = emptySet(),
    val hiddenFullChannels: Set<AlphaMaskChannel> = emptySet(),
    val activeView: AlphaBodyView = AlphaBodyView.FRONT,
    val mirrorLR: Boolean = true,
    val featherPx: Int = DEFAULT_FEATHER_PX,
    val undoStack: List<AlphaBodyMapSnapshot> = emptyList(),
    val redoStack: List<AlphaBodyMapSnapshot> = emptyList(),
) {
    val canUndo: Boolean
        get() = undoStack.isNotEmpty()

    val canRedo: Boolean
        get() = redoStack.isNotEmpty()

    /** Exact minimal set of alpha channels that have at least one hidden zone or full-channel toggle. */
    fun modifiedChannels(): Set<AlphaMaskChannel> = buildSet {
        for (zone in hiddenZones) {
            val _ = add(zone.channel)
        }
        for (channel in hiddenFullChannels) {
            if (channel.isFullChannelOnly) {
                val _ = add(channel)
            }
        }
    }

    /** Deterministic fingerprint of the rasterized mask inputs for [channel]. */
    fun channelMaskFingerprint(channel: AlphaMaskChannel): AlphaChannelMaskFingerprint = if (channel.isFullChannelOnly) {
        AlphaChannelMaskFingerprint(
            channel = channel,
            hiddenZonesInChannel = emptySet(),
            isFullChannelHidden = channel in hiddenFullChannels,
            featherPx = 0,
        )
    } else {
        AlphaChannelMaskFingerprint(
            channel = channel,
            hiddenZonesInChannel = hiddenZones.filter { it.channel == channel }.toSet(),
            isFullChannelHidden = false,
            featherPx = featherPx,
        )
    }

    /** Return the matching [AlphaQuickPreset] if the current hidden selection equals that preset. */
    fun activePresetOrNull(): AlphaQuickPreset? {
        if (hiddenFullChannels.isNotEmpty()) return null
        return AlphaQuickPreset.entries.firstOrNull { preset ->
            hiddenZones == SecondLifeAlphaZoneMap.presetHiddenZones(preset)
        }
    }

    fun withView(view: AlphaBodyView): AlphaBodyMapState = copy(activeView = view)

    fun withMirrorLR(enabled: Boolean): AlphaBodyMapState = copy(mirrorLR = enabled)

    fun withFeatherPx(px: Int): AlphaBodyMapState = copy(featherPx = px.coerceIn(0, MAX_FEATHER_PX))

    /** Toggle [zone] (and its [AlphaBodyZone.mirrorPartner] when [mirrorLR] is active), pushing Undo history. */
    fun toggleZone(zone: AlphaBodyZone): AlphaBodyMapState {
        val willHide = zone !in hiddenZones
        val partner = if (mirrorLR) zone.mirrorPartner else null
        val nextHidden = buildSet {
            val _ = addAll(hiddenZones)
            if (willHide) {
                val _ = add(zone)
                if (partner != null) {
                    val _ = add(partner)
                }
            } else {
                val _ = remove(zone)
                if (partner != null) {
                    val _ = remove(partner)
                }
            }
        }
        return pushSelection(nextHidden, hiddenFullChannels)
    }

    /** Toggle a full-channel alpha mask (`EYES_ALPHA` or `HAIR_ALPHA`), pushing Undo history. */
    fun toggleFullChannel(channel: AlphaMaskChannel): AlphaBodyMapState {
        if (!channel.isFullChannelOnly) return this
        val nextFull = if (channel in hiddenFullChannels) {
            hiddenFullChannels - channel
        } else {
            hiddenFullChannels + channel
        }
        return pushSelection(hiddenZones, nextFull)
    }

    /** Apply a quick preset, pushing Undo history if the selection changes. */
    fun applyPreset(preset: AlphaQuickPreset): AlphaBodyMapState {
        val nextHidden = SecondLifeAlphaZoneMap.presetHiddenZones(preset)
        val nextFull = if (preset == AlphaQuickPreset.CLEAR_ALL) emptySet() else hiddenFullChannels
        return pushSelection(nextHidden, nextFull)
    }

    /** Clear all hidden zones and full-channel toggles, pushing Undo history if non-empty. */
    fun reset(): AlphaBodyMapState = pushSelection(emptySet(), emptySet())

    fun undo(): AlphaBodyMapState {
        if (undoStack.isEmpty()) return this
        val previous = undoStack.last()
        val currentSnapshot = AlphaBodyMapSnapshot(hiddenZones, hiddenFullChannels)
        return copy(
            hiddenZones = previous.hiddenZones,
            hiddenFullChannels = previous.hiddenFullChannels,
            undoStack = undoStack.dropLast(1),
            redoStack = (redoStack + currentSnapshot).takeLast(MAX_HISTORY_DEPTH),
        )
    }

    fun redo(): AlphaBodyMapState {
        if (redoStack.isEmpty()) return this
        val next = redoStack.last()
        val currentSnapshot = AlphaBodyMapSnapshot(hiddenZones, hiddenFullChannels)
        return copy(
            hiddenZones = next.hiddenZones,
            hiddenFullChannels = next.hiddenFullChannels,
            undoStack = (undoStack + currentSnapshot).takeLast(MAX_HISTORY_DEPTH),
            redoStack = redoStack.dropLast(1),
        )
    }

    private fun pushSelection(
        nextHiddenZones: Set<AlphaBodyZone>,
        nextFullChannels: Set<AlphaMaskChannel>,
    ): AlphaBodyMapState {
        if (nextHiddenZones == hiddenZones && nextFullChannels == hiddenFullChannels) {
            return this
        }
        val snapshot = AlphaBodyMapSnapshot(hiddenZones, hiddenFullChannels)
        return copy(
            hiddenZones = nextHiddenZones,
            hiddenFullChannels = nextFullChannels,
            undoStack = (undoStack + snapshot).takeLast(MAX_HISTORY_DEPTH),
            redoStack = emptyList(),
        )
    }

    companion object {
        const val DEFAULT_FEATHER_PX: Int = 1
        const val MAX_FEATHER_PX: Int = 3
        const val MAX_HISTORY_DEPTH: Int = 50
    }
}

/** Deterministic mask fingerprint for a single [AlphaMaskChannel] used for upload cache reuse. */
data class AlphaChannelMaskFingerprint(
    val channel: AlphaMaskChannel,
    val hiddenZonesInChannel: Set<AlphaBodyZone>,
    val isFullChannelHidden: Boolean,
    val featherPx: Int,
)

/**
 * Pure-Kotlin off-main-thread rasterizer and v22 `LLWearable` builder for BoM alpha masks.
 *
 * Polarity matches Second Life / `AvatarLayerCompositor`:
 * - Visible skin = opaque white (`R=255, G=255, B=255, A=255`)
 * - Hidden skin = transparent black (`R=0, G=0, B=0, A=0`)
 */
object AlphaMaskRasterizer {
    const val DEFAULT_PREVIEW_SIZE: Int = 256
    const val DEFAULT_UPLOAD_SIZE: Int = 512
    const val MIN_MASK_SIZE: Int = 64
    const val MAX_MASK_SIZE: Int = 512

    /** Normalize [requestedSize] to a power-of-two dimension within `[MIN_MASK_SIZE, MAX_MASK_SIZE]`. */
    fun resolvePowerOfTwoSize(requestedSize: Int): Int {
        val clamped = requestedSize.coerceIn(MIN_MASK_SIZE, MAX_MASK_SIZE)
        var pot = MIN_MASK_SIZE
        while (pot * 2 <= clamped) {
            pot *= 2
        }
        return pot
    }

    /** Resolve the upload encoding dimension for [channel] given [size]. */
    fun encodeDimensionForChannel(
        channel: AlphaMaskChannel,
        size: Int = DEFAULT_UPLOAD_SIZE,
    ): Int = if (channel.isFullChannelOnly) MIN_MASK_SIZE else resolvePowerOfTwoSize(size)

    /**
     * Normalize an uncompressed RGBA8 [TextureData] mip chain to a top-row-first
     * `targetSize x targetSize` RGBA8 buffer matching [rasterizeChannelToRgbaTopDown] orientation.
     *
     * Returns `null` if [data] is compressed, malformed, or contains no valid mip level.
     */
    fun normalizeTextureDataToRgbaTopDown(
        data: TextureData,
        targetSize: Int = DEFAULT_UPLOAD_SIZE,
    ): ByteArray? {
        if (data.pixelFormat != TexturePixelFormat.RGBA8) return null
        if (data.levels.isEmpty() || data.width <= 0 || data.height <= 0 || targetSize <= 0) return null

        var firstValidLevel = -1
        var coveringLevel = -1
        for (levelIndex in data.levels.indices) {
            val raw = data.levels[levelIndex]
            val lw = data.levelWidth(levelIndex)
            val lh = data.levelHeight(levelIndex)
            val requiredBytes = lw.toLong() * lh.toLong() * 4L
            if (raw.isEmpty() || requiredBytes <= 0L || raw.size.toLong() < requiredBytes) continue
            if (firstValidLevel < 0) firstValidLevel = levelIndex
            if (lw >= targetSize && lh >= targetSize) {
                coveringLevel = levelIndex
            }
        }
        val selectedLevel = if (coveringLevel >= 0) coveringLevel else firstValidLevel
        if (selectedLevel < 0) return null

        val raw = data.levels[selectedLevel]
        val lw = data.levelWidth(selectedLevel)
        val lh = data.levelHeight(selectedLevel)
        val rowBytes = targetSize * 4
        val totalBytes = rowBytes * targetSize

        if (lw == targetSize && lh == targetSize) {
            if (data.isTopDown) {
                return if (raw.size == totalBytes) raw.copyOf() else raw.copyOf(totalBytes)
            }
            val flipped = ByteArray(totalBytes)
            for (y in 0 until targetSize) {
                val srcOffset = (targetSize - 1 - y) * rowBytes
                val _ = raw.copyInto(
                    destination = flipped,
                    destinationOffset = y * rowBytes,
                    startIndex = srcOffset,
                    endIndex = srcOffset + rowBytes,
                )
            }
            return flipped
        }

        val normalized = ByteArray(totalBytes)
        for (y in 0 until targetSize) {
            val topDownSy = (y * lh) / targetSize
            val srcY = if (data.isTopDown) topDownSy else (lh - 1 - topDownSy)
            val srcRowBase = srcY * lw
            val dstRowBase = y * targetSize
            for (x in 0 until targetSize) {
                val srcX = (x * lw) / targetSize
                val sOff = (srcRowBase + srcX) * 4
                val dOff = (dstRowBase + x) * 4
                normalized[dOff] = raw[sOff]
                normalized[dOff + 1] = raw[sOff + 1]
                normalized[dOff + 2] = raw[sOff + 2]
                normalized[dOff + 3] = raw[sOff + 3]
            }
        }
        return normalized
    }

    /**
     * Multiply [existingRgbaTopDown] and [newRgbaTopDown] alpha planes using
     * `((existingAlpha * newAlpha + 127) / 255)` to match `AvatarLayerCompositor`, returning a
     * top-row-first grayscale RGBA8 alpha mask buffer.
     */
    fun multiplyAlphaMasksTopDown(
        existingRgbaTopDown: ByteArray,
        newRgbaTopDown: ByteArray,
    ): ByteArray {
        require(existingRgbaTopDown.size == newRgbaTopDown.size) {
            "Alpha mask buffers must have identical byte sizes (${existingRgbaTopDown.size} != ${newRgbaTopDown.size})"
        }
        require(newRgbaTopDown.size % 4 == 0) {
            "Alpha mask buffer size must be a multiple of 4 (got ${newRgbaTopDown.size})"
        }
        val combined = ByteArray(newRgbaTopDown.size)
        var off = 0
        while (off < newRgbaTopDown.size) {
            val existingAlpha = existingRgbaTopDown[off + 3].toInt() and 0xFF
            val newAlpha = newRgbaTopDown[off + 3].toInt() and 0xFF
            val outAlpha = ((existingAlpha * newAlpha + 127) / 255).coerceIn(0, 255).toByte()
            combined[off] = outAlpha
            combined[off + 1] = outAlpha
            combined[off + 2] = outAlpha
            combined[off + 3] = outAlpha
            off += 4
        }
        return combined
    }

    /**
     * Rasterize [channel] into a top-row-first `size x size` 4-component RGBA buffer.
     *
     * Visible pixels are `(255, 255, 255, 255)` and hidden pixels are `(0, 0, 0, 0)`, with
     * optional separable box-blur edge feathering of radius [featherPx].
     */
    fun rasterizeChannelToRgbaTopDown(
        channel: AlphaMaskChannel,
        hiddenZones: Set<AlphaBodyZone>,
        hiddenFullChannels: Set<AlphaMaskChannel> = emptySet(),
        size: Int = DEFAULT_PREVIEW_SIZE,
        featherPx: Int = AlphaBodyMapState.DEFAULT_FEATHER_PX,
    ): ByteArray {
        val dim = resolvePowerOfTwoSize(size)
        val pixelCount = dim * dim
        val alphaPlane = IntArray(pixelCount) { 255 }

        if (channel.isFullChannelOnly) {
            if (channel in hiddenFullChannels) {
                alphaPlane.fill(0)
            }
        } else {
            val channelHiddenZones = hiddenZones.filter { it.channel == channel }
            for (zone in channelHiddenZones) {
                for (polygon in SecondLifeAlphaZoneMap.uvPolygonsFor(zone)) {
                    fillPolygonZero(alphaPlane, dim, polygon)
                }
            }
            val safeFeather = featherPx.coerceIn(0, AlphaBodyMapState.MAX_FEATHER_PX)
            if (safeFeather > 0 && channelHiddenZones.isNotEmpty()) {
                featherAlphaPlane(alphaPlane, dim, safeFeather)
            }
        }

        val rgba = ByteArray(pixelCount * 4)
        for (i in 0 until pixelCount) {
            val a = alphaPlane[i].coerceIn(0, 255)
            val off = i * 4
            val b = a.toByte()
            rgba[off] = b
            rgba[off + 1] = b
            rgba[off + 2] = b
            rgba[off + 3] = b
        }
        return rgba
    }

    /**
     * Rasterize all modified channels in [state] into top-row-first [J2kImage] masks keyed by
     * alpha `ETextureIndex` (`HEAD_ALPHA`, `UPPER_ALPHA`, `LOWER_ALPHA`, `EYES_ALPHA`, `HAIR_ALPHA`)
     * for live preview in `AppearanceBomPreviewCoordinator`.
     */
    fun rasterizeModifiedMasksForPreview(
        state: AlphaBodyMapState,
        size: Int = DEFAULT_PREVIEW_SIZE,
    ): Map<Int, J2kImage> {
        val dim = resolvePowerOfTwoSize(size)
        val modified = state.modifiedChannels()
        if (modified.isEmpty()) return emptyMap()
        val result = LinkedHashMap<Int, J2kImage>(modified.size)
        for (channel in modified) {
            val rgba = rasterizeChannelToRgbaTopDown(
                channel = channel,
                hiddenZones = state.hiddenZones,
                hiddenFullChannels = state.hiddenFullChannels,
                size = dim,
                featherPx = state.featherPx,
            )
            result[channel.teIndex] = J2kImage(
                width = dim,
                height = dim,
                components = 4,
                data = rgba,
            )
        }
        return result
    }

    /**
     * Encode only the modified channels in [state] (optionally restricted to [channels]) to
     * ISO 15444-1 `.j2c` JPEG2000 codestreams keyed by [AlphaMaskChannel]. Unmodified channels
     * are omitted to minimize upload fees.
     *
     * When [existingChannelRgbaByChannel] supplies a normalized top-row-first RGBA8 buffer at the
     * channel's encode dimension, its alpha plane is multiplied with the newly rasterized mask via
     * [multiplyAlphaMasksTopDown] before encoding.
     */
    fun encodeModifiedMasksToJ2k(
        state: AlphaBodyMapState,
        size: Int = DEFAULT_UPLOAD_SIZE,
        channels: Set<AlphaMaskChannel> = state.modifiedChannels(),
        existingChannelRgbaByChannel: Map<AlphaMaskChannel, ByteArray> = emptyMap(),
    ): Map<AlphaMaskChannel, ByteArray> {
        val modified = state.modifiedChannels().filterTo(LinkedHashSet()) { it in channels }
        if (modified.isEmpty()) return emptyMap()
        val result = LinkedHashMap<AlphaMaskChannel, ByteArray>(modified.size)
        for (channel in modified) {
            val encodeDim = encodeDimensionForChannel(channel, size)
            val newRgba = rasterizeChannelToRgbaTopDown(
                channel = channel,
                hiddenZones = state.hiddenZones,
                hiddenFullChannels = state.hiddenFullChannels,
                size = encodeDim,
                featherPx = state.featherPx,
            )
            val existingRgba = existingChannelRgbaByChannel[channel]
            val rgba = if (existingRgba != null) {
                multiplyAlphaMasksTopDown(
                    existingRgbaTopDown = existingRgba,
                    newRgbaTopDown = newRgba,
                )
            } else {
                newRgba
            }
            result[channel] = J2kEncoder.encode(
                width = encodeDim,
                height = encodeDim,
                components = 4,
                pixels = rgba,
                options = J2kEncodeOptions(resizeToPowerOfTwo = false),
            ).bytes
        }
        return result
    }

    /**
     * Build a canonical v22 [LLWearable] of type [WearableType.ALPHA].
     *
     * When [existingWearable] is provided, [uploadedTextureIdsByTeIndex] is merged on top of
     * [existingWearable.textures] so untouched channels, permissions, sale settings, and
     * parameters are preserved.
     */
    fun buildAlphaWearable(
        name: String,
        uploadedTextureIdsByTeIndex: Map<Int, UUID>,
        ownerId: UUID = WearablePermissions.NULL_UUID,
        description: String? = null,
        existingWearable: LLWearable? = null,
    ): LLWearable {
        val validAlphaIndices = AlphaMaskChannel.entries.mapTo(HashSet()) { it.teIndex }
        val cleanTextures = LinkedHashMap<Int, UUID>()
        for ((teIndex, uuid) in uploadedTextureIdsByTeIndex) {
            if (teIndex in validAlphaIndices && !AvatarTextureSlots.isUnsetTexture(uuid)) {
                cleanTextures[teIndex] = uuid
            }
        }
        val cleanName = name.trim().ifBlank { "Custom Alpha Mask" }.take(63)
        if (existingWearable != null) {
            val mergedTextures = LinkedHashMap<Int, UUID>(existingWearable.textures.size + cleanTextures.size)
            mergedTextures.putAll(existingWearable.textures)
            mergedTextures.putAll(cleanTextures)
            val cleanDesc = (description ?: existingWearable.description).trim().take(127)
            return existingWearable.copy(
                version = LLWearable.FORMAT_VERSION,
                name = cleanName,
                description = cleanDesc,
                typeCode = WearableType.ALPHA.code,
                textures = mergedTextures,
            )
        }
        val cleanDesc = (description.orEmpty().ifBlank { DEFAULT_ALPHA_WEARABLE_DESCRIPTION }).trim().take(127)
        return LLWearable(
            version = LLWearable.FORMAT_VERSION,
            name = cleanName,
            description = cleanDesc,
            permissions = WearablePermissions.forNewOwnedCopy(ownerId = ownerId),
            saleInfo = WearableSaleInfo(),
            typeCode = WearableType.ALPHA.code,
            parameters = emptyMap(),
            textures = cleanTextures,
        )
    }

    private fun fillPolygonZero(
        alphaPlane: IntArray,
        dim: Int,
        polygon: UvPolygon,
    ) {
        val pts = polygon.points
        val n = pts.size
        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (p in pts) {
            val py = p.v * dim
            if (py < minY) minY = py
            if (py > maxY) maxY = py
        }
        val startRow = floor(minY).toInt().coerceIn(0, dim - 1)
        val endRow = ceil(maxY).toInt().coerceIn(0, dim - 1)
        val intersections = FloatArray(n)
        for (row in startRow..endRow) {
            val scanY = row + 0.5f
            var count = 0
            var j = n - 1
            for (i in 0 until n) {
                val yi = pts[i].v * dim
                val yj = pts[j].v * dim
                if ((yi > scanY) != (yj > scanY)) {
                    val xi = pts[i].u * dim
                    val xj = pts[j].u * dim
                    intersections[count++] = xi + (scanY - yi) * (xj - xi) / (yj - yi)
                }
                j = i
            }
            if (count < 2) continue
            // Insertion sort on small intersection array
            for (a in 1 until count) {
                val key = intersections[a]
                var b = a - 1
                while (b >= 0 && intersections[b] > key) {
                    intersections[b + 1] = intersections[b]
                    b--
                }
                intersections[b + 1] = key
            }
            val rowOffset = row * dim
            var k = 0
            while (k + 1 < count) {
                val xStart = ceil(intersections[k] - 0.5f).toInt().coerceIn(0, dim)
                val xEnd = floor(intersections[k + 1] - 0.5f).toInt().coerceIn(-1, dim - 1)
                for (x in xStart..xEnd) {
                    alphaPlane[rowOffset + x] = 0
                }
                k += 2
            }
        }
    }

    private fun featherAlphaPlane(
        alphaPlane: IntArray,
        dim: Int,
        radius: Int,
    ) {
        val temp = IntArray(alphaPlane.size)
        val kernelSize = radius * 2 + 1
        // Horizontal pass
        for (y in 0 until dim) {
            val rowOff = y * dim
            for (x in 0 until dim) {
                var sum = 0
                for (dx in -radius..radius) {
                    val sx = min(dim - 1, max(0, x + dx))
                    sum += alphaPlane[rowOff + sx]
                }
                temp[rowOff + x] = sum / kernelSize
            }
        }
        // Vertical pass
        for (y in 0 until dim) {
            val rowOff = y * dim
            for (x in 0 until dim) {
                var sum = 0
                for (dy in -radius..radius) {
                    val sy = min(dim - 1, max(0, y + dy))
                    sum += temp[sy * dim + x]
                }
                alphaPlane[rowOff + x] = sum / kernelSize
            }
        }
    }

    private const val DEFAULT_ALPHA_WEARABLE_DESCRIPTION = "Generated with Linkpoint Alpha Body Map"
}
