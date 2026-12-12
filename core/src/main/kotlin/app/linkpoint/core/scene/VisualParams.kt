package app.linkpoint.core.scene

import app.linkpoint.core.model.WearableType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Decoded skeletal & collision-volume shape morphs produced from Second Life's
 * `AvatarAppearance` `VisualParam` byte array (`avatar_lad.xml`).
 *
 * Collision-volume scales (`PELVIS`, `CHEST`, `BELLY`, `BUTT`, `LEFT_PEC`, `RIGHT_PEC`,
 * `L_UPPER_LEG`, etc.) directly drive fitted-mesh clothing (Maitreya, Legacy, Belleza,
 * Signature, etc.), while bone length/offset multipliers shape both the system body,
 * rigged skeleton hierarchy, and Bento facial bones (`mFace*`).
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

/** User-editable visual parameter slider definition for the Appearance editor UI. */
data class ShapeSliderSpec(
    /** Official Second Life `avatar_lad.xml` visual parameter ID serialized in `LLWearable` assets. */
    val id: Int,
    /** Transmitted byte index inside the standard 249-byte `AvatarAppearance.visualParams` payload. */
    val paramIndex: Int,
    val label: String,
    val category: String,
    val defaultNormalized: Float = 0.5f,
    val wearableType: WearableType = WearableType.SHAPE,
    val minValue: Float = 0f,
    val maxValue: Float = 1f,
    val sex: String? = null,
    /** Official Second Life `avatar_lad.xml` parameter ID persisted in `LLWearable` v22 assets. */
    val wearableParamId: Int = id,
    /** Minimum float value in `avatar_lad.xml` for `LLWearable` serialization. */
    val valueMin: Float = 0f,
    /** Maximum float value in `avatar_lad.xml` for `LLWearable` serialization. */
    val valueMax: Float = 1f,
)

/** Editable texture entry slot exposed for a wearable type in the Appearance editor. */
data class WearableTextureSlotSpec(
    /** TextureEntry index stored in the `textures` section of an `LLWearable` asset. */
    val teIndex: Int,
    val wearableType: WearableType,
    val label: String,
)

@Serializable
private data class ShapeParamsTableJson(
    val schemaVersion: Int = 1,
    val wireParamCount: Int = 249,
    val categories: List<String> = emptyList(),
    val wireParams: List<WireParamJson> = emptyList(),
    val sliders: List<SliderJson> = emptyList(),
    val drivers: List<DriverJson> = emptyList(),
    val skeletonMorphs: List<SkeletonMorphJson> = emptyList(),
    val volumeMorphs: List<VolumeMorphJson> = emptyList(),
)

@Serializable
private data class WireParamJson(
    val wireIndex: Int,
    val id: Int,
    val min: Float,
    val max: Float,
    val default: Float,
    val sex: String? = null,
)

@Serializable
private data class SliderJson(
    val id: Int,
    val wireIndex: Int,
    val label: String,
    val category: String,
    val editGroup: String = "",
    val defaultNormalized: Float = 0.5f,
    val sex: String? = null,
)

@Serializable
private data class DriverJson(
    val driverId: Int,
    val drivenId: Int,
    val min1: Float,
    val max1: Float,
    val max2: Float,
    val min2: Float,
    val drivenMin: Float,
    val drivenMax: Float,
    val drivenDefault: Float,
    val drivenSex: String? = null,
)

@Serializable
private data class BoneDeltaJson(
    val name: String,
    val scale: List<Float>? = null,
    val offset: List<Float>? = null,
)

@Serializable
private data class SkeletonMorphJson(
    val paramId: Int,
    val sex: String? = null,
    val bones: List<BoneDeltaJson> = emptyList(),
)

@Serializable
private data class VolumeDeltaJson(
    val name: String,
    val scale: List<Float>? = null,
    val pos: List<Float>? = null,
)

@Serializable
private data class VolumeMorphJson(
    val paramId: Int,
    val sex: String? = null,
    val volumes: List<VolumeDeltaJson> = emptyList(),
)

private class CompiledBoneDelta(
    val name: String,
    val sx: Float,
    val sy: Float,
    val sz: Float,
    val hasScale: Boolean,
    val ox: Float,
    val oy: Float,
    val oz: Float,
    val hasOffset: Boolean,
)

private class CompiledSkeletonMorph(
    val sex: String?,
    val bones: Array<CompiledBoneDelta>,
)

private class CompiledVolumeDelta(
    val name: String,
    val sx: Float,
    val sy: Float,
    val sz: Float,
    val hasScale: Boolean,
    val px: Float,
    val py: Float,
    val pz: Float,
    val hasPos: Boolean,
)

private class CompiledVolumeMorph(
    val sex: String?,
    val volumes: Array<CompiledVolumeDelta>,
)

private class CompiledActiveParam(
    val wire: WireParamJson,
    val directSkeleton: CompiledSkeletonMorph?,
    val directVolume: CompiledVolumeMorph?,
    val drivers: Array<DriverJson>,
)

private class CompiledShapeTable(
    val categories: List<String>,
    val sliders: List<ShapeSliderSpec>,
    val defaultBytes: ByteArray,
    val transmittedParamIds: IntArray,
    val wireIndexById: Map<Int, Int>,
    val wireParamById: Map<Int, WireParamJson>,
    val maleParam: WireParamJson?,
    val activeParams: Array<CompiledActiveParam>,
    val skeletonByParamId: Map<Int, CompiledSkeletonMorph>,
    val volumeByParamId: Map<Int, CompiledVolumeMorph>,
)

/**
 * Maps Second Life's standard `AvatarAppearance` visual parameters (0..255 bytes) into
 * skeletal bone length/offset deltas (including all 46 Bento `mFace*` joints) and
 * fitted-mesh collision-volume scales/offsets (all 24 driven collision volumes).
 *
 * Indices follow the official Second Life `avatar_lad.xml` ID-sorted `group="0"` wire
 * ordering (249 synced visual params, `0..248`).
 */
object VisualParams {
    const val STANDARD_PARAM_COUNT = 249

    /** Official `avatar_lad.xml` transmitted visual parameter IDs in wire order (`0..248`). */
    val TRANSMITTED_PARAM_IDS: IntArray get() = table.transmittedParamIds

    /** Return the wire byte index for an official `avatar_lad.xml` parameter [paramId], or -1 if absent. */
    fun wireIndexForParamId(paramId: Int): Int = table.wireIndexById[paramId] ?: -1

    // Exact ID-sorted group="0" wire indices from official avatar_lad.xml.
    const val IDX_HEIGHT = 25 // id=33
    const val IDX_BODY_THICKNESS = 26 // id=34
    const val IDX_SHOULDER_WIDTH = 28 // id=36
    const val IDX_HIP_WIDTH = 29 // id=37
    const val IDX_TORSO_LENGTH = 30 // id=38
    const val IDX_MALE = 31 // id=80
    const val IDX_BREAST_SIZE = 35 // id=105
    const val IDX_BELLY_SIZE = 60 // id=157
    const val IDX_BREAST_BUOYANCY = 80 // id=507
    const val IDX_FOOT_SIZE = 84 // id=515
    const val IDX_BODY_FAT = 100 // id=637
    const val IDX_EGG_HEAD = 102 // id=646
    const val IDX_HAND_SIZE = 116 // id=675
    const val IDX_LOVE_HANDLES = 117 // id=676
    const val IDX_HEAD_SIZE = 119 // id=682
    const val IDX_NECK_THICKNESS = 120 // id=683
    const val IDX_BREAST_CLEAVAGE = 121 // id=684
    const val IDX_PECTORALS = 122 // id=685
    const val IDX_LEG_LENGTH = 124 // id=692
    const val IDX_ARM_LENGTH = 125 // id=693
    const val IDX_SADDLEBAGS = 144 // id=753
    const val IDX_NECK_LENGTH = 147 // id=756
    const val IDX_BUTT_SIZE = 164 // id=795
    const val IDX_KNEE_ANGLE = 199 // id=841
    const val IDX_HIP_LENGTH = 200 // id=842
    const val IDX_WAIST_HEIGHT = IDX_HIP_LENGTH // id=842 (Hip Length / Waist Height)
    const val IDX_PACKAGE = 209 // id=879
    const val IDX_HOVER = 248 // id=11001
    const val PARAM_ID_HOVER = 11001

    private const val RESOURCE_PATH = "avatar/shape_params.json"
    private val JSON = Json { ignoreUnknownKeys = true }
    private val ONE = Vec3(1f, 1f, 1f)

    /** Default avatar bounding-box size (width, depth, height in meters) when height param is unavailable. */
    val DEFAULT_AVATAR_SIZE = Vec3(0.45f, 0.6f, 1.75f)

    private val table: CompiledShapeTable by lazy { loadTable() }

    private fun nonShapeSlider(
        id: Int,
        label: String,
        category: String,
        defaultNormalized: Float,
        wearableType: WearableType,
    ): ShapeSliderSpec {
        val wp = table.wireParamById[id]
        val min = wp?.min ?: 0f
        val max = wp?.max ?: 1f
        return ShapeSliderSpec(
            id = id,
            paramIndex = wp?.wireIndex ?: -1,
            label = label,
            category = category,
            defaultNormalized = defaultNormalized,
            wearableType = wearableType,
            minValue = min,
            maxValue = max,
            sex = wp?.sex,
            wearableParamId = id,
            valueMin = min,
            valueMax = max,
        )
    }

    /** Curated Skin wearable sliders (`avatar_lad.xml` Skin Pigment & Facial Detail params). */
    val SKIN_SLIDERS: List<ShapeSliderSpec> by lazy {
        listOf(
            nonShapeSlider(110, "Skin Color", "Skin Pigment", 0.42f, WearableType.SKIN),
            nonShapeSlider(111, "Rosy Complexion", "Skin Pigment", 0.28f, WearableType.SKIN),
            nonShapeSlider(112, "Body Freckles", "Skin Pigment", 0.15f, WearableType.SKIN),
            nonShapeSlider(108, "Skin Tone Hue", "Skin Pigment", 0.50f, WearableType.SKIN),
            nonShapeSlider(116, "Wrinkles", "Facial Detail", 0.00f, WearableType.SKIN),
            nonShapeSlider(117, "Lipstick", "Facial Detail", 0.00f, WearableType.SKIN),
            nonShapeSlider(118, "Lipgloss", "Facial Detail", 0.00f, WearableType.SKIN),
            nonShapeSlider(119, "Eyeliner", "Facial Detail", 0.00f, WearableType.SKIN),
            nonShapeSlider(120, "Blush", "Facial Detail", 0.00f, WearableType.SKIN),
        )
    }

    /** Curated Hair wearable sliders (`avatar_lad.xml` Hair Color & Style params). */
    val HAIR_SLIDERS: List<ShapeSliderSpec> by lazy {
        listOf(
            nonShapeSlider(113, "Blonde Hair", "Hair Color", 0.25f, WearableType.HAIR),
            nonShapeSlider(114, "Red Hair", "Hair Color", 0.15f, WearableType.HAIR),
            nonShapeSlider(115, "White Hair", "Hair Color", 0.00f, WearableType.HAIR),
            nonShapeSlider(130, "Hair Volume", "Hair Style", 0.50f, WearableType.HAIR),
            nonShapeSlider(131, "Hair Front Length", "Hair Style", 0.50f, WearableType.HAIR),
            nonShapeSlider(132, "Hair Back Length", "Hair Style", 0.50f, WearableType.HAIR),
            nonShapeSlider(133, "Hair Thickness", "Hair Style", 0.50f, WearableType.HAIR),
            nonShapeSlider(134, "Eyebrow Density", "Eyebrows", 0.50f, WearableType.HAIR),
        )
    }

    /** Curated Eyes wearable sliders (`avatar_lad.xml` Eye Color & Lightness params). */
    val EYES_SLIDERS: List<ShapeSliderSpec> by lazy {
        listOf(
            nonShapeSlider(98, "Eye Color", "Eye Pigment", 0.50f, WearableType.EYES),
            nonShapeSlider(99, "Eye Lightness", "Eye Pigment", 0.50f, WearableType.EYES),
        )
    }

    /** Curated Clothing & BoM layer sliders grouped by wearable type. */
    val CLOTHING_SLIDERS: List<ShapeSliderSpec> by lazy {
        listOf(
            // Shirt
            nonShapeSlider(600, "Sleeve Length", "Shirt Fit", 0.50f, WearableType.SHIRT),
            nonShapeSlider(601, "Bottom Length", "Shirt Fit", 0.50f, WearableType.SHIRT),
            nonShapeSlider(602, "Collar Front", "Shirt Fit", 0.20f, WearableType.SHIRT),
            nonShapeSlider(603, "Collar Back", "Shirt Fit", 0.15f, WearableType.SHIRT),
            nonShapeSlider(800, "Tint Red", "Color Tint", 1.00f, WearableType.SHIRT),
            nonShapeSlider(801, "Tint Green", "Color Tint", 1.00f, WearableType.SHIRT),
            nonShapeSlider(802, "Tint Blue", "Color Tint", 1.00f, WearableType.SHIRT),
            // Pants
            nonShapeSlider(615, "Pants Length", "Pants Fit", 0.85f, WearableType.PANTS),
            nonShapeSlider(616, "Waist Height", "Pants Fit", 0.50f, WearableType.PANTS),
            nonShapeSlider(617, "Loose Fit", "Pants Fit", 0.25f, WearableType.PANTS),
            // Shoes
            nonShapeSlider(654, "Shoe Height", "Shoes Fit", 0.30f, WearableType.SHOES),
            nonShapeSlider(198, "Heel Height", "Shoes Fit", 0.00f, WearableType.SHOES),
            nonShapeSlider(503, "Platform Height", "Shoes Fit", 0.00f, WearableType.SHOES),
            // Jacket
            nonShapeSlider(674, "Sleeve Length", "Jacket Fit", 0.85f, WearableType.JACKET),
            // Gloves
            nonShapeSlider(667, "Glove Length", "Gloves Fit", 0.50f, WearableType.GLOVES),
            nonShapeSlider(668, "Finger Length", "Gloves Fit", 1.00f, WearableType.GLOVES),
            // Undershirt
            nonShapeSlider(604, "Sleeve Length", "Undershirt Fit", 0.35f, WearableType.UNDERSHIRT),
            nonShapeSlider(605, "Bottom Length", "Undershirt Fit", 0.50f, WearableType.UNDERSHIRT),
            nonShapeSlider(606, "Collar Front", "Undershirt Fit", 0.25f, WearableType.UNDERSHIRT),
            // Underpants
            nonShapeSlider(619, "Underpants Length", "Underpants Fit", 0.30f, WearableType.UNDERPANTS),
            nonShapeSlider(620, "Waist Height", "Underpants Fit", 0.45f, WearableType.UNDERPANTS),
            // Skirt
            nonShapeSlider(843, "Skirt Length", "Skirt Fit", 0.55f, WearableType.SKIRT),
            nonShapeSlider(844, "Slit Front", "Skirt Fit", 0.00f, WearableType.SKIRT),
            nonShapeSlider(845, "Slit Back", "Skirt Fit", 0.00f, WearableType.SKIRT),
            nonShapeSlider(848, "Poofiness", "Skirt Fit", 0.20f, WearableType.SKIRT),
            // Tattoo
            nonShapeSlider(1071, "Tint Red", "Tattoo Tint", 1.00f, WearableType.TATTOO),
            nonShapeSlider(1072, "Tint Green", "Tattoo Tint", 1.00f, WearableType.TATTOO),
            nonShapeSlider(1073, "Tint Blue", "Tattoo Tint", 1.00f, WearableType.TATTOO),
            // Universal BoM
            nonShapeSlider(1200, "Tint Red", "Universal Tint", 1.00f, WearableType.UNIVERSAL),
            nonShapeSlider(1201, "Tint Green", "Universal Tint", 1.00f, WearableType.UNIVERSAL),
            nonShapeSlider(1202, "Tint Blue", "Universal Tint", 1.00f, WearableType.UNIVERSAL),
            // Physics
            nonShapeSlider(1055, "Breast Buoyancy", "Physics", 0.50f, WearableType.PHYSICS),
            nonShapeSlider(1056, "Breast Bounce", "Physics", 0.35f, WearableType.PHYSICS),
            nonShapeSlider(1059, "Butt Bounce", "Physics", 0.30f, WearableType.PHYSICS),
        )
    }

    /** Combined catalog of all curated sliders across every supported wearable type. */
    val ALL_SLIDERS: List<ShapeSliderSpec> by lazy {
        EDITABLE_SLIDERS + SKIN_SLIDERS + HAIR_SLIDERS + EYES_SLIDERS + CLOTHING_SLIDERS
    }

    /** Lookup table from `avatar_lad.xml` visual parameter ID to its [ShapeSliderSpec]. */
    val SLIDER_BY_ID: Map<Int, ShapeSliderSpec> by lazy {
        buildMap(ALL_SLIDERS.size) {
            for (spec in ALL_SLIDERS) {
                putIfAbsent(spec.id, spec)
            }
        }
    }

    private val SLIDERS_BY_WEARABLE: Map<WearableType, List<ShapeSliderSpec>> by lazy {
        ALL_SLIDERS.groupBy { it.wearableType }
    }

    private val SLIDERS_BY_WEARABLE_AND_ID: Map<WearableType, Map<Int, ShapeSliderSpec>> by lazy {
        SLIDERS_BY_WEARABLE.mapValues { (_, specs) -> specs.associateBy { it.id } }
    }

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
    fun slidersFor(wearableType: WearableType): List<ShapeSliderSpec> = SLIDERS_BY_WEARABLE[wearableType].orEmpty()

    /** Return the curated slider for [wearableType] matching [paramId], or null if absent. */
    fun sliderFor(wearableType: WearableType, paramId: Int): ShapeSliderSpec? = SLIDERS_BY_WEARABLE_AND_ID[wearableType]?.get(paramId)

    /** Return all curated sliders for [wearableType], grouped by display category in declaration order. */
    fun slidersByCategory(wearableType: WearableType): Map<String, List<ShapeSliderSpec>> = slidersFor(wearableType).groupBy { it.category }

    /** Return all editable texture entry slots for [wearableType]. */
    fun textureSlotsFor(wearableType: WearableType): List<WearableTextureSlotSpec> = TEXTURE_SLOTS_BY_WEARABLE[wearableType].orEmpty()

    /** Ordered shape editor categories (`Body`, `Torso`, `Legs`, `Head`, `Eyes`, `Ears`, `Nose`, `Mouth`, `Chin`). */
    val SHAPE_CATEGORIES: List<String> get() = table.categories

    /** Alias for [SHAPE_CATEGORIES] for appearance editor callers. */
    val SLIDER_CATEGORIES: List<String> get() = SHAPE_CATEGORIES

    /** All 83 `wearable="shape"` slider specs from `avatar_lad.xml` for the Appearance Shape editor. */
    val EDITABLE_SLIDERS: List<ShapeSliderSpec> get() = table.sliders

    /** Return all editable sliders belonging to [category]. */
    fun slidersForCategory(category: String): List<ShapeSliderSpec> = EDITABLE_SLIDERS.filter { it.category == category }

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

    /** Build a neutral 249-byte visual-param array initialized to `avatar_lad.xml` default values. */
    fun defaultParams(): ByteArray = table.defaultBytes.copyOf()

    /**
     * Estimate avatar bounding-box `Size` (width, depth, height in meters) for `AgentSetAppearance`
     * from [IDX_HEIGHT] (0..255 mapped to 1.10m..2.40m, neutral 0.50 -> 1.75m), falling back to
     * [DEFAULT_AVATAR_SIZE] when [IDX_HEIGHT] is absent.
     */
    fun estimateAvatarSize(visualParams: ByteArray): Vec3 {
        if (IDX_HEIGHT !in visualParams.indices) return DEFAULT_AVATAR_SIZE
        val normalized = (visualParams[IDX_HEIGHT].toInt() and 0xFF) / 255f
        val heightMeters = 1.10f + normalized * 1.30f
        return Vec3(DEFAULT_AVATAR_SIZE.x, DEFAULT_AVATAR_SIZE.y, heightMeters)
    }

    /** Return true when [visualParams] indicates a male avatar (`IDX_MALE`, id=80 >= 0.5). */
    fun isMaleAvatar(visualParams: ByteArray): Boolean {
        val maleParam = table.maleParam
        val maleWeight = if (maleParam != null) wireWeight(visualParams, maleParam) else 0f
        return maleWeight >= 0.5f
    }

    /** Return true when [spec] applies to an avatar with sex [isMale]. */
    fun matchesAvatarSex(spec: ShapeSliderSpec, isMale: Boolean): Boolean = matchesSex(spec.sex, isMale)

    /** Filter [sliders] to those applicable to an avatar with sex [isMale]. */
    fun filterSlidersForSex(sliders: List<ShapeSliderSpec>, isMale: Boolean): List<ShapeSliderSpec> = sliders.filter { matchesSex(it.sex, isMale) }

    /** Filter [sliders] to those applicable to the avatar sex encoded in [visualParams]. */
    fun filterSlidersForParams(sliders: List<ShapeSliderSpec>, visualParams: ByteArray): List<ShapeSliderSpec> = filterSlidersForSex(sliders, isMaleAvatar(visualParams))

    /**
     * Compute the avatar hover-height Z offset in meters from the `Hover` visual parameter
     * ([IDX_HOVER], `id = 11001`, range `-2.0f..+2.0f`, neutral `0.0f`).
     * Returns `0f` when [IDX_HOVER] is absent or at the neutral midpoint (`127`/`128`).
     */
    fun hoverHeightZ(visualParams: ByteArray): Float {
        if (IDX_HOVER !in visualParams.indices) return 0f
        val rawByte = visualParams[IDX_HOVER].toInt() and 0xFF
        if (rawByte == 127 || rawByte == 128) return 0f
        val normalized = rawByte / 255f
        return (-2.0f + normalized * 4.0f).coerceIn(-2.0f, 2.0f)
    }

    /**
     * Resolve the live preview `hoverHeight` vector after a slider edit or reset.
     *
     * When [editedSpec] is the `Hover` slider ([IDX_HOVER] / [PARAM_ID_HOVER]) or `null`
     * (e.g. Revert / Reset Neutral), recomputes Z from [visualParams]. When another slider
     * is edited, preserves [previousHoverHeight] so unrelated edits do not clobber hover height.
     */
    fun resolvePreviewHoverHeight(
        editedSpec: ShapeSliderSpec?,
        visualParams: ByteArray,
        previousHoverHeight: Vec3 = Vec3.ZERO,
    ): Vec3 {
        if (editedSpec != null && editedSpec.paramIndex != IDX_HOVER && editedSpec.id != PARAM_ID_HOVER) {
            return previousHoverHeight
        }
        return Vec3(previousHoverHeight.x, previousHoverHeight.y, hoverHeightZ(visualParams))
    }

    /** Decode a [visualParams] byte array of any length into an [AvatarShapeMorph]. */
    fun decode(visualParams: ByteArray): AvatarShapeMorph {
        if (visualParams.isEmpty()) return AvatarShapeMorph.IDENTITY

        val tbl = table
        val isMale = isMaleAvatar(visualParams)

        val scaleDeltas = HashMap<String, FloatArray>(64)
        val offsetDeltas = HashMap<String, FloatArray>(64)

        fun addScale(name: String, dx: Float, dy: Float, dz: Float) {
            val acc = scaleDeltas.getOrPut(name) { FloatArray(3) }
            acc[0] += dx
            acc[1] += dy
            acc[2] += dz
        }

        fun addOffset(name: String, dx: Float, dy: Float, dz: Float) {
            val acc = offsetDeltas.getOrPut(name) { FloatArray(3) }
            acc[0] += dx
            acc[1] += dy
            acc[2] += dz
        }

        fun applySkeleton(morph: CompiledSkeletonMorph?, weight: Float, fallbackWeight: Float) {
            if (morph == null) return
            val w = if (matchesSex(morph.sex, isMale)) weight else fallbackWeight
            if (abs(w) <= 1e-6f) return
            for (b in morph.bones) {
                if (b.hasScale) addScale(b.name, b.sx * w, b.sy * w, b.sz * w)
                if (b.hasOffset) addOffset(b.name, b.ox * w, b.oy * w, b.oz * w)
            }
        }

        fun applyVolume(morph: CompiledVolumeMorph?, weight: Float, fallbackWeight: Float) {
            if (morph == null) return
            val w = if (matchesSex(morph.sex, isMale)) weight else fallbackWeight
            if (abs(w) <= 1e-6f) return
            for (v in morph.volumes) {
                if (v.hasScale) addScale(v.name, v.sx * w, v.sy * w, v.sz * w)
                if (v.hasPos) addOffset(v.name, v.px * w, v.py * w, v.pz * w)
            }
        }

        for (ap in tbl.activeParams) {
            val wire = ap.wire
            val rawW = wireWeight(visualParams, wire)
            val effW = if (matchesSex(wire.sex, isMale)) rawW else wire.default

            applySkeleton(ap.directSkeleton, effW, wire.default)
            applyVolume(ap.directVolume, effW, wire.default)

            for (drv in ap.drivers) {
                val drivenW = if (matchesSex(drv.drivenSex, isMale)) {
                    evalDrivenWeight(drv, wire.min, wire.max, effW)
                } else {
                    drv.drivenDefault
                }
                applySkeleton(tbl.skeletonByParamId[drv.drivenId], drivenW, drv.drivenDefault)
                applyVolume(tbl.volumeByParamId[drv.drivenId], drivenW, drv.drivenDefault)
            }
        }

        // Second Life's `avatar_lad.xml` specifies non-hierarchical per-joint scales (`LLJoint::mScale`),
        // whereas `AvatarRig.computePose()` propagates `worldScale[child] = worldScale[parent] * scaleFor(child)`
        // for standard/Bento joints (and keeps collision volumes unpropagated). Converting standard/Bento
        // target scales to `target[joint] / target[parent]` guarantees `worldScale[joint] == target[joint]`
        // so e.g. `Head Size` does not multiply across `mHead -> mFaceRoot -> mFace*` and `Height` spine
        // Z-scales do not leak into `mCollar*` or `mFace*`.
        val targetScales = HashMap<String, Vec3>(scaleDeltas.size)
        for ((jointName, d) in scaleDeltas) {
            val baseScale = AvatarRig.JOINT_INDEX[jointName]?.let { AvatarRig.JOINTS[it].scale } ?: ONE
            val bx = if (abs(baseScale.x) > 1e-5f) baseScale.x else 1f
            val by = if (abs(baseScale.y) > 1e-5f) baseScale.y else 1f
            val bz = if (abs(baseScale.z) > 1e-5f) baseScale.z else 1f
            val sx = (1f + d[0] / bx).coerceIn(0.20f, 3.0f)
            val sy = (1f + d[1] / by).coerceIn(0.20f, 3.0f)
            val sz = (1f + d[2] / bz).coerceIn(0.20f, 3.0f)
            if (abs(sx - 1f) > 1e-5f || abs(sy - 1f) > 1e-5f || abs(sz - 1f) > 1e-5f) {
                targetScales[jointName] = Vec3(sx, sy, sz)
            }
        }

        val scales = HashMap<String, Vec3>(targetScales.size * 2)
        if (targetScales.isNotEmpty()) {
            for (j in AvatarRig.JOINTS) {
                val isCollisionVolume = j.scale.x != 1f || j.scale.y != 1f || j.scale.z != 1f
                val selfTarget = targetScales[j.name]
                if (isCollisionVolume || j.parent == null) {
                    if (selfTarget != null) scales[j.name] = selfTarget
                } else {
                    val parentTarget = targetScales[j.parent]
                    if (selfTarget != null || parentTarget != null) {
                        val s = selfTarget ?: ONE
                        val p = parentTarget ?: ONE
                        val lx = s.x / p.x
                        val ly = s.y / p.y
                        val lz = s.z / p.z
                        if (abs(lx - 1f) > 1e-5f || abs(ly - 1f) > 1e-5f || abs(lz - 1f) > 1e-5f) {
                            scales[j.name] = Vec3(lx, ly, lz)
                        }
                    }
                }
            }
            for ((jointName, target) in targetScales) {
                if (jointName !in AvatarRig.JOINT_INDEX) {
                    scales[jointName] = target
                }
            }
        }

        val offsets = HashMap<String, Vec3>(offsetDeltas.size)
        for ((jointName, d) in offsetDeltas) {
            if (abs(d[0]) > 1e-6f || abs(d[1]) > 1e-6f || abs(d[2]) > 1e-6f) {
                offsets[jointName] = Vec3(d[0], d[1], d[2])
            }
        }

        val heightSigned = if (IDX_HEIGHT in visualParams.indices) {
            ((visualParams[IDX_HEIGHT].toInt() and 0xFF) / 255f - 0.5f) * 2f
        } else {
            0f
        }
        val heightScale = if (abs(heightSigned) < 0.005f) {
            1f
        } else {
            (1f + heightSigned * 0.25f).coerceIn(0.75f, 1.25f)
        }

        return AvatarShapeMorph(
            jointScales = scales,
            jointOffsets = offsets,
            heightScale = heightScale,
            hasVisualParams = true,
        )
    }

    /** Extract a normalized `0f..1f` value for one slider from [visualParams]. */
    fun readSlider(visualParams: ByteArray, spec: ShapeSliderSpec): Float = if (spec.paramIndex in visualParams.indices) {
        (visualParams[spec.paramIndex].toInt() and 0xFF) / 255f
    } else {
        spec.defaultNormalized
    }

    /** Return a copy of [visualParams] with [spec] updated to [normalized] (`0f..1f`). */
    fun writeSlider(visualParams: ByteArray, spec: ShapeSliderSpec, normalized: Float): ByteArray {
        val base = if (visualParams.size >= STANDARD_PARAM_COUNT) {
            visualParams.copyOf()
        } else {
            defaultParams().also {
                visualParams.copyInto(it, endIndex = minOf(visualParams.size, it.size))
            }
        }
        if (spec.paramIndex in base.indices) {
            base[spec.paramIndex] = (normalized.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255).toByte()
        }
        return base
    }

    /**
     * Compute the avatar bounding-box size (`Size` LLVector3 in `AgentSetAppearance`)
     * from synced visual shape parameters instead of using a static hardcoded size.
     */
    fun computeAvatarSize(visualParams: ByteArray): Vec3 {
        if (visualParams.isEmpty()) return Vec3(0.45f, 0.60f, 1.75f)
        fun normalized(index: Int, defaultValue: Float): Float = if (index in visualParams.indices) (visualParams[index].toInt() and 0xFF) / 255f else defaultValue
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

    private fun wireWeight(visualParams: ByteArray, wp: WireParamJson): Float {
        if (wp.wireIndex !in visualParams.indices) return wp.default
        val u = (visualParams[wp.wireIndex].toInt() and 0xFF) / 255f
        return wp.min + u * (wp.max - wp.min)
    }

    private fun matchesSex(sex: String?, isMale: Boolean): Boolean = when (sex) {
        "male" -> isMale
        "female" -> !isMale
        else -> true
    }

    /** Exact port of Second Life's `LLDriverParam::getDrivenWeight()`. */
    private fun evalDrivenWeight(
        d: DriverJson,
        driverMin: Float,
        driverMax: Float,
        inputWeight: Float,
    ): Float = when {
        inputWeight <= d.min1 -> {
            if (d.min1 == d.max1 && d.min1 <= driverMin) d.drivenMax else d.drivenMin
        }

        inputWeight <= d.max1 -> {
            val span = d.max1 - d.min1
            val t = if (span > 1e-6f) (inputWeight - d.min1) / span else 1f
            d.drivenMin + t * (d.drivenMax - d.drivenMin)
        }

        inputWeight <= d.max2 -> d.drivenMax

        inputWeight <= d.min2 -> {
            val span = d.min2 - d.max2
            val t = if (span > 1e-6f) (inputWeight - d.max2) / span else 1f
            d.drivenMax + t * (d.drivenMin - d.drivenMax)
        }

        else -> {
            if (d.max2 >= driverMax) d.drivenMax else d.drivenMin
        }
    }

    private fun loadTable(): CompiledShapeTable {
        val stream = VisualParams::class.java.classLoader?.getResourceAsStream(RESOURCE_PATH)
            ?: VisualParams::class.java.getResourceAsStream("/$RESOURCE_PATH")
            ?: error("Missing bundled avatar shape parameter resource: $RESOURCE_PATH")
        val raw = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val parsed = JSON.decodeFromString<ShapeParamsTableJson>(raw)

        val defaultBytes = ByteArray(STANDARD_PARAM_COUNT) { 128.toByte() }
        val transmittedParamIds = IntArray(parsed.wireParams.size)
        val wireIndexById = HashMap<Int, Int>(parsed.wireParams.size)
        var maleParam: WireParamJson? = null
        for ((idx, wp) in parsed.wireParams.withIndex()) {
            transmittedParamIds[idx] = wp.id
            wireIndexById[wp.id] = wp.wireIndex
            if (wp.wireIndex in defaultBytes.indices) {
                val span = wp.max - wp.min
                val norm = if (span > 1e-6f) ((wp.default - wp.min) / span).coerceIn(0f, 1f) else 0.5f
                defaultBytes[wp.wireIndex] = (norm * 255f).roundToInt().coerceIn(0, 255).toByte()
            }
            if (wp.wireIndex == IDX_MALE) {
                maleParam = wp
            }
        }

        val wireById = parsed.wireParams.associateBy { it.id }
        val sliders = parsed.sliders.map { s ->
            val wp = wireById[s.id]
            val min = wp?.min ?: 0f
            val max = wp?.max ?: 1f
            ShapeSliderSpec(
                id = s.id,
                paramIndex = s.wireIndex,
                label = s.label,
                category = s.category,
                defaultNormalized = s.defaultNormalized,
                minValue = min,
                maxValue = max,
                sex = s.sex,
                wearableParamId = s.id,
                valueMin = min,
                valueMax = max,
            )
        }

        val skelMap = HashMap<Int, CompiledSkeletonMorph>(parsed.skeletonMorphs.size)
        for (sm in parsed.skeletonMorphs) {
            val bones = sm.bones.map { b ->
                val sc = b.scale
                val off = b.offset
                CompiledBoneDelta(
                    name = b.name,
                    sx = sc?.getOrNull(0) ?: 0f,
                    sy = sc?.getOrNull(1) ?: 0f,
                    sz = sc?.getOrNull(2) ?: 0f,
                    hasScale = sc != null && sc.size == 3,
                    ox = off?.getOrNull(0) ?: 0f,
                    oy = off?.getOrNull(1) ?: 0f,
                    oz = off?.getOrNull(2) ?: 0f,
                    hasOffset = off != null && off.size == 3,
                )
            }.toTypedArray()
            skelMap[sm.paramId] = CompiledSkeletonMorph(sm.sex, bones)
        }

        val volMap = HashMap<Int, CompiledVolumeMorph>(parsed.volumeMorphs.size)
        for (vm in parsed.volumeMorphs) {
            val vols = vm.volumes.map { v ->
                val sc = v.scale
                val pos = v.pos
                CompiledVolumeDelta(
                    name = v.name,
                    sx = sc?.getOrNull(0) ?: 0f,
                    sy = sc?.getOrNull(1) ?: 0f,
                    sz = sc?.getOrNull(2) ?: 0f,
                    hasScale = sc != null && sc.size == 3,
                    px = pos?.getOrNull(0) ?: 0f,
                    py = pos?.getOrNull(1) ?: 0f,
                    pz = pos?.getOrNull(2) ?: 0f,
                    hasPos = pos != null && pos.size == 3,
                )
            }.toTypedArray()
            volMap[vm.paramId] = CompiledVolumeMorph(vm.sex, vols)
        }

        val driversByDriverId = parsed.drivers.groupBy { it.driverId }
        val activeList = ArrayList<CompiledActiveParam>(96)
        for (wp in parsed.wireParams) {
            val directSkel = skelMap[wp.id]
            val directVol = volMap[wp.id]
            val drvs = driversByDriverId[wp.id].orEmpty()
            if (directSkel != null || directVol != null || drvs.isNotEmpty()) {
                activeList += CompiledActiveParam(
                    wire = wp,
                    directSkeleton = directSkel,
                    directVolume = directVol,
                    drivers = drvs.toTypedArray(),
                )
            }
        }

        return CompiledShapeTable(
            categories = parsed.categories,
            sliders = sliders,
            defaultBytes = defaultBytes,
            transmittedParamIds = transmittedParamIds,
            wireIndexById = wireIndexById,
            wireParamById = wireById,
            maleParam = maleParam,
            activeParams = activeList.toTypedArray(),
            skeletonByParamId = skelMap,
            volumeByParamId = volMap,
        )
    }
}
