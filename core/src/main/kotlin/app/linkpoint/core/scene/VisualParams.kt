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

    /**
     * Dense joint-indexed scale table (`AvatarRig.JOINTS.size * 3` floats, defaulting to `1f`),
     * or `null` when [jointScales] is empty. Built once per morph so `AvatarRig.computePoseInto`
     * avoids string-keyed map lookups across all 157 joints.
     */
    internal val indexedScales: FloatArray? = if (jointScales.isEmpty()) {
        null
    } else {
        FloatArray(AvatarRig.JOINTS.size * 3) { 1f }.also { out ->
            for ((name, s) in jointScales) {
                val idx = AvatarRig.JOINT_INDEX[name] ?: continue
                val i3 = idx * 3
                out[i3] = s.x
                out[i3 + 1] = s.y
                out[i3 + 2] = s.z
            }
        }
    }

    /**
     * Dense joint-indexed offset table (`AvatarRig.JOINTS.size * 3` floats, defaulting to `0f`),
     * or `null` when [jointOffsets] is empty.
     */
    internal val indexedOffsets: FloatArray? = if (jointOffsets.isEmpty()) {
        null
    } else {
        FloatArray(AvatarRig.JOINTS.size * 3).also { out ->
            for ((name, o) in jointOffsets) {
                val idx = AvatarRig.JOINT_INDEX[name] ?: continue
                val i3 = idx * 3
                out[i3] = o.x
                out[i3 + 1] = o.y
                out[i3 + 2] = o.z
            }
        }
    }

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

    /** Curated slider specs exposed in the Appearance Shape editor. */
    val EDITABLE_SLIDERS: List<ShapeSliderSpec> = listOf(
        ShapeSliderSpec(33, IDX_HEIGHT, "Height", "Body", 0.50f),
        ShapeSliderSpec(34, IDX_BODY_THICKNESS, "Body Thickness", "Body", 0.45f),
        ShapeSliderSpec(35, IDX_BODY_FAT, "Body Fat", "Body", 0.25f),
        ShapeSliderSpec(36, IDX_SHOULDER_WIDTH, "Shoulder Width", "Torso", 0.50f),
        ShapeSliderSpec(38, IDX_TORSO_LENGTH, "Torso Length", "Torso", 0.50f),
        ShapeSliderSpec(44, IDX_BREAST_SIZE, "Chest / Breast Size", "Torso", 0.50f),
        ShapeSliderSpec(45, IDX_BELLY_SIZE, "Belly Size", "Torso", 0.25f),
        ShapeSliderSpec(37, IDX_HIP_WIDTH, "Hip Width", "Legs", 0.50f),
        ShapeSliderSpec(46, IDX_BUTT_SIZE, "Butt Size", "Legs", 0.45f),
        ShapeSliderSpec(39, IDX_LEG_LENGTH, "Leg Length", "Legs", 0.50f),
        ShapeSliderSpec(40, IDX_ARM_LENGTH, "Arm Length", "Arms", 0.50f),
        ShapeSliderSpec(41, IDX_HEAD_SIZE, "Head Size", "Head", 0.50f),
        ShapeSliderSpec(42, IDX_NECK_LENGTH, "Neck Length", "Head", 0.50f),
        ShapeSliderSpec(43, IDX_NECK_THICKNESS, "Neck Thickness", "Head", 0.50f),
        ShapeSliderSpec(47, IDX_HAND_SIZE, "Hand Size", "Extremities", 0.50f),
        ShapeSliderSpec(48, IDX_FOOT_SIZE, "Foot Size", "Extremities", 0.50f),
        ShapeSliderSpec(50, IDX_HOVER, "Hover Height", "Body", 0.50f),
    )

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
