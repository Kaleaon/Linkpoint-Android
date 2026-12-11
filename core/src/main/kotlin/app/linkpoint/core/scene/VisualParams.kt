package app.linkpoint.core.scene

/**
 * Decoded skeletal & collision-volume shape morphs produced from Second Life's
 * `AvatarAppearance` `VisualParam` byte array (`avatar_lad.xml`).
 *
 * Collision-volume scales (`PELVIS`, `CHEST`, `BELLY`, `BUTT`, `LEFT_PEC`, `RIGHT_PEC`,
 * `L_UPPER_LEG`, etc.) directly drive fitted-mesh clothing (Maitreya, Legacy, Belleza,
 * Signature, etc.), while bone length/offset multipliers shape both the system body and
 * rigged skeleton hierarchy.
 */
data class AvatarShapeMorph(
    /** Per-joint non-uniform scale multipliers relative to rest scale (default 1, 1, 1). */
    val jointScales: Map<String, Vec3> = emptyMap(),
    /** Per-joint local position offset deltas in meters. */
    val jointOffsets: Map<String, Vec3> = emptyMap(),
    /** Overall height scale multiplier when [hasVisualParams] is false (default 1.0). */
    val heightScale: Float = 1f,
    /** True when decoded from a non-empty `AvatarAppearance.visualParams` payload that drives height. */
    val hasVisualParams: Boolean = false,
) {
    fun scaleFor(jointName: String): Vec3 = jointScales[jointName] ?: ONE
    fun offsetFor(jointName: String): Vec3 = jointOffsets[jointName] ?: Vec3.ZERO

    companion object {
        val IDENTITY = AvatarShapeMorph()
        private val ONE = Vec3(1f, 1f, 1f)
    }
}

/** User-editable shape slider definition for the Appearance studio UI. */
data class ShapeSliderSpec(
    /** Official Second Life `avatar_lad.xml` visual parameter ID. */
    val id: Int,
    /** Transmitted byte index inside the standard 254-byte `AvatarAppearance.visualParams` payload. */
    val paramIndex: Int,
    val label: String,
    val category: String,
    val defaultNormalized: Float = 0.5f,
)

/**
 * Maps Second Life's standard `AvatarAppearance` visual parameters (0..255 bytes) into
 * skeletal bone length/offset deltas and fitted-mesh collision-volume scales.
 *
 * Wire indices follow the official Second Life `avatar_lad.xml` appearance-packet ordering:
 * 250 group-0 (`VISUAL_PARAM_GROUP_TWEAKABLE`) plus 4 group-3
 * (`VISUAL_PARAM_GROUP_TRANSMIT_NOT_TWEAKABLE`) parameters sorted by integer ID (254 total).
 */
object VisualParams {
    const val STANDARD_PARAM_COUNT = 254

    /**
     * Static table of the 254 transmitted `avatar_lad.xml` visual parameter IDs in wire order
     * (250 group-0 + 4 group-3 entries sorted ascending by integer ID).
     */
    val TRANSMITTED_PARAM_IDS: IntArray = intArrayOf(
        1, 2, 4, 5, 6, 7, 8, 10, 11, 12, 13, 14, 15, 16, 17, 18,
        19, 20, 21, 22, 23, 24, 25, 27, 31, 33, 34, 35, 36, 37, 38, 80,
        93, 98, 99, 105, 108, 110, 111, 112, 113, 114, 115, 116, 117, 119, 130, 131,
        132, 133, 134, 135, 136, 137, 140, 141, 142, 143, 150, 155, 157, 162, 163, 165,
        166, 167, 168, 169, 177, 181, 182, 183, 184, 185, 192, 193, 196, 198, 503, 505,
        506, 507, 508, 513, 514, 515, 517, 518, 603, 604, 605, 606, 607, 608, 609, 616,
        617, 619, 624, 625, 629, 637, 638, 646, 647, 649, 650, 652, 653, 654, 656, 659,
        662, 663, 664, 664, 665, 674, 675, 676, 678, 682, 683, 684, 685, 690, 692, 693,
        700, 701, 702, 703, 704, 705, 706, 707, 708, 709, 710, 711, 712, 713, 714, 715,
        750, 752, 753, 754, 755, 756, 757, 758, 759, 760, 762, 763, 764, 765, 769, 773,
        775, 779, 780, 781, 785, 789, 795, 796, 799, 800, 801, 802, 803, 804, 805, 806,
        807, 808, 812, 813, 814, 815, 816, 817, 818, 819, 820, 821, 822, 823, 824, 825,
        826, 827, 828, 829, 830, 834, 835, 836, 840, 841, 842, 844, 848, 858, 859, 860,
        861, 862, 863, 868, 869, 877, 879, 880, 921, 922, 923, 10000, 10001, 10002, 10003, 10004,
        10005, 10006, 10007, 10008, 10009, 10010, 10011, 10012, 10013, 10014, 10015, 10016, 10017, 10018, 10019, 10020,
        10021, 10022, 10023, 10024, 10025, 10026, 10027, 10028, 10029, 10030, 10031, 10032, 11000, 11001,
    )

    /** Return the wire byte index for an official `avatar_lad.xml` parameter [paramId], or -1 if absent. */
    fun wireIndexForParamId(paramId: Int): Int = TRANSMITTED_PARAM_IDS.indexOf(paramId)

    // Verified transmitted visual-param wire indices in AvatarAppearance (avatar_lad.xml ID order).
    const val IDX_HEIGHT = 25          // id 33: Height
    const val IDX_BODY_THICKNESS = 26  // id 34: Thickness (Body Thickness)
    const val IDX_SHOULDER_WIDTH = 28  // id 36: Shoulders
    const val IDX_HIP_WIDTH = 29       // id 37: Hip Width
    const val IDX_TORSO_LENGTH = 30    // id 38: Torso Length
    const val IDX_BREAST_SIZE = 35     // id 105: Breast Size
    const val IDX_BELLY_SIZE = 60      // id 157: Belly Size
    const val IDX_FOOT_SIZE = 85       // id 515: Foot_Size
    const val IDX_BODY_FAT = 101       // id 637: Body Fat
    const val IDX_HAND_SIZE = 118      // id 675: Hand Size
    const val IDX_HEAD_SIZE = 121      // id 682: Head Size
    const val IDX_NECK_THICKNESS = 122 // id 683: Neck Thickness
    const val IDX_LEG_LENGTH = 126     // id 692: Leg Length
    const val IDX_ARM_LENGTH = 127     // id 693: Arm Length
    const val IDX_NECK_LENGTH = 149    // id 756: Neck Length
    const val IDX_BUTT_SIZE = 166      // id 795: Butt Size
    const val IDX_WAIST_HEIGHT = 202   // id 842: Hip Length (waist/hip height)

    /** Curated slider specs exposed in the Appearance Shape editor (hover height uses AgentPreferences). */
    val EDITABLE_SLIDERS: List<ShapeSliderSpec> = listOf(
        ShapeSliderSpec(33, IDX_HEIGHT, "Height", "Body", 0.50f),
        ShapeSliderSpec(34, IDX_BODY_THICKNESS, "Body Thickness", "Body", 0.45f),
        ShapeSliderSpec(637, IDX_BODY_FAT, "Body Fat", "Body", 0.25f),
        ShapeSliderSpec(36, IDX_SHOULDER_WIDTH, "Shoulder Width", "Torso", 0.50f),
        ShapeSliderSpec(38, IDX_TORSO_LENGTH, "Torso Length", "Torso", 0.50f),
        ShapeSliderSpec(105, IDX_BREAST_SIZE, "Chest / Breast Size", "Torso", 0.50f),
        ShapeSliderSpec(157, IDX_BELLY_SIZE, "Belly Size", "Torso", 0.25f),
        ShapeSliderSpec(37, IDX_HIP_WIDTH, "Hip Width", "Legs", 0.50f),
        ShapeSliderSpec(842, IDX_WAIST_HEIGHT, "Waist Height", "Legs", 0.50f),
        ShapeSliderSpec(795, IDX_BUTT_SIZE, "Butt Size", "Legs", 0.45f),
        ShapeSliderSpec(692, IDX_LEG_LENGTH, "Leg Length", "Legs", 0.50f),
        ShapeSliderSpec(693, IDX_ARM_LENGTH, "Arm Length", "Arms", 0.50f),
        ShapeSliderSpec(682, IDX_HEAD_SIZE, "Head Size", "Head", 0.50f),
        ShapeSliderSpec(756, IDX_NECK_LENGTH, "Neck Length", "Head", 0.50f),
        ShapeSliderSpec(683, IDX_NECK_THICKNESS, "Neck Thickness", "Head", 0.50f),
        ShapeSliderSpec(675, IDX_HAND_SIZE, "Hand Size", "Extremities", 0.50f),
        ShapeSliderSpec(515, IDX_FOOT_SIZE, "Foot Size", "Extremities", 0.50f),
    )

    /** Build a neutral 254-byte visual-param array with default slider values. */
    fun defaultParams(): ByteArray = ByteArray(STANDARD_PARAM_COUNT) { 128.toByte() }.also { out ->
        for (s in EDITABLE_SLIDERS) {
            out[s.paramIndex] = (s.defaultNormalized * 255f).toInt().coerceIn(0, 255).toByte()
        }
    }

    /** Decode a [visualParams] byte array into an [AvatarShapeMorph]. */
    fun decode(visualParams: ByteArray): AvatarShapeMorph {
        if (visualParams.isEmpty()) return AvatarShapeMorph.IDENTITY

        fun signed(index: Int, neutral: Float = 0.5f): Float {
            if (index !in visualParams.indices) return 0f
            val u = (visualParams[index].toInt() and 0xFF) / 255f
            return (u - neutral) * 2f // approx -1..+1
        }

        val height = signed(IDX_HEIGHT)
        val thickness = signed(IDX_BODY_THICKNESS, 0.45f)
        val fat = signed(IDX_BODY_FAT, 0.25f)
        val shoulders = signed(IDX_SHOULDER_WIDTH)
        val hips = signed(IDX_HIP_WIDTH)
        val torsoLen = signed(IDX_TORSO_LENGTH)
        val legLen = signed(IDX_LEG_LENGTH)
        val armLen = signed(IDX_ARM_LENGTH)
        val headSize = signed(IDX_HEAD_SIZE)
        val neckLen = signed(IDX_NECK_LENGTH)
        val neckThick = signed(IDX_NECK_THICKNESS)
        val breast = signed(IDX_BREAST_SIZE)
        val belly = signed(IDX_BELLY_SIZE, 0.25f)
        val butt = signed(IDX_BUTT_SIZE, 0.45f)
        val handSize = signed(IDX_HAND_SIZE)
        val footSize = signed(IDX_FOOT_SIZE)
        val waistHeight = signed(IDX_WAIST_HEIGHT)

        val scales = HashMap<String, Vec3>(28)
        val offsets = HashMap<String, Vec3>(24)

        fun setScale(name: String, sx: Float, sy: Float, sz: Float) {
            scales[name] = Vec3(sx.coerceIn(0.45f, 2.2f), sy.coerceIn(0.45f, 2.2f), sz.coerceIn(0.45f, 2.2f))
        }

        fun addOffset(name: String, dx: Float, dy: Float, dz: Float) {
            val prev = offsets[name]
            offsets[name] = if (prev == null) {
                Vec3(dx, dy, dz)
            } else {
                Vec3(prev.x + dx, prev.y + dy, prev.z + dz)
            }
        }

        // Height slider (IDX_HEIGHT): vertical Z-axis-only spine and leg offsets (no X/Y width distortion).
        if (height != 0f) {
            addOffset("mTorso", 0f, 0f, height * 0.035f)
            addOffset("mSpine1", 0f, 0f, height * 0.0175f)
            addOffset("mSpine2", 0f, 0f, height * 0.0175f)
            addOffset("mChest", 0f, 0f, height * 0.065f)
            addOffset("mSpine3", 0f, 0f, height * 0.0325f)
            addOffset("mSpine4", 0f, 0f, height * 0.0325f)
            addOffset("mNeck", 0f, 0f, height * 0.050f)
            addOffset("mKneeLeft", 0f, 0f, -height * 0.11f)
            addOffset("mAnkleLeft", 0f, 0f, -height * 0.10f)
            addOffset("mFootLeft", 0f, 0f, -height * 0.015f)
            addOffset("mKneeRight", 0f, 0f, -height * 0.11f)
            addOffset("mAnkleRight", 0f, 0f, -height * 0.10f)
            addOffset("mFootRight", 0f, 0f, -height * 0.015f)
        }

        // Core structural bone offsets (torso/waist/leg/arm/neck/shoulder proportions)
        if (torsoLen != 0f) {
            addOffset("mTorso", 0f, 0f, torsoLen * 0.04f)
            addOffset("mChest", 0f, 0f, torsoLen * 0.06f)
        }
        if (waistHeight != 0f) {
            addOffset("mTorso", 0f, 0f, waistHeight * 0.035f)
        }
        if (neckLen != 0f) {
            addOffset("mHead", 0f, 0f, neckLen * 0.035f)
        }
        if (shoulders != 0f) {
            addOffset("mCollarLeft", 0f, shoulders * 0.035f, 0f)
            addOffset("mCollarRight", 0f, -shoulders * 0.035f, 0f)
        }
        if (armLen != 0f) {
            addOffset("mElbowLeft", 0f, armLen * 0.045f, 0f)
            addOffset("mWristLeft", 0f, armLen * 0.040f, 0f)
            addOffset("mElbowRight", 0f, -armLen * 0.045f, 0f)
            addOffset("mWristRight", 0f, -armLen * 0.040f, 0f)
        }
        if (legLen != 0f) {
            addOffset("mKneeLeft", 0f, 0f, -legLen * 0.06f)
            addOffset("mAnkleLeft", 0f, 0f, -legLen * 0.055f)
            addOffset("mKneeRight", 0f, 0f, -legLen * 0.06f)
            addOffset("mAnkleRight", 0f, 0f, -legLen * 0.055f)
        }

        // Skeleton bone scales for classic & Bento meshes
        val headS = 1f + headSize * 0.22f
        setScale("mHead", headS, headS, headS)
        setScale("HEAD", headS, headS, headS)
        val neckXY = 1f + neckThick * 0.28f + fat * 0.12f
        setScale("mNeck", neckXY, neckXY, 1f + neckLen * 0.20f)
        setScale("NECK", neckXY, neckXY, 1f + neckLen * 0.20f)

        val handS = 1f + handSize * 0.25f
        setScale("mWristLeft", handS, handS, handS)
        setScale("mWristRight", handS, handS, handS)
        setScale("L_HAND", handS, handS, handS)
        setScale("R_HAND", handS, handS, handS)

        val footS = 1f + footSize * 0.25f
        setScale("mFootLeft", footS, footS, footS)
        setScale("mFootRight", footS, footS, footS)
        setScale("L_FOOT", footS, footS, footS)
        setScale("R_FOOT", footS, footS, footS)

        // Fitted-mesh collision-volume scales (critical for mesh bodies & clothing)
        val girth = thickness * 0.24f + fat * 0.26f
        setScale("PELVIS", 1f + girth + butt * 0.14f, 1f + girth + hips * 0.28f, 1f + height * 0.12f + waistHeight * 0.18f)
        setScale("BUTT", 1f + butt * 0.38f + fat * 0.18f, 1f + hips * 0.24f + butt * 0.22f, 1f + butt * 0.18f)
        setScale("BELLY", 1f + belly * 0.42f + fat * 0.26f, 1f + girth + belly * 0.22f, 1f + torsoLen * 0.12f + height * 0.10f)
        setScale("LOWER_BACK", 1f + girth * 0.8f, 1f + girth + hips * 0.14f, 1f + torsoLen * 0.10f + height * 0.10f)
        setScale("LEFT_HANDLE", 1f + fat * 0.35f, 1f + fat * 0.40f + hips * 0.15f, 1f)
        setScale("RIGHT_HANDLE", 1f + fat * 0.35f, 1f + fat * 0.40f + hips * 0.15f, 1f)
        setScale("CHEST", 1f + girth + breast * 0.14f, 1f + girth + shoulders * 0.24f, 1f + torsoLen * 0.12f + height * 0.10f)
        setScale("UPPER_BACK", 1f + girth * 0.8f, 1f + girth + shoulders * 0.24f, 1f + torsoLen * 0.12f + height * 0.10f)
        val pecS = 1f + breast * 0.48f + fat * 0.12f
        setScale("LEFT_PEC", pecS, pecS, pecS)
        setScale("RIGHT_PEC", pecS, pecS, pecS)
        setScale("L_CLAVICLE", 1f + girth * 0.5f, 1f + shoulders * 0.25f, 1f)
        setScale("R_CLAVICLE", 1f + girth * 0.5f, 1f + shoulders * 0.25f, 1f)

        val armGirth = 1f + thickness * 0.22f + fat * 0.20f
        setScale("L_UPPER_ARM", armGirth, 1f + armLen * 0.15f + height * 0.08f, armGirth)
        setScale("R_UPPER_ARM", armGirth, 1f + armLen * 0.15f + height * 0.08f, armGirth)
        setScale("L_LOWER_ARM", armGirth, 1f + armLen * 0.15f + height * 0.08f, armGirth)
        setScale("R_LOWER_ARM", armGirth, 1f + armLen * 0.15f + height * 0.08f, armGirth)

        val legGirth = 1f + thickness * 0.24f + fat * 0.22f + hips * 0.10f
        setScale("L_UPPER_LEG", legGirth, legGirth, 1f + legLen * 0.16f + height * 0.14f)
        setScale("R_UPPER_LEG", legGirth, legGirth, 1f + legLen * 0.16f + height * 0.14f)
        setScale("L_LOWER_LEG", legGirth * 0.96f, legGirth * 0.96f, 1f + legLen * 0.14f + height * 0.14f)
        setScale("R_LOWER_LEG", legGirth * 0.96f, legGirth * 0.96f, 1f + legLen * 0.14f + height * 0.14f)

        return AvatarShapeMorph(
            jointScales = scales,
            jointOffsets = offsets,
            hasVisualParams = true,
        )
    }

    /** Extract a normalized `0f..1f` value for one slider from [visualParams]. */
    fun readSlider(visualParams: ByteArray, spec: ShapeSliderSpec): Float =
        if (spec.paramIndex in visualParams.indices) {
            (visualParams[spec.paramIndex].toInt() and 0xFF) / 255f
        } else {
            spec.defaultNormalized
        }

    /** Return a copy of [visualParams] with [spec] updated to [normalized] (`0f..1f`). */
    fun writeSlider(visualParams: ByteArray, spec: ShapeSliderSpec, normalized: Float): ByteArray {
        val base = if (visualParams.size >= STANDARD_PARAM_COUNT) visualParams.copyOf() else defaultParams().also {
            visualParams.copyInto(it, endIndex = minOf(visualParams.size, it.size))
        }
        base[spec.paramIndex] = (normalized.coerceIn(0f, 1f) * 255f).toInt().coerceIn(0, 255).toByte()
        return base
    }

    /**
     * Compute the avatar bounding-box size (`Size` LLVector3 in `AgentSetAppearance`)
     * from synced visual shape parameters instead of using a static hardcoded size.
     */
    fun computeAvatarSize(visualParams: ByteArray): Vec3 {
        if (visualParams.isEmpty()) return Vec3(0.45f, 0.60f, 1.75f)
        fun normalized(index: Int, defaultValue: Float): Float =
            if (index in visualParams.indices) (visualParams[index].toInt() and 0xFF) / 255f else defaultValue
        fun signed(index: Int, neutral: Float = 0.5f): Float = (normalized(index, neutral) - neutral) * 2f

        val heightNorm = normalized(IDX_HEIGHT, 0.50f)
        val legLen = signed(IDX_LEG_LENGTH)
        val torsoLen = signed(IDX_TORSO_LENGTH)
        val neckLen = signed(IDX_NECK_LENGTH)
        val headSize = signed(IDX_HEAD_SIZE)
        val thickness = signed(IDX_BODY_THICKNESS, 0.45f)
        val fat = signed(IDX_BODY_FAT, 0.25f)
        val shoulders = signed(IDX_SHOULDER_WIDTH)

        val girth = thickness * 0.5f + fat * 0.5f
        val sizeX = (0.45f + girth * 0.08f).coerceIn(0.30f, 0.85f)
        val sizeY = (0.60f + shoulders * 0.10f + girth * 0.06f).coerceIn(0.35f, 1.00f)
        val sizeZ = (1.35f + heightNorm * 0.80f + legLen * 0.14f + torsoLen * 0.10f + neckLen * 0.04f + headSize * 0.04f)
            .coerceIn(0.90f, 2.60f)
        return Vec3(sizeX, sizeY, sizeZ)
    }
}
