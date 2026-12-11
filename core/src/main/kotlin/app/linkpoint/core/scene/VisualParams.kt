package app.linkpoint.core.scene

import app.linkpoint.core.model.WearableType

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

/** User-editable visual parameter slider definition for the Appearance editor UI. */
data class ShapeSliderSpec(
    /** Official `avatar_lad.xml` visual parameter ID serialized in `LLWearable` assets. */
    val id: Int,
    /** Index inside the standard 253-byte `AvatarAppearance.visualParams` payload. */
    val paramIndex: Int,
    val label: String,
    val category: String,
    val defaultNormalized: Float = 0.5f,
    val wearableType: WearableType = WearableType.SHAPE,
    val minValue: Float = 0f,
    val maxValue: Float = 1f,
)

/** Editable texture entry slot exposed for a wearable type in the Appearance editor. */
data class WearableTextureSlotSpec(
    /** TextureEntry index stored in the `textures` section of an `LLWearable` asset. */
    val teIndex: Int,
    val wearableType: WearableType,
    val label: String,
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
        ShapeSliderSpec(33, IDX_HEIGHT, "Height", "Body", 0.50f, WearableType.SHAPE),
        ShapeSliderSpec(34, IDX_BODY_THICKNESS, "Body Thickness", "Body", 0.45f, WearableType.SHAPE),
        ShapeSliderSpec(35, IDX_BODY_FAT, "Body Fat", "Body", 0.25f, WearableType.SHAPE),
        ShapeSliderSpec(36, IDX_SHOULDER_WIDTH, "Shoulder Width", "Torso", 0.50f, WearableType.SHAPE),
        ShapeSliderSpec(38, IDX_TORSO_LENGTH, "Torso Length", "Torso", 0.50f, WearableType.SHAPE),
        ShapeSliderSpec(44, IDX_BREAST_SIZE, "Chest / Breast Size", "Torso", 0.50f, WearableType.SHAPE),
        ShapeSliderSpec(45, IDX_BELLY_SIZE, "Belly Size", "Torso", 0.25f, WearableType.SHAPE),
        ShapeSliderSpec(37, IDX_HIP_WIDTH, "Hip Width", "Legs", 0.50f, WearableType.SHAPE),
        ShapeSliderSpec(46, IDX_BUTT_SIZE, "Butt Size", "Legs", 0.45f, WearableType.SHAPE),
        ShapeSliderSpec(39, IDX_LEG_LENGTH, "Leg Length", "Legs", 0.50f, WearableType.SHAPE),
        ShapeSliderSpec(40, IDX_ARM_LENGTH, "Arm Length", "Arms", 0.50f, WearableType.SHAPE),
        ShapeSliderSpec(41, IDX_HEAD_SIZE, "Head Size", "Head", 0.50f, WearableType.SHAPE),
        ShapeSliderSpec(42, IDX_NECK_LENGTH, "Neck Length", "Head", 0.50f, WearableType.SHAPE),
        ShapeSliderSpec(43, IDX_NECK_THICKNESS, "Neck Thickness", "Head", 0.50f, WearableType.SHAPE),
        ShapeSliderSpec(47, IDX_HAND_SIZE, "Hand Size", "Extremities", 0.50f, WearableType.SHAPE),
        ShapeSliderSpec(48, IDX_FOOT_SIZE, "Foot Size", "Extremities", 0.50f, WearableType.SHAPE),
        ShapeSliderSpec(50, IDX_HOVER, "Hover Height", "Body", 0.50f, WearableType.SHAPE),
    )

    /** Curated Skin wearable sliders (`avatar_lad.xml` Skin Pigment & Facial Detail params). */
    val SKIN_SLIDERS: List<ShapeSliderSpec> = listOf(
        ShapeSliderSpec(110, 70, "Skin Color", "Skin Pigment", 0.42f, WearableType.SKIN),
        ShapeSliderSpec(111, 71, "Rosy Complexion", "Skin Pigment", 0.28f, WearableType.SKIN),
        ShapeSliderSpec(112, 72, "Body Freckles", "Skin Pigment", 0.15f, WearableType.SKIN),
        ShapeSliderSpec(108, 68, "Skin Tone Hue", "Skin Pigment", 0.50f, WearableType.SKIN),
        ShapeSliderSpec(116, 74, "Wrinkles", "Facial Detail", 0.00f, WearableType.SKIN),
        ShapeSliderSpec(117, 75, "Lipstick", "Facial Detail", 0.00f, WearableType.SKIN),
        ShapeSliderSpec(118, 76, "Lipgloss", "Facial Detail", 0.00f, WearableType.SKIN),
        ShapeSliderSpec(119, 77, "Eyeliner", "Facial Detail", 0.00f, WearableType.SKIN),
        ShapeSliderSpec(120, 78, "Blush", "Facial Detail", 0.00f, WearableType.SKIN),
    )

    /** Curated Hair wearable sliders (`avatar_lad.xml` Hair Color & Style params). */
    val HAIR_SLIDERS: List<ShapeSliderSpec> = listOf(
        ShapeSliderSpec(113, 80, "Blonde Hair", "Hair Color", 0.25f, WearableType.HAIR),
        ShapeSliderSpec(114, 81, "Red Hair", "Hair Color", 0.15f, WearableType.HAIR),
        ShapeSliderSpec(115, 82, "White Hair", "Hair Color", 0.00f, WearableType.HAIR),
        ShapeSliderSpec(130, 84, "Hair Volume", "Hair Style", 0.50f, WearableType.HAIR),
        ShapeSliderSpec(131, 85, "Hair Front Length", "Hair Style", 0.50f, WearableType.HAIR),
        ShapeSliderSpec(132, 86, "Hair Back Length", "Hair Style", 0.50f, WearableType.HAIR),
        ShapeSliderSpec(133, 87, "Hair Thickness", "Hair Style", 0.50f, WearableType.HAIR),
        ShapeSliderSpec(134, 88, "Eyebrow Density", "Eyebrows", 0.50f, WearableType.HAIR),
    )

    /** Curated Eyes wearable sliders (`avatar_lad.xml` Eye Color & Lightness params). */
    val EYES_SLIDERS: List<ShapeSliderSpec> = listOf(
        ShapeSliderSpec(98, 62, "Eye Color", "Eye Pigment", 0.50f, WearableType.EYES),
        ShapeSliderSpec(99, 63, "Eye Lightness", "Eye Pigment", 0.50f, WearableType.EYES),
    )

    /** Curated Clothing & BoM layer sliders grouped by wearable type. */
    val CLOTHING_SLIDERS: List<ShapeSliderSpec> = listOf(
        // Shirt
        ShapeSliderSpec(600, 120, "Sleeve Length", "Shirt Fit", 0.50f, WearableType.SHIRT),
        ShapeSliderSpec(601, 121, "Bottom Length", "Shirt Fit", 0.50f, WearableType.SHIRT),
        ShapeSliderSpec(602, 122, "Collar Front", "Shirt Fit", 0.20f, WearableType.SHIRT),
        ShapeSliderSpec(603, 123, "Collar Back", "Shirt Fit", 0.15f, WearableType.SHIRT),
        ShapeSliderSpec(800, 124, "Tint Red", "Color Tint", 1.00f, WearableType.SHIRT),
        ShapeSliderSpec(801, 125, "Tint Green", "Color Tint", 1.00f, WearableType.SHIRT),
        ShapeSliderSpec(802, 126, "Tint Blue", "Color Tint", 1.00f, WearableType.SHIRT),
        // Pants
        ShapeSliderSpec(615, 128, "Pants Length", "Pants Fit", 0.85f, WearableType.PANTS),
        ShapeSliderSpec(616, 129, "Waist Height", "Pants Fit", 0.50f, WearableType.PANTS),
        ShapeSliderSpec(617, 130, "Loose Fit", "Pants Fit", 0.25f, WearableType.PANTS),
        // Shoes
        ShapeSliderSpec(654, 132, "Shoe Height", "Shoes Fit", 0.30f, WearableType.SHOES),
        ShapeSliderSpec(198, 133, "Heel Height", "Shoes Fit", 0.00f, WearableType.SHOES),
        ShapeSliderSpec(503, 134, "Platform Height", "Shoes Fit", 0.00f, WearableType.SHOES),
        // Socks
        ShapeSliderSpec(656, 136, "Socks Length", "Socks Fit", 0.40f, WearableType.SOCKS),
        // Jacket
        ShapeSliderSpec(678, 138, "Jacket Length", "Jacket Fit", 0.65f, WearableType.JACKET),
        ShapeSliderSpec(674, 139, "Sleeve Length", "Jacket Fit", 0.85f, WearableType.JACKET),
        ShapeSliderSpec(675, 140, "Collar Front", "Jacket Fit", 0.25f, WearableType.JACKET),
        ShapeSliderSpec(676, 141, "Collar Back", "Jacket Fit", 0.20f, WearableType.JACKET),
        // Gloves
        ShapeSliderSpec(667, 143, "Glove Length", "Gloves Fit", 0.50f, WearableType.GLOVES),
        ShapeSliderSpec(668, 144, "Finger Length", "Gloves Fit", 1.00f, WearableType.GLOVES),
        // Undershirt
        ShapeSliderSpec(604, 146, "Sleeve Length", "Undershirt Fit", 0.35f, WearableType.UNDERSHIRT),
        ShapeSliderSpec(605, 147, "Bottom Length", "Undershirt Fit", 0.50f, WearableType.UNDERSHIRT),
        ShapeSliderSpec(606, 148, "Collar Front", "Undershirt Fit", 0.25f, WearableType.UNDERSHIRT),
        // Underpants
        ShapeSliderSpec(619, 150, "Underpants Length", "Underpants Fit", 0.30f, WearableType.UNDERPANTS),
        ShapeSliderSpec(620, 151, "Waist Height", "Underpants Fit", 0.45f, WearableType.UNDERPANTS),
        // Skirt
        ShapeSliderSpec(843, 153, "Skirt Length", "Skirt Fit", 0.55f, WearableType.SKIRT),
        ShapeSliderSpec(844, 154, "Slit Front", "Skirt Fit", 0.00f, WearableType.SKIRT),
        ShapeSliderSpec(845, 155, "Slit Back", "Skirt Fit", 0.00f, WearableType.SKIRT),
        ShapeSliderSpec(848, 156, "Poofiness", "Skirt Fit", 0.20f, WearableType.SKIRT),
        // Tattoo
        ShapeSliderSpec(1071, 160, "Tint Red", "Tattoo Tint", 1.00f, WearableType.TATTOO),
        ShapeSliderSpec(1072, 161, "Tint Green", "Tattoo Tint", 1.00f, WearableType.TATTOO),
        ShapeSliderSpec(1073, 162, "Tint Blue", "Tattoo Tint", 1.00f, WearableType.TATTOO),
        // Universal BoM
        ShapeSliderSpec(1200, 166, "Tint Red", "Universal Tint", 1.00f, WearableType.UNIVERSAL),
        ShapeSliderSpec(1201, 167, "Tint Green", "Universal Tint", 1.00f, WearableType.UNIVERSAL),
        ShapeSliderSpec(1202, 168, "Tint Blue", "Universal Tint", 1.00f, WearableType.UNIVERSAL),
        // Physics
        ShapeSliderSpec(1055, 170, "Breast Buoyancy", "Physics", 0.50f, WearableType.PHYSICS),
        ShapeSliderSpec(1056, 171, "Breast Bounce", "Physics", 0.35f, WearableType.PHYSICS),
        ShapeSliderSpec(1059, 172, "Butt Bounce", "Physics", 0.30f, WearableType.PHYSICS),
    )

    /** Combined catalog of all curated sliders across every supported wearable type. */
    val ALL_SLIDERS: List<ShapeSliderSpec> =
        EDITABLE_SLIDERS + SKIN_SLIDERS + HAIR_SLIDERS + EYES_SLIDERS + CLOTHING_SLIDERS

    /** Lookup table from `avatar_lad.xml` visual parameter ID to its [ShapeSliderSpec]. */
    val SLIDER_BY_ID: Map<Int, ShapeSliderSpec> = ALL_SLIDERS.associateBy { it.id }

    private val SLIDERS_BY_WEARABLE: Map<WearableType, List<ShapeSliderSpec>> =
        ALL_SLIDERS.groupBy { it.wearableType }

    /** Editable texture entry slots for each wearable type (`LLAvatarAppearanceDefines` TE indices). */
    val TEXTURE_SLOTS_BY_WEARABLE: Map<WearableType, List<WearableTextureSlotSpec>> = mapOf(
        WearableType.SKIN to listOf(
            WearableTextureSlotSpec(AvatarTextureSlots.HEAD_BODYPAINT, WearableType.SKIN, "Head Texture"),
            WearableTextureSlotSpec(AvatarTextureSlots.UPPER_BODYPAINT, WearableType.SKIN, "Upper Body Texture"),
            WearableTextureSlotSpec(AvatarTextureSlots.LOWER_BODYPAINT, WearableType.SKIN, "Lower Body Texture"),
        ),
        WearableType.HAIR to listOf(
            WearableTextureSlotSpec(AvatarTextureSlots.HAIR, WearableType.HAIR, "Hair Texture"),
        ),
        WearableType.EYES to listOf(
            WearableTextureSlotSpec(AvatarTextureSlots.EYES_IRIS, WearableType.EYES, "Iris Texture"),
        ),
        WearableType.SHIRT to listOf(
            WearableTextureSlotSpec(AvatarTextureSlots.UPPER_SHIRT, WearableType.SHIRT, "Shirt Fabric"),
        ),
        WearableType.PANTS to listOf(
            WearableTextureSlotSpec(AvatarTextureSlots.LOWER_PANTS, WearableType.PANTS, "Pants Fabric"),
        ),
        WearableType.SHOES to listOf(
            WearableTextureSlotSpec(7, WearableType.SHOES, "Shoes Fabric"),
        ),
        WearableType.SOCKS to listOf(
            WearableTextureSlotSpec(13, WearableType.SOCKS, "Socks Fabric"),
        ),
        WearableType.JACKET to listOf(
            WearableTextureSlotSpec(14, WearableType.JACKET, "Upper Jacket Fabric"),
            WearableTextureSlotSpec(15, WearableType.JACKET, "Lower Jacket Fabric"),
        ),
        WearableType.GLOVES to listOf(
            WearableTextureSlotSpec(16, WearableType.GLOVES, "Gloves Fabric"),
        ),
        WearableType.UNDERSHIRT to listOf(
            WearableTextureSlotSpec(17, WearableType.UNDERSHIRT, "Undershirt Fabric"),
        ),
        WearableType.UNDERPANTS to listOf(
            WearableTextureSlotSpec(18, WearableType.UNDERPANTS, "Underpants Fabric"),
        ),
        WearableType.SKIRT to listOf(
            WearableTextureSlotSpec(AvatarTextureSlots.SKIRT, WearableType.SKIRT, "Skirt Fabric"),
        ),
        WearableType.TATTOO to listOf(
            WearableTextureSlotSpec(25, WearableType.TATTOO, "Head Tattoo"),
            WearableTextureSlotSpec(26, WearableType.TATTOO, "Upper Body Tattoo"),
            WearableTextureSlotSpec(27, WearableType.TATTOO, "Lower Body Tattoo"),
        ),
        WearableType.ALPHA to listOf(
            WearableTextureSlotSpec(30, WearableType.ALPHA, "Head Alpha"),
            WearableTextureSlotSpec(29, WearableType.ALPHA, "Upper Body Alpha"),
            WearableTextureSlotSpec(28, WearableType.ALPHA, "Lower Body Alpha"),
            WearableTextureSlotSpec(31, WearableType.ALPHA, "Eye Alpha"),
            WearableTextureSlotSpec(32, WearableType.ALPHA, "Hair Alpha"),
        ),
        WearableType.UNIVERSAL to listOf(
            WearableTextureSlotSpec(33, WearableType.UNIVERSAL, "Head Universal"),
            WearableTextureSlotSpec(34, WearableType.UNIVERSAL, "Upper Body Universal"),
            WearableTextureSlotSpec(35, WearableType.UNIVERSAL, "Lower Body Universal"),
            WearableTextureSlotSpec(36, WearableType.UNIVERSAL, "Skirt Universal"),
            WearableTextureSlotSpec(37, WearableType.UNIVERSAL, "Hair Universal"),
            WearableTextureSlotSpec(38, WearableType.UNIVERSAL, "Eyes Universal"),
            WearableTextureSlotSpec(39, WearableType.UNIVERSAL, "Left Arm Universal"),
            WearableTextureSlotSpec(40, WearableType.UNIVERSAL, "Left Leg Universal"),
            WearableTextureSlotSpec(41, WearableType.UNIVERSAL, "Aux 1 Universal"),
            WearableTextureSlotSpec(42, WearableType.UNIVERSAL, "Aux 2 Universal"),
            WearableTextureSlotSpec(43, WearableType.UNIVERSAL, "Aux 3 Universal"),
        ),
    )

    /** Return all curated sliders for [wearableType]. */
    fun slidersFor(wearableType: WearableType): List<ShapeSliderSpec> =
        SLIDERS_BY_WEARABLE[wearableType].orEmpty()

    /** Return all curated sliders for [wearableType], grouped by display category in declaration order. */
    fun slidersByCategory(wearableType: WearableType): Map<String, List<ShapeSliderSpec>> =
        slidersFor(wearableType).groupBy { it.category }

    /** Return all editable texture entry slots for [wearableType]. */
    fun textureSlotsFor(wearableType: WearableType): List<WearableTextureSlotSpec> =
        TEXTURE_SLOTS_BY_WEARABLE[wearableType].orEmpty()

    /** Build a neutral 253-byte visual-param array with default slider values. */
    fun defaultParams(): ByteArray = ByteArray(STANDARD_PARAM_COUNT) { 128.toByte() }.also { out ->
        for (s in ALL_SLIDERS) {
            if (s.paramIndex in out.indices) {
                out[s.paramIndex] = (s.defaultNormalized * 255f).toInt().coerceIn(0, 255).toByte()
            }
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
