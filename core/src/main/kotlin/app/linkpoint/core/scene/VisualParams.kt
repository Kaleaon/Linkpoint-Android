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
    /** Extra vertical hover offset from the Hover visual param (meters). */
    val extraHoverZ: Float = 0f,
    /** Overall height scale multiplier from the Height visual param (default 1.0). */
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
    val id: Int,
    /** Index inside the standard 253-byte `AvatarAppearance.visualParams` payload. */
    val paramIndex: Int,
    val label: String,
    val category: String,
    val defaultNormalized: Float = 0.5f,
    /** Official Second Life `avatar_lad.xml` parameter ID persisted in `LLWearable` v22 assets. */
    val wearableParamId: Int = id,
    /** Minimum float value in `avatar_lad.xml` for `LLWearable` serialization. */
    val valueMin: Float = 0f,
    /** Maximum float value in `avatar_lad.xml` for `LLWearable` serialization. */
    val valueMax: Float = 1f,
)

/**
 * Maps Second Life's standard `AvatarAppearance` visual parameters (0..255 bytes) into
 * skeletal bone length/offset deltas and fitted-mesh collision-volume scales.
 *
 * Indices follow the official Second Life `avatar_lad.xml` appearance-packet visual param
 * ordering (253 synced wearable params).
 */
object VisualParams {
    const val STANDARD_PARAM_COUNT = 253

    /** Ordered appearance editor category tabs matching desktop viewer shape sections. */
    val SLIDER_CATEGORIES: List<String> = listOf(
        "Body",
        "Torso",
        "Legs",
        "Arms",
        "Head",
        "Eyes",
        "Ears",
        "Nose",
        "Mouth",
        "Chin",
        "Extremities",
    )

    // Key synced visual-param byte indices in AvatarAppearance (avatar_lad.xml order).
    const val IDX_HEIGHT = 25
    const val IDX_BODY_THICKNESS = 26
    const val IDX_BODY_FAT = 101
    const val IDX_SHOULDER_WIDTH = 28
    const val IDX_HIP_WIDTH = 29
    const val IDX_TORSO_LENGTH = 30
    const val IDX_LEG_LENGTH = 125
    const val IDX_ARM_LENGTH = 126
    const val IDX_HEAD_SIZE = 120
    const val IDX_NECK_LENGTH = 148
    const val IDX_NECK_THICKNESS = 121
    const val IDX_BREAST_SIZE = 35
    const val IDX_BELLY_SIZE = 60
    const val IDX_BUTT_SIZE = 165
    const val IDX_HAND_SIZE = 117
    const val IDX_FOOT_SIZE = 85
    const val IDX_WAIST_HEIGHT = 179
    const val IDX_HOVER = 252

    // Head & Facial synced visual-param byte indices (within 0..217).
    const val IDX_EGG_HEAD = 51
    const val IDX_HEAD_STRETCH = 52
    const val IDX_FACE_SHEAR = 53
    const val IDX_HEAD_LENGTH = 54
    const val IDX_FOREHEAD_ANGLE = 55
    const val IDX_BROW_SIZE = 56
    const val IDX_UPPER_CHEEKS = 57
    const val IDX_LOWER_CHEEKS = 58
    const val IDX_CHEEK_BONES = 59

    // Eyes
    const val IDX_EYE_SIZE = 103
    const val IDX_EYE_OPENING = 61
    const val IDX_EYE_SPACING = 62
    const val IDX_OUTER_EYE_CORNER = 63
    const val IDX_INNER_EYE_CORNER = 64
    const val IDX_EYE_DEPTH = 65
    const val IDX_UPPER_EYELID_FOLD = 66
    const val IDX_EYE_BAGS = 67
    const val IDX_PUFFY_EYELIDS = 68
    const val IDX_EYELASH_LENGTH = 69
    const val IDX_EYE_POP = 70

    // Ears
    const val IDX_EAR_SIZE = 71
    const val IDX_EAR_POSITION = 72
    const val IDX_EAR_ANGLE = 73
    const val IDX_EAR_TIPS = 74

    // Nose
    const val IDX_NOSE_SIZE = 75
    const val IDX_NOSE_WIDTH = 76
    const val IDX_NOSTRIL_WIDTH = 77
    const val IDX_NOSTRIL_DIVISION = 78
    const val IDX_NOSE_THICKNESS = 79
    const val IDX_UPPER_BRIDGE = 80
    const val IDX_LOWER_BRIDGE = 81
    const val IDX_BRIDGE_WIDTH = 82
    const val IDX_NOSE_TIP_ANGLE = 83
    const val IDX_NOSE_TIP_SHAPE = 84
    const val IDX_CROOKED_NOSE = 104

    // Mouth
    const val IDX_LIP_WIDTH = 86
    const val IDX_LIP_FULLNESS = 87
    const val IDX_LIP_THICKNESS = 88
    const val IDX_LIP_RATIO = 89
    const val IDX_MOUTH_POSITION = 90
    const val IDX_MOUTH_CORNER = 91
    const val IDX_LIP_CLEFT_DEPTH = 92
    const val IDX_LIP_CLEFT = 93
    const val IDX_SHIFT_MOUTH = 94

    // Chin
    const val IDX_CHIN_ANGLE = 95
    const val IDX_JAW_SHAPE = 96
    const val IDX_CHIN_DEPTH = 97
    const val IDX_JAW_JUT = 98
    const val IDX_JOWLS = 99
    const val IDX_CHIN_CLEFT = 100
    const val IDX_UPPER_CHIN_CLEFT = 105
    const val IDX_DOUBLE_CHIN = 102

    /** Curated slider specs exposed in the Appearance Shape editor, mapped to official `avatar_lad.xml` param IDs. */
    val EDITABLE_SLIDERS: List<ShapeSliderSpec> = listOf(
        // Body
        ShapeSliderSpec(33, IDX_HEIGHT, "Height", "Body", 0.50f, wearableParamId = 33, valueMin = 0f, valueMax = 1f),
        ShapeSliderSpec(34, IDX_BODY_THICKNESS, "Body Thickness", "Body", 0.45f, wearableParamId = 34, valueMin = 0f, valueMax = 1f),
        ShapeSliderSpec(35, IDX_BODY_FAT, "Body Fat", "Body", 0.25f, wearableParamId = 38, valueMin = 0f, valueMax = 1f),
        ShapeSliderSpec(50, IDX_HOVER, "Hover Height", "Body", 0.50f, wearableParamId = 11001, valueMin = -2f, valueMax = 2f),
        // Torso
        ShapeSliderSpec(36, IDX_SHOULDER_WIDTH, "Shoulder Width", "Torso", 0.50f, wearableParamId = 36, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(38, IDX_TORSO_LENGTH, "Torso Length", "Torso", 0.50f, wearableParamId = 649, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(44, IDX_BREAST_SIZE, "Chest / Breast Size", "Torso", 0.50f, wearableParamId = 105, valueMin = 0f, valueMax = 1f),
        ShapeSliderSpec(45, IDX_BELLY_SIZE, "Belly Size", "Torso", 0.25f, wearableParamId = 157, valueMin = 0f, valueMax = 1f),
        ShapeSliderSpec(49, IDX_WAIST_HEIGHT, "Waist Height", "Torso", 0.50f, wearableParamId = 842, valueMin = -1f, valueMax = 1f),
        // Legs
        ShapeSliderSpec(37, IDX_HIP_WIDTH, "Hip Width", "Legs", 0.50f, wearableParamId = 37, valueMin = -0.5f, valueMax = 1.5f),
        ShapeSliderSpec(46, IDX_BUTT_SIZE, "Butt Size", "Legs", 0.45f, wearableParamId = 795, valueMin = 0f, valueMax = 1f),
        ShapeSliderSpec(39, IDX_LEG_LENGTH, "Leg Length", "Legs", 0.50f, wearableParamId = 692, valueMin = -1f, valueMax = 1f),
        // Arms
        ShapeSliderSpec(40, IDX_ARM_LENGTH, "Arm Length", "Arms", 0.50f, wearableParamId = 693, valueMin = -1f, valueMax = 1f),
        // Head
        ShapeSliderSpec(41, IDX_HEAD_SIZE, "Head Size", "Head", 0.50f, wearableParamId = 682, valueMin = -0.5f, valueMax = 1f),
        ShapeSliderSpec(42, IDX_NECK_LENGTH, "Neck Length", "Head", 0.50f, wearableParamId = 756, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(43, IDX_NECK_THICKNESS, "Neck Thickness", "Head", 0.50f, wearableParamId = 683, valueMin = -0.5f, valueMax = 1f),
        ShapeSliderSpec(646, IDX_EGG_HEAD, "Egg Head", "Head", 0.50f, wearableParamId = 646, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(647, IDX_HEAD_STRETCH, "Head Stretch", "Head", 0.50f, wearableParamId = 647, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(662, IDX_FACE_SHEAR, "Face Shear", "Head", 0.50f, wearableParamId = 662, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(773, IDX_HEAD_LENGTH, "Head Length", "Head", 0.50f, wearableParamId = 773, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(629, IDX_FOREHEAD_ANGLE, "Forehead Angle", "Head", 0.50f, wearableParamId = 629, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(1, IDX_BROW_SIZE, "Brow Size", "Head", 0.50f, wearableParamId = 1, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(17, IDX_UPPER_CHEEKS, "Upper Cheeks", "Head", 0.50f, wearableParamId = 17, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(18, IDX_LOWER_CHEEKS, "Lower Cheeks", "Head", 0.50f, wearableParamId = 18, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(659, IDX_CHEEK_BONES, "Cheek Bones", "Head", 0.50f, wearableParamId = 659, valueMin = -1f, valueMax = 1f),
        // Eyes
        ShapeSliderSpec(690, IDX_EYE_SIZE, "Eye Size", "Eyes", 0.50f, wearableParamId = 690, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(23, IDX_EYE_OPENING, "Eye Opening", "Eyes", 0.50f, wearableParamId = 23, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(196, IDX_EYE_SPACING, "Eye Spacing", "Eyes", 0.50f, wearableParamId = 196, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(24, IDX_OUTER_EYE_CORNER, "Outer Eye Corner", "Eyes", 0.50f, wearableParamId = 24, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(88, IDX_INNER_EYE_CORNER, "Inner Eye Corner", "Eyes", 0.50f, wearableParamId = 88, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(769, IDX_EYE_DEPTH, "Eye Depth", "Eyes", 0.50f, wearableParamId = 769, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(21, IDX_UPPER_EYELID_FOLD, "Upper Eyelid Fold", "Eyes", 0.50f, wearableParamId = 21, valueMin = 0f, valueMax = 1f),
        ShapeSliderSpec(22, IDX_EYE_BAGS, "Eye Bags", "Eyes", 0.00f, wearableParamId = 22, valueMin = 0f, valueMax = 1f),
        ShapeSliderSpec(765, IDX_PUFFY_EYELIDS, "Puffy Eyelids", "Eyes", 0.00f, wearableParamId = 765, valueMin = 0f, valueMax = 1f),
        ShapeSliderSpec(518, IDX_EYELASH_LENGTH, "Eyelash Length", "Eyes", 0.50f, wearableParamId = 518, valueMin = 0f, valueMax = 1f),
        ShapeSliderSpec(664, IDX_EYE_POP, "Eye Pop", "Eyes", 0.50f, wearableParamId = 664, valueMin = -1f, valueMax = 1f),
        // Ears
        ShapeSliderSpec(795, IDX_EAR_SIZE, "Ear Size", "Ears", 0.50f, wearableParamId = 35, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(15, IDX_EAR_POSITION, "Ear Position", "Ears", 0.50f, wearableParamId = 15, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(796, IDX_EAR_ANGLE, "Ear Angle", "Ears", 0.50f, wearableParamId = 796, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(799, IDX_EAR_TIPS, "Ear Tips", "Ears", 0.00f, wearableParamId = 799, valueMin = 0f, valueMax = 1f),
        // Nose
        ShapeSliderSpec(2, IDX_NOSE_SIZE, "Nose Size", "Nose", 0.50f, wearableParamId = 2, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(517, IDX_NOSE_WIDTH, "Nose Width", "Nose", 0.50f, wearableParamId = 517, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(19, IDX_NOSTRIL_WIDTH, "Nostril Width", "Nose", 0.50f, wearableParamId = 19, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(515, IDX_NOSTRIL_DIVISION, "Nostril Division", "Nose", 0.50f, wearableParamId = 515, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(758, IDX_NOSE_THICKNESS, "Nose Thickness", "Nose", 0.50f, wearableParamId = 758, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(759, IDX_UPPER_BRIDGE, "Upper Bridge", "Nose", 0.50f, wearableParamId = 759, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(760, IDX_LOWER_BRIDGE, "Lower Bridge", "Nose", 0.50f, wearableParamId = 760, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(761, IDX_BRIDGE_WIDTH, "Bridge Width", "Nose", 0.50f, wearableParamId = 761, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(762, IDX_NOSE_TIP_ANGLE, "Nose Tip Angle", "Nose", 0.50f, wearableParamId = 762, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(763, IDX_NOSE_TIP_SHAPE, "Nose Tip Shape", "Nose", 0.50f, wearableParamId = 763, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(656, IDX_CROOKED_NOSE, "Crooked Nose", "Nose", 0.50f, wearableParamId = 656, valueMin = -1f, valueMax = 1f),
        // Mouth
        ShapeSliderSpec(155, IDX_LIP_WIDTH, "Lip Width", "Mouth", 0.50f, wearableParamId = 155, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(505, IDX_LIP_FULLNESS, "Lip Fullness", "Mouth", 0.50f, wearableParamId = 505, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(506, IDX_LIP_THICKNESS, "Lip Thickness", "Mouth", 0.50f, wearableParamId = 506, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(764, IDX_LIP_RATIO, "Lip Ratio", "Mouth", 0.50f, wearableParamId = 764, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(507, IDX_MOUTH_POSITION, "Mouth Position", "Mouth", 0.50f, wearableParamId = 507, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(653, IDX_MOUTH_CORNER, "Mouth Corner", "Mouth", 0.50f, wearableParamId = 653, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(766, IDX_LIP_CLEFT_DEPTH, "Lip Cleft Depth", "Mouth", 0.50f, wearableParamId = 766, valueMin = 0f, valueMax = 1f),
        ShapeSliderSpec(767, IDX_LIP_CLEFT, "Lip Cleft", "Mouth", 0.50f, wearableParamId = 767, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(663, IDX_SHIFT_MOUTH, "Shift Mouth", "Mouth", 0.50f, wearableParamId = 663, valueMin = -1f, valueMax = 1f),
        // Chin
        ShapeSliderSpec(7, IDX_CHIN_ANGLE, "Chin Angle", "Chin", 0.50f, wearableParamId = 7, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(665, IDX_JAW_SHAPE, "Jaw Shape", "Chin", 0.50f, wearableParamId = 665, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(185, IDX_CHIN_DEPTH, "Chin Depth", "Chin", 0.50f, wearableParamId = 185, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(768, IDX_JAW_JUT, "Jaw Jut", "Chin", 0.50f, wearableParamId = 768, valueMin = -1f, valueMax = 1f),
        ShapeSliderSpec(12, IDX_JOWLS, "Jowls", "Chin", 0.00f, wearableParamId = 12, valueMin = 0f, valueMax = 1f),
        ShapeSliderSpec(13, IDX_CHIN_CLEFT, "Chin Cleft", "Chin", 0.00f, wearableParamId = 13, valueMin = 0f, valueMax = 1f),
        ShapeSliderSpec(14, IDX_UPPER_CHIN_CLEFT, "Upper Chin Cleft", "Chin", 0.00f, wearableParamId = 14, valueMin = 0f, valueMax = 1f),
        ShapeSliderSpec(16, IDX_DOUBLE_CHIN, "Double Chin", "Chin", 0.00f, wearableParamId = 16, valueMin = 0f, valueMax = 1f),
        // Extremities
        ShapeSliderSpec(47, IDX_HAND_SIZE, "Hand Size", "Extremities", 0.50f, wearableParamId = 675, valueMin = 0f, valueMax = 1f),
        ShapeSliderSpec(48, IDX_FOOT_SIZE, "Foot Size", "Extremities", 0.50f, wearableParamId = 5150, valueMin = 0f, valueMax = 1f),
    )

    /** Return all editable sliders belonging to [category]. */
    fun slidersForCategory(category: String): List<ShapeSliderSpec> =
        EDITABLE_SLIDERS.filter { it.category == category }

    /** Convert a normalized `0f..1f` slider position to its `avatar_lad.xml` float value. */
    fun normalizedToWearableFloat(spec: ShapeSliderSpec, normalized: Float): Float {
        val clamped = normalized.coerceIn(0f, 1f)
        return spec.valueMin + clamped * (spec.valueMax - spec.valueMin)
    }

    /** Convert an `avatar_lad.xml` float value to a normalized `0f..1f` slider position. */
    fun wearableFloatToNormalized(spec: ShapeSliderSpec, value: Float): Float {
        val span = spec.valueMax - spec.valueMin
        if (span <= 0f || !value.isFinite()) return spec.defaultNormalized
        return ((value - spec.valueMin) / span).coerceIn(0f, 1f)
    }

    /** Build a neutral 253-byte visual-param array with default slider values. */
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
        val heightScale = if (kotlin.math.abs(height) < 0.005f) {
            1f
        } else {
            (1f + height * 0.25f).coerceIn(0.75f, 1.25f)
        }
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
        val hover = signed(IDX_HOVER)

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

        // Core structural bone offsets (torso/leg/arm/neck/shoulder proportions)
        if (torsoLen != 0f) {
            addOffset("mTorso", 0f, 0f, torsoLen * 0.04f)
            addOffset("mChest", 0f, 0f, torsoLen * 0.06f)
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
        setScale("PELVIS", 1f + girth + butt * 0.14f, 1f + girth + hips * 0.28f, 1f)
        setScale("BUTT", 1f + butt * 0.38f + fat * 0.18f, 1f + hips * 0.24f + butt * 0.22f, 1f + butt * 0.18f)
        setScale("BELLY", 1f + belly * 0.42f + fat * 0.26f, 1f + girth + belly * 0.22f, 1f + torsoLen * 0.12f)
        setScale("LOWER_BACK", 1f + girth * 0.8f, 1f + girth + hips * 0.14f, 1f + torsoLen * 0.10f)
        setScale("LEFT_HANDLE", 1f + fat * 0.35f, 1f + fat * 0.40f + hips * 0.15f, 1f)
        setScale("RIGHT_HANDLE", 1f + fat * 0.35f, 1f + fat * 0.40f + hips * 0.15f, 1f)
        setScale("CHEST", 1f + girth + breast * 0.14f, 1f + girth + shoulders * 0.24f, 1f + torsoLen * 0.12f)
        setScale("UPPER_BACK", 1f + girth * 0.8f, 1f + girth + shoulders * 0.24f, 1f + torsoLen * 0.12f)
        val pecS = 1f + breast * 0.48f + fat * 0.12f
        setScale("LEFT_PEC", pecS, pecS, pecS)
        setScale("RIGHT_PEC", pecS, pecS, pecS)
        setScale("L_CLAVICLE", 1f + girth * 0.5f, 1f + shoulders * 0.25f, 1f)
        setScale("R_CLAVICLE", 1f + girth * 0.5f, 1f + shoulders * 0.25f, 1f)

        val armGirth = 1f + thickness * 0.22f + fat * 0.20f
        setScale("L_UPPER_ARM", armGirth, 1f + armLen * 0.15f, armGirth)
        setScale("R_UPPER_ARM", armGirth, 1f + armLen * 0.15f, armGirth)
        setScale("L_LOWER_ARM", armGirth, 1f + armLen * 0.15f, armGirth)
        setScale("R_LOWER_ARM", armGirth, 1f + armLen * 0.15f, armGirth)

        val legGirth = 1f + thickness * 0.24f + fat * 0.22f + hips * 0.10f
        setScale("L_UPPER_LEG", legGirth, legGirth, 1f + legLen * 0.16f)
        setScale("R_UPPER_LEG", legGirth, legGirth, 1f + legLen * 0.16f)
        setScale("L_LOWER_LEG", legGirth * 0.96f, legGirth * 0.96f, 1f + legLen * 0.14f)
        setScale("R_LOWER_LEG", legGirth * 0.96f, legGirth * 0.96f, 1f + legLen * 0.14f)

        return AvatarShapeMorph(
            jointScales = scales,
            jointOffsets = offsets,
            extraHoverZ = if (kotlin.math.abs(hover) < 0.005f) 0f else (hover * 2.0f).coerceIn(-2.0f, 2.0f),
            heightScale = heightScale,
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
