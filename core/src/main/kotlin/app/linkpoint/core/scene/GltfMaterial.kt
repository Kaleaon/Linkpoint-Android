package app.linkpoint.core.scene

import app.linkpoint.core.llsd.LlsdBinary
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.UUID
import kotlin.math.ln

/**
 * PBR material assets and per-face overrides (design §6, Phase 4 PBR end-to-end,
 * step 2). Grounded in the official viewer at pinned commit cf58687
 * (cf5868712b8a6cad93f7bdca550206a318f6c7fa): indra/llprimitive/llgltfmaterial.cpp
 * (.h, _templates.h) and indra/newview/llgltfmateriallist.cpp (spec-captures
 * sessions 37 + 42). Pure Kotlin, JVM-testable.
 *
 * Two shapes, kept apart (the official viewer keeps them apart too):
 * - A material *asset*: LLSD envelope {version, type, data} fetched over the
 *   ViewerAsset cap (`/?material_id=<uuid>`, AT_MATERIAL = 57); `data` is a glTF
 *   JSON string, model index 0 only.
 * - A per-face *override*: one entry of the `od` array in a GenericStreamingMessage
 *   method 0x4175 payload, LLSD Notation {id, te, od}.
 */
enum class AlphaMode { OPAQUE, BLEND, MASK }

/**
 * Active channel usage for glTF 2.0 `KHR_materials_specular` textures.
 *
 * Encodes the bitmask passed to Filament (`uSpecularChannelMask`) and OpenGL ES 3.0
 * (`uSpecularMapParams.w`):
 * - bit 0 (`1f`): alpha channel modulates `specularFactor` (`specularTexture`)
 * - bit 1 (`2f`): RGB channels modulate `specularColorFactor` (`specularColorTexture`)
 * - bits 0+1 (`3f`): packed RGBA specular map (`PACKED_RGBA`, or composited `SPLIT`)
 */
enum class SpecularChannelMode(val shaderMask: Float) {
    NONE(0f),
    ALPHA_ONLY(1f),
    RGB_ONLY(2f),
    PACKED_RGBA(3f),
    SPLIT(3f),
    ;

    companion object {
        const val MASK_NONE: Float = 0f
        const val MASK_ALPHA: Float = 1f
        const val MASK_RGB: Float = 2f
        const val MASK_RGBA: Float = 3f

        fun derive(
            specularTextureId: UUID?,
            specularTextureTransform: TextureTransform,
            specularColorTextureId: UUID?,
            specularColorTextureTransform: TextureTransform,
        ): SpecularChannelMode = when {
            specularTextureId == null && specularColorTextureId == null -> NONE

            specularTextureId != null && specularColorTextureId == null -> ALPHA_ONLY

            specularTextureId == null && specularColorTextureId != null -> RGB_ONLY

            specularTextureId == specularColorTextureId &&
                specularTextureTransform == specularColorTextureTransform -> PACKED_RGBA

            else -> SPLIT
        }
    }
}

/**
 * Texture slots, in LLGLTFMaterial::TextureInfo order for ordinals 0..3.
 * OCCLUSION is appended at ordinal 4 (Linkpoint extension), SPECULAR at ordinal 5
 * (mapped explicitly from Second Life 0x4175 wire index 4, `GLTF_TEXTURE_INFO_SPECULAR`),
 * and extended PBR maps (clearcoat, sheen, anisotropy) follow at ordinals 6..11.
 */
enum class TextureSlot {
    BASE_COLOR,
    NORMAL,
    METALLIC_ROUGHNESS,
    EMISSIVE,
    OCCLUSION,
    SPECULAR,
    CLEARCOAT,
    CLEARCOAT_ROUGHNESS,
    CLEARCOAT_NORMAL,
    SHEEN_COLOR,
    SHEEN_ROUGHNESS,
    ANISOTROPY,
    IRIDESCENCE,
    IRIDESCENCE_THICKNESS,
    DIFFUSE_TRANSMISSION,
    DIFFUSE_TRANSMISSION_COLOR,
}

/**
 * Second Life 0x4175 override array index -> [TextureSlot] mapping matching upstream
 * `LLGLTFMaterial::TextureInfo` (PR #5536):
 * - 0: [TextureSlot.BASE_COLOR]
 * - 1: [TextureSlot.NORMAL]
 * - 2: [TextureSlot.METALLIC_ROUGHNESS]
 * - 3: [TextureSlot.EMISSIVE]
 * - 4: [TextureSlot.SPECULAR] (`GLTF_TEXTURE_INFO_SPECULAR`)
 *
 * Mapped explicitly because [TextureSlot.OCCLUSION] occupies enum ordinal 4.
 */
val WIRE_OVERRIDE_TEXTURE_SLOTS: List<TextureSlot> = listOf(
    TextureSlot.BASE_COLOR,
    TextureSlot.NORMAL,
    TextureSlot.METALLIC_ROUGHNESS,
    TextureSlot.EMISSIVE,
    TextureSlot.SPECULAR,
)

/** Map a Second Life 0x4175 wire `tex`/`ti` array index to its [TextureSlot], or null if out of range. */
fun wireOverrideSlot(index: Int): TextureSlot? = WIRE_OVERRIDE_TEXTURE_SLOTS.getOrNull(index)

/** UV transform for one texture slot (KHR_texture_transform; identity when absent). */
data class TextureTransform(
    val offsetU: Float = 0f,
    val offsetV: Float = 0f,
    val scaleU: Float = 1f,
    val scaleV: Float = 1f,
    val rotation: Float = 0f,
)

/**
 * Per-field override for a single slot's [TextureTransform] (`ti` entry in a 0x4175
 * override payload). Every field is nullable: null means "leave the base asset's
 * value untouched" when merged in [ResolvedPbr.resolve].
 */
data class TextureTransformOverride(
    val offsetU: Float? = null,
    val offsetV: Float? = null,
    val scaleU: Float? = null,
    val scaleV: Float? = null,
    val rotation: Float? = null,
) {
    val isEmpty: Boolean
        get() = offsetU == null && offsetV == null && scaleU == null && scaleV == null && rotation == null

    fun applyTo(base: TextureTransform): TextureTransform = TextureTransform(
        offsetU = offsetU ?: base.offsetU,
        offsetV = offsetV ?: base.offsetV,
        scaleU = scaleU ?: base.scaleU,
        scaleV = scaleV ?: base.scaleV,
        rotation = rotation ?: base.rotation,
    )

    companion object {
        fun from(transform: TextureTransform): TextureTransformOverride = TextureTransformOverride(
            offsetU = transform.offsetU,
            offsetV = transform.offsetV,
            scaleU = transform.scaleU,
            scaleV = transform.scaleV,
            rotation = transform.rotation,
        )
    }
}

/**
 * A parsed PBR material asset (LLGLTFMaterial). Factors default to the pinned
 * sDefault values (session 182): metallic/roughness 1.0, base colour (1,1,1,1),
 * emissive (0,0,0), alpha cutoff 0.5, OPAQUE, single-sided. A null texture id
 * means the slot has no texture (the official viewer leaves it the null UUID).
 */
data class GltfMaterial(
    val baseColor: FloatArray = floatArrayOf(1f, 1f, 1f, 1f),
    val metallicFactor: Float = 1f,
    val roughnessFactor: Float = 1f,
    val emissive: FloatArray = floatArrayOf(0f, 0f, 0f),
    val alphaMode: AlphaMode = AlphaMode.OPAQUE,
    val alphaCutoff: Float = 0.5f,
    val doubleSided: Boolean = false,
    val textures: Map<TextureSlot, UUID> = emptyMap(),
    val transforms: Map<TextureSlot, TextureTransform> = emptyMap(),
    val normalScale: Float = 1f,
    val occlusionStrength: Float = if (TextureSlot.OCCLUSION in textures) 1f else 0f,
    val emissiveStrength: Float = 1f,
    val ior: Float = DEFAULT_IOR,
    val specularFactor: Float = 1f,
    val specularColorFactor: FloatArray = floatArrayOf(1f, 1f, 1f),
    val specularTextureId: UUID? = null,
    val specularTextureTransform: TextureTransform = TextureTransform(),
    val specularColorTextureId: UUID? = null,
    val specularColorTextureTransform: TextureTransform = TextureTransform(),
    val clearcoatFactor: Float = 0f,
    val clearcoatRoughnessFactor: Float = 0f,
    val clearcoatNormalScale: Float = 1f,
    val sheenColorFactor: FloatArray = floatArrayOf(0f, 0f, 0f),
    val sheenRoughnessFactor: Float = 0f,
    val anisotropyStrength: Float = 0f,
    val anisotropyRotation: Float = 0f,
    val unlit: Boolean = false,
    val transmissionFactor: Float = 0f,
    val transmissionTextureId: UUID? = null,
    val transmissionTextureTransform: TextureTransform = TextureTransform(),
    val thicknessFactor: Float = 0f,
    val thicknessTextureId: UUID? = null,
    val thicknessTextureTransform: TextureTransform = TextureTransform(),
    val attenuationDistance: Float = Float.POSITIVE_INFINITY,
    val attenuationColor: FloatArray = floatArrayOf(1f, 1f, 1f),
    val iridescenceFactor: Float = 0f,
    val iridescenceIor: Float = DEFAULT_IRIDESCENCE_IOR,
    val iridescenceThicknessMinimum: Float = DEFAULT_IRIDESCENCE_THICKNESS_MINIMUM,
    val iridescenceThicknessMaximum: Float = DEFAULT_IRIDESCENCE_THICKNESS_MAXIMUM,
    val diffuseTransmissionFactor: Float = 0f,
    val diffuseTransmissionColorFactor: FloatArray = floatArrayOf(1f, 1f, 1f),
    val dispersion: Float = 0f,
) {
    /**
     * Returns all distinct non-null texture UUIDs referenced by this material across
     * [textures] (including iridescence and diffuse transmission slots),
     * [specularTextureId], [specularColorTextureId], [transmissionTextureId],
     * and [thicknessTextureId].
     */
    fun referencedTextureIds(): List<UUID> {
        val seen = LinkedHashSet<UUID>(textures.size + 4)
        for (texId in textures.values) {
            val _ = seen.add(texId)
        }
        specularTextureId?.let { val _ = seen.add(it) }
        specularColorTextureId?.let { val _ = seen.add(it) }
        transmissionTextureId?.let { val _ = seen.add(it) }
        thicknessTextureId?.let { val _ = seen.add(it) }
        return seen.toList()
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is GltfMaterial) return false
        return baseColor.contentEquals(other.baseColor) &&
            metallicFactor == other.metallicFactor &&
            roughnessFactor == other.roughnessFactor &&
            emissive.contentEquals(other.emissive) &&
            alphaMode == other.alphaMode &&
            alphaCutoff == other.alphaCutoff &&
            doubleSided == other.doubleSided &&
            textures == other.textures &&
            transforms == other.transforms &&
            normalScale == other.normalScale &&
            occlusionStrength == other.occlusionStrength &&
            emissiveStrength == other.emissiveStrength &&
            ior == other.ior &&
            specularFactor == other.specularFactor &&
            specularColorFactor.contentEquals(other.specularColorFactor) &&
            specularTextureId == other.specularTextureId &&
            specularTextureTransform == other.specularTextureTransform &&
            specularColorTextureId == other.specularColorTextureId &&
            specularColorTextureTransform == other.specularColorTextureTransform &&
            clearcoatFactor == other.clearcoatFactor &&
            clearcoatRoughnessFactor == other.clearcoatRoughnessFactor &&
            clearcoatNormalScale == other.clearcoatNormalScale &&
            sheenColorFactor.contentEquals(other.sheenColorFactor) &&
            sheenRoughnessFactor == other.sheenRoughnessFactor &&
            anisotropyStrength == other.anisotropyStrength &&
            anisotropyRotation == other.anisotropyRotation &&
            unlit == other.unlit &&
            transmissionFactor == other.transmissionFactor &&
            transmissionTextureId == other.transmissionTextureId &&
            transmissionTextureTransform == other.transmissionTextureTransform &&
            thicknessFactor == other.thicknessFactor &&
            thicknessTextureId == other.thicknessTextureId &&
            thicknessTextureTransform == other.thicknessTextureTransform &&
            attenuationDistance == other.attenuationDistance &&
            attenuationColor.contentEquals(other.attenuationColor) &&
            iridescenceFactor == other.iridescenceFactor &&
            iridescenceIor == other.iridescenceIor &&
            iridescenceThicknessMinimum == other.iridescenceThicknessMinimum &&
            iridescenceThicknessMaximum == other.iridescenceThicknessMaximum &&
            diffuseTransmissionFactor == other.diffuseTransmissionFactor &&
            diffuseTransmissionColorFactor.contentEquals(other.diffuseTransmissionColorFactor) &&
            dispersion == other.dispersion
    }

    override fun hashCode(): Int {
        var result = baseColor.contentHashCode()
        result = 31 * result + metallicFactor.hashCode()
        result = 31 * result + roughnessFactor.hashCode()
        result = 31 * result + emissive.contentHashCode()
        result = 31 * result + alphaMode.hashCode()
        result = 31 * result + alphaCutoff.hashCode()
        result = 31 * result + doubleSided.hashCode()
        result = 31 * result + textures.hashCode()
        result = 31 * result + transforms.hashCode()
        result = 31 * result + normalScale.hashCode()
        result = 31 * result + occlusionStrength.hashCode()
        result = 31 * result + emissiveStrength.hashCode()
        result = 31 * result + ior.hashCode()
        result = 31 * result + specularFactor.hashCode()
        result = 31 * result + specularColorFactor.contentHashCode()
        result = 31 * result + (specularTextureId?.hashCode() ?: 0)
        result = 31 * result + specularTextureTransform.hashCode()
        result = 31 * result + (specularColorTextureId?.hashCode() ?: 0)
        result = 31 * result + specularColorTextureTransform.hashCode()
        result = 31 * result + clearcoatFactor.hashCode()
        result = 31 * result + clearcoatRoughnessFactor.hashCode()
        result = 31 * result + clearcoatNormalScale.hashCode()
        result = 31 * result + sheenColorFactor.contentHashCode()
        result = 31 * result + sheenRoughnessFactor.hashCode()
        result = 31 * result + anisotropyStrength.hashCode()
        result = 31 * result + anisotropyRotation.hashCode()
        result = 31 * result + unlit.hashCode()
        result = 31 * result + transmissionFactor.hashCode()
        result = 31 * result + (transmissionTextureId?.hashCode() ?: 0)
        result = 31 * result + transmissionTextureTransform.hashCode()
        result = 31 * result + thicknessFactor.hashCode()
        result = 31 * result + (thicknessTextureId?.hashCode() ?: 0)
        result = 31 * result + thicknessTextureTransform.hashCode()
        result = 31 * result + attenuationDistance.hashCode()
        result = 31 * result + attenuationColor.contentHashCode()
        result = 31 * result + iridescenceFactor.hashCode()
        result = 31 * result + iridescenceIor.hashCode()
        result = 31 * result + iridescenceThicknessMinimum.hashCode()
        result = 31 * result + iridescenceThicknessMaximum.hashCode()
        result = 31 * result + diffuseTransmissionFactor.hashCode()
        result = 31 * result + diffuseTransmissionColorFactor.contentHashCode()
        result = 31 * result + dispersion.hashCode()
        return result
    }

    /**
     * Serialize this material as a glTF 2.0 JSON string with the material at index 0 —
     * the inverse of [parseGltf], and the `gltf_json` payload `queueModify` sends
     * (the official viewer's `LLGLTFMaterial::asJSON`, used by
     * `LLGLTFMaterialList::queueModify`, llgltfmateriallist.cpp:325-338). Texture
     * slots become `textures[]`/`images[]` entries with the UUID as the image URI
     * (the form [parseGltf] reads back); a non-identity transform is emitted as
     * `KHR_texture_transform` on that slot's texture info. Defaults that match
     * glTF's own defaults (OPAQUE, single-sided, cutoff 0.5) are omitted, so a
     * default material serializes as a bare material object — parseGltf restores
     * the same values either way.
     */
    fun toGltfJson(): String {
        val textureIndex = LinkedHashMap<TextureSlot, Int>()
        val images = ArrayList<java.util.UUID>()
        val hasExplicitSpecularRefs = specularTextureId != null || specularColorTextureId != null
        val packedSpecId = textures[TextureSlot.SPECULAR]
        val outSpecTexId = if (hasExplicitSpecularRefs) specularTextureId else packedSpecId
        val outSpecTexXform = if (hasExplicitSpecularRefs) {
            specularTextureTransform
        } else {
            transforms[TextureSlot.SPECULAR] ?: TextureTransform()
        }
        val outSpecColorTexId = if (hasExplicitSpecularRefs) specularColorTextureId else packedSpecId
        val outSpecColorTexXform = if (hasExplicitSpecularRefs) {
            specularColorTextureTransform
        } else {
            transforms[TextureSlot.SPECULAR] ?: TextureTransform()
        }
        var specTexIdx: Int? = null
        var specColorTexIdx: Int? = null
        var transmissionTexIdx: Int? = null
        var thicknessTexIdx: Int? = null
        val texturesJson = buildJsonArray {
            var idx = 0
            for (slot in TextureSlot.entries) {
                if (slot == TextureSlot.SPECULAR) continue
                val id = textures[slot] ?: continue
                if (slot == TextureSlot.OCCLUSION) {
                    val mrId = textures[TextureSlot.METALLIC_ROUGHNESS]
                    val mrIdx = textureIndex[TextureSlot.METALLIC_ROUGHNESS]
                    if (mrId != null && mrId == id && mrIdx != null) {
                        textureIndex[TextureSlot.OCCLUSION] = mrIdx
                        continue
                    }
                }
                if (slot == TextureSlot.CLEARCOAT_ROUGHNESS) {
                    val ccId = textures[TextureSlot.CLEARCOAT]
                    val ccIdx = textureIndex[TextureSlot.CLEARCOAT]
                    if (ccId != null && ccId == id && ccIdx != null) {
                        textureIndex[TextureSlot.CLEARCOAT_ROUGHNESS] = ccIdx
                        continue
                    }
                }
                if (slot == TextureSlot.SHEEN_ROUGHNESS) {
                    val shId = textures[TextureSlot.SHEEN_COLOR]
                    val shIdx = textureIndex[TextureSlot.SHEEN_COLOR]
                    if (shId != null && shId == id && shIdx != null) {
                        textureIndex[TextureSlot.SHEEN_ROUGHNESS] = shIdx
                        continue
                    }
                }
                if (slot == TextureSlot.IRIDESCENCE_THICKNESS) {
                    val irId = textures[TextureSlot.IRIDESCENCE]
                    val irIdx = textureIndex[TextureSlot.IRIDESCENCE]
                    if (irId != null && irId == id && irIdx != null) {
                        textureIndex[TextureSlot.IRIDESCENCE_THICKNESS] = irIdx
                        continue
                    }
                }
                if (slot == TextureSlot.DIFFUSE_TRANSMISSION_COLOR) {
                    val dtId = textures[TextureSlot.DIFFUSE_TRANSMISSION]
                    val dtIdx = textureIndex[TextureSlot.DIFFUSE_TRANSMISSION]
                    if (dtId != null && dtId == id && dtIdx != null) {
                        textureIndex[TextureSlot.DIFFUSE_TRANSMISSION_COLOR] = dtIdx
                        continue
                    }
                }
                textureIndex[slot] = idx++
                addJsonObject { put("source", JsonPrimitive(images.size)) }
                images += id
            }
            if (outSpecTexId != null) {
                specTexIdx = idx++
                addJsonObject { put("source", JsonPrimitive(images.size)) }
                images += outSpecTexId
            }
            if (outSpecColorTexId != null) {
                if (outSpecColorTexId == outSpecTexId && specTexIdx != null) {
                    specColorTexIdx = specTexIdx
                } else {
                    specColorTexIdx = idx++
                    addJsonObject { put("source", JsonPrimitive(images.size)) }
                    images += outSpecColorTexId
                }
            }
            if (transmissionTextureId != null) {
                transmissionTexIdx = idx++
                addJsonObject { put("source", JsonPrimitive(images.size)) }
                images += transmissionTextureId
            }
            if (thicknessTextureId != null) {
                if (thicknessTextureId == transmissionTextureId && transmissionTexIdx != null) {
                    thicknessTexIdx = transmissionTexIdx
                } else {
                    thicknessTexIdx = idx++
                    addJsonObject { put("source", JsonPrimitive(images.size)) }
                    images += thicknessTextureId
                }
            }
        }
        fun JsonObjectBuilder.emitTextureInfo(
            idx: Int,
            key: String,
            xf: TextureTransform,
            extra: (JsonObjectBuilder.() -> Unit)? = null,
        ) {
            putJsonObject(key) {
                put("index", JsonPrimitive(idx))
                extra?.invoke(this)
                if (xf != TextureTransform()) {
                    putJsonObject("extensions") {
                        putJsonObject("KHR_texture_transform") {
                            putJsonArray("offset") {
                                add(JsonPrimitive(xf.offsetU))
                                add(JsonPrimitive(xf.offsetV))
                            }
                            putJsonArray("scale") {
                                add(JsonPrimitive(xf.scaleU))
                                add(JsonPrimitive(xf.scaleV))
                            }
                            if (xf.rotation != 0f) put("rotation", JsonPrimitive(xf.rotation))
                        }
                    }
                }
            }
        }
        fun JsonObjectBuilder.textureInfo(
            slot: TextureSlot,
            key: String,
            extra: (JsonObjectBuilder.() -> Unit)? = null,
        ) {
            val idx = textureIndex[slot] ?: return
            emitTextureInfo(idx, key, transforms[slot] ?: TextureTransform(), extra)
        }
        val hasEmissiveStrength = emissiveStrength != 1f
        val hasIor = ior != DEFAULT_IOR
        val hasNonDefaultSpecColor = specularColorFactor.getOrElse(0) { 1f } != 1f ||
            specularColorFactor.getOrElse(1) { 1f } != 1f ||
            specularColorFactor.getOrElse(2) { 1f } != 1f
        val hasSpecularExt = specularFactor != 1f || hasNonDefaultSpecColor ||
            specTexIdx != null || specColorTexIdx != null
        val outClearcoatFactor = clearcoatFactor.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        val outClearcoatRoughnessFactor = clearcoatRoughnessFactor.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        val outClearcoatNormalScale = clearcoatNormalScale.takeIf { it.isFinite() } ?: 1f
        val hasClearcoatExt = outClearcoatFactor != 0f || outClearcoatRoughnessFactor != 0f ||
            TextureSlot.CLEARCOAT in textureIndex ||
            TextureSlot.CLEARCOAT_ROUGHNESS in textureIndex ||
            TextureSlot.CLEARCOAT_NORMAL in textureIndex
        val outSheenColorR = sheenColorFactor.getOrElse(0) { 0f }.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        val outSheenColorG = sheenColorFactor.getOrElse(1) { 0f }.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        val outSheenColorB = sheenColorFactor.getOrElse(2) { 0f }.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        val outSheenRoughnessFactor = sheenRoughnessFactor.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        val hasNonDefaultSheenColor = outSheenColorR != 0f || outSheenColorG != 0f || outSheenColorB != 0f
        val hasSheenExt = hasNonDefaultSheenColor || outSheenRoughnessFactor != 0f ||
            TextureSlot.SHEEN_COLOR in textureIndex ||
            TextureSlot.SHEEN_ROUGHNESS in textureIndex
        val outAnisotropyStrength = anisotropyStrength.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        val outAnisotropyRotation = anisotropyRotation.takeIf { it.isFinite() } ?: 0f
        val hasAnisotropyExt = outAnisotropyStrength != 0f || outAnisotropyRotation != 0f ||
            TextureSlot.ANISOTROPY in textureIndex
        val hasUnlitExt = unlit
        val outTransmissionFactor = transmissionFactor.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        val hasTransmissionExt = outTransmissionFactor != 0f || transmissionTexIdx != null
        val outThicknessFactor = thicknessFactor.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
        val outAttenuationDistance = attenuationDistance.takeIf { it.isFinite() && it > 0f }
        val outAttenuationColorR = attenuationColor.getOrElse(0) { 1f }.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 1f
        val outAttenuationColorG = attenuationColor.getOrElse(1) { 1f }.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 1f
        val outAttenuationColorB = attenuationColor.getOrElse(2) { 1f }.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 1f
        val hasNonDefaultAttenuationColor = outAttenuationColorR != 1f || outAttenuationColorG != 1f || outAttenuationColorB != 1f
        val hasVolumeExt = outThicknessFactor != 0f || thicknessTexIdx != null ||
            outAttenuationDistance != null || hasNonDefaultAttenuationColor
        val outIridescenceFactor = iridescenceFactor.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        val outIridescenceIor = iridescenceIor.takeIf { it.isFinite() }?.coerceAtLeast(1f) ?: DEFAULT_IRIDESCENCE_IOR
        val outIridescenceThicknessMin =
            iridescenceThicknessMinimum.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: DEFAULT_IRIDESCENCE_THICKNESS_MINIMUM
        val outIridescenceThicknessMax =
            iridescenceThicknessMaximum.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: DEFAULT_IRIDESCENCE_THICKNESS_MAXIMUM
        val hasIridescenceExt = outIridescenceFactor != 0f ||
            outIridescenceIor != DEFAULT_IRIDESCENCE_IOR ||
            outIridescenceThicknessMin != DEFAULT_IRIDESCENCE_THICKNESS_MINIMUM ||
            outIridescenceThicknessMax != DEFAULT_IRIDESCENCE_THICKNESS_MAXIMUM ||
            TextureSlot.IRIDESCENCE in textureIndex ||
            TextureSlot.IRIDESCENCE_THICKNESS in textureIndex
        val outDiffuseTransmissionFactor = diffuseTransmissionFactor.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        val outDiffuseTransmissionColorR =
            diffuseTransmissionColorFactor.getOrElse(0) { 1f }.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 1f
        val outDiffuseTransmissionColorG =
            diffuseTransmissionColorFactor.getOrElse(1) { 1f }.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 1f
        val outDiffuseTransmissionColorB =
            diffuseTransmissionColorFactor.getOrElse(2) { 1f }.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 1f
        val hasNonDefaultDiffuseTransmissionColor =
            outDiffuseTransmissionColorR != 1f || outDiffuseTransmissionColorG != 1f || outDiffuseTransmissionColorB != 1f
        val hasDiffuseTransmissionExt = outDiffuseTransmissionFactor != 0f ||
            hasNonDefaultDiffuseTransmissionColor ||
            TextureSlot.DIFFUSE_TRANSMISSION in textureIndex ||
            TextureSlot.DIFFUSE_TRANSMISSION_COLOR in textureIndex
        val outDispersion = dispersion.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
        val hasDispersionExt = outDispersion != 0f
        return buildJsonObject {
            putJsonObject("asset") {
                put("version", JsonPrimitive("2.0"))
                put("generator", JsonPrimitive("Linkpoint"))
            }
            putJsonArray("materials") {
                addJsonObject {
                    putJsonObject("pbrMetallicRoughness") {
                        putJsonArray("baseColorFactor") { for (f in baseColor) add(JsonPrimitive(f)) }
                        put("metallicFactor", JsonPrimitive(metallicFactor))
                        put("roughnessFactor", JsonPrimitive(roughnessFactor))
                        textureInfo(TextureSlot.BASE_COLOR, "baseColorTexture")
                        textureInfo(TextureSlot.METALLIC_ROUGHNESS, "metallicRoughnessTexture")
                    }
                    textureInfo(TextureSlot.NORMAL, "normalTexture") {
                        if (normalScale != 1f) put("scale", JsonPrimitive(normalScale))
                    }
                    if (TextureSlot.OCCLUSION in textures) {
                        textureInfo(TextureSlot.OCCLUSION, "occlusionTexture") {
                            if (occlusionStrength != 1f) put("strength", JsonPrimitive(occlusionStrength))
                        }
                    } else if (occlusionStrength > 0f) {
                        textureInfo(TextureSlot.METALLIC_ROUGHNESS, "occlusionTexture") {
                            if (occlusionStrength != 1f) put("strength", JsonPrimitive(occlusionStrength))
                        }
                    }
                    textureInfo(TextureSlot.EMISSIVE, "emissiveTexture")
                    putJsonArray("emissiveFactor") { for (f in emissive) add(JsonPrimitive(f)) }
                    if (alphaMode != AlphaMode.OPAQUE) put("alphaMode", JsonPrimitive(alphaMode.name))
                    if (alphaCutoff != 0.5f) put("alphaCutoff", JsonPrimitive(alphaCutoff))
                    if (doubleSided) put("doubleSided", JsonPrimitive(true))
                    if (hasEmissiveStrength || hasIor || hasSpecularExt || hasClearcoatExt || hasSheenExt ||
                        hasAnisotropyExt || hasUnlitExt || hasTransmissionExt || hasVolumeExt ||
                        hasIridescenceExt || hasDiffuseTransmissionExt || hasDispersionExt
                    ) {
                        putJsonObject("extensions") {
                            if (hasEmissiveStrength) {
                                putJsonObject("KHR_materials_emissive_strength") {
                                    put("emissiveStrength", JsonPrimitive(emissiveStrength))
                                }
                            }
                            if (hasIor) {
                                putJsonObject("KHR_materials_ior") {
                                    put("ior", JsonPrimitive(ior))
                                }
                            }
                            if (hasSpecularExt) {
                                putJsonObject("KHR_materials_specular") {
                                    if (specularFactor != 1f) {
                                        put("specularFactor", JsonPrimitive(specularFactor))
                                    }
                                    if (hasNonDefaultSpecColor) {
                                        putJsonArray("specularColorFactor") {
                                            add(JsonPrimitive(specularColorFactor.getOrElse(0) { 1f }))
                                            add(JsonPrimitive(specularColorFactor.getOrElse(1) { 1f }))
                                            add(JsonPrimitive(specularColorFactor.getOrElse(2) { 1f }))
                                        }
                                    }
                                    specTexIdx?.let { idx ->
                                        emitTextureInfo(idx, "specularTexture", outSpecTexXform)
                                    }
                                    specColorTexIdx?.let { idx ->
                                        emitTextureInfo(idx, "specularColorTexture", outSpecColorTexXform)
                                    }
                                }
                            }
                            if (hasClearcoatExt) {
                                putJsonObject("KHR_materials_clearcoat") {
                                    if (outClearcoatFactor != 0f) {
                                        put("clearcoatFactor", JsonPrimitive(outClearcoatFactor))
                                    }
                                    textureInfo(TextureSlot.CLEARCOAT, "clearcoatTexture")
                                    if (outClearcoatRoughnessFactor != 0f) {
                                        put("clearcoatRoughnessFactor", JsonPrimitive(outClearcoatRoughnessFactor))
                                    }
                                    textureInfo(TextureSlot.CLEARCOAT_ROUGHNESS, "clearcoatRoughnessTexture")
                                    textureInfo(TextureSlot.CLEARCOAT_NORMAL, "clearcoatNormalTexture") {
                                        if (outClearcoatNormalScale != 1f) {
                                            put("scale", JsonPrimitive(outClearcoatNormalScale))
                                        }
                                    }
                                }
                            }
                            if (hasSheenExt) {
                                putJsonObject("KHR_materials_sheen") {
                                    if (hasNonDefaultSheenColor) {
                                        putJsonArray("sheenColorFactor") {
                                            add(JsonPrimitive(outSheenColorR))
                                            add(JsonPrimitive(outSheenColorG))
                                            add(JsonPrimitive(outSheenColorB))
                                        }
                                    }
                                    textureInfo(TextureSlot.SHEEN_COLOR, "sheenColorTexture")
                                    if (outSheenRoughnessFactor != 0f) {
                                        put("sheenRoughnessFactor", JsonPrimitive(outSheenRoughnessFactor))
                                    }
                                    textureInfo(TextureSlot.SHEEN_ROUGHNESS, "sheenRoughnessTexture")
                                }
                            }
                            if (hasAnisotropyExt) {
                                putJsonObject("KHR_materials_anisotropy") {
                                    if (outAnisotropyStrength != 0f) {
                                        put("anisotropyStrength", JsonPrimitive(outAnisotropyStrength))
                                    }
                                    if (outAnisotropyRotation != 0f) {
                                        put("anisotropyRotation", JsonPrimitive(outAnisotropyRotation))
                                    }
                                    textureInfo(TextureSlot.ANISOTROPY, "anisotropyTexture")
                                }
                            }
                            if (hasUnlitExt) {
                                putJsonObject("KHR_materials_unlit") {}
                            }
                            if (hasTransmissionExt) {
                                putJsonObject("KHR_materials_transmission") {
                                    if (outTransmissionFactor != 0f) {
                                        put("transmissionFactor", JsonPrimitive(outTransmissionFactor))
                                    }
                                    transmissionTexIdx?.let { idx ->
                                        emitTextureInfo(idx, "transmissionTexture", transmissionTextureTransform)
                                    }
                                }
                            }
                            if (hasVolumeExt) {
                                putJsonObject("KHR_materials_volume") {
                                    if (outThicknessFactor != 0f) {
                                        put("thicknessFactor", JsonPrimitive(outThicknessFactor))
                                    }
                                    thicknessTexIdx?.let { idx ->
                                        emitTextureInfo(idx, "thicknessTexture", thicknessTextureTransform)
                                    }
                                    if (outAttenuationDistance != null) {
                                        put("attenuationDistance", JsonPrimitive(outAttenuationDistance))
                                    }
                                    if (hasNonDefaultAttenuationColor) {
                                        putJsonArray("attenuationColor") {
                                            add(JsonPrimitive(outAttenuationColorR))
                                            add(JsonPrimitive(outAttenuationColorG))
                                            add(JsonPrimitive(outAttenuationColorB))
                                        }
                                    }
                                }
                            }
                            if (hasIridescenceExt) {
                                putJsonObject("KHR_materials_iridescence") {
                                    if (outIridescenceFactor != 0f) {
                                        put("iridescenceFactor", JsonPrimitive(outIridescenceFactor))
                                    }
                                    textureInfo(TextureSlot.IRIDESCENCE, "iridescenceTexture")
                                    if (outIridescenceIor != DEFAULT_IRIDESCENCE_IOR) {
                                        put("iridescenceIor", JsonPrimitive(outIridescenceIor))
                                    }
                                    if (outIridescenceThicknessMin != DEFAULT_IRIDESCENCE_THICKNESS_MINIMUM) {
                                        put("iridescenceThicknessMinimum", JsonPrimitive(outIridescenceThicknessMin))
                                    }
                                    if (outIridescenceThicknessMax != DEFAULT_IRIDESCENCE_THICKNESS_MAXIMUM) {
                                        put("iridescenceThicknessMaximum", JsonPrimitive(outIridescenceThicknessMax))
                                    }
                                    textureInfo(TextureSlot.IRIDESCENCE_THICKNESS, "iridescenceThicknessTexture")
                                }
                            }
                            if (hasDiffuseTransmissionExt) {
                                putJsonObject("KHR_materials_diffuse_transmission") {
                                    if (outDiffuseTransmissionFactor != 0f) {
                                        put("diffuseTransmissionFactor", JsonPrimitive(outDiffuseTransmissionFactor))
                                    }
                                    textureInfo(TextureSlot.DIFFUSE_TRANSMISSION, "diffuseTransmissionTexture")
                                    if (hasNonDefaultDiffuseTransmissionColor) {
                                        putJsonArray("diffuseTransmissionColorFactor") {
                                            add(JsonPrimitive(outDiffuseTransmissionColorR))
                                            add(JsonPrimitive(outDiffuseTransmissionColorG))
                                            add(JsonPrimitive(outDiffuseTransmissionColorB))
                                        }
                                    }
                                    textureInfo(TextureSlot.DIFFUSE_TRANSMISSION_COLOR, "diffuseTransmissionColorTexture")
                                }
                            }
                            if (hasDispersionExt) {
                                putJsonObject("KHR_materials_dispersion") {
                                    put("dispersion", JsonPrimitive(outDispersion))
                                }
                            }
                        }
                    }
                }
            }
            if (texturesJson.isNotEmpty()) put("textures", texturesJson)
            if (images.isNotEmpty()) {
                putJsonArray("images") {
                    for (id in images) addJsonObject { put("uri", JsonPrimitive(id.toString())) }
                }
            }
        }.toString()
    }

    /**
     * Wrap [toGltfJson] inside Second Life's binary LLSD material asset envelope
     * (`version = "1.1"`, `type = "GLTF 2.0"`, `data = <glTF JSON>`), the inverse of
     * [parseAsset] and the payload uploaded via `UpdateMaterialAgentInventory`.
     */
    fun encodeAsset(): ByteArray = LlsdBinary.encode(
        mapOf(
            "version" to ASSET_VERSION,
            "type" to ASSET_TYPE,
            "data" to toGltfJson(),
        ),
    )

    companion object {
        const val ASSET_VERSION = "1.1"
        const val ASSET_TYPE = "GLTF 2.0"
        const val DEFAULT_IOR = 1.5f
        const val DEFAULT_IRIDESCENCE_IOR = 1.3f
        const val DEFAULT_IRIDESCENCE_THICKNESS_MINIMUM = 100f
        const val DEFAULT_IRIDESCENCE_THICKNESS_MAXIMUM = 400f
        val ACCEPTED_ASSET_VERSIONS = setOf("1.0", "1.1")

        /**
         * Parse one material asset's raw bytes: LLSD envelope, then the glTF JSON
         * in `data`, model index 0 only (LLGLTFMaterialList::onAssetLoadComplete
         * + LLGLTFMaterial::setFromModel(model, 0)). Throws IllegalArgumentException
         * on a bad envelope, a rejected version/type, or unparseable glTF JSON.
         * Image data inside the JSON is refused (the official viewer's fromJSON
         * image loader returns false) — images arrive as UUIDs in the URI.
         */
        fun parseAsset(bytes: ByteArray): GltfMaterial {
            val envelope = LlsdBinary.parse(bytes).value as? Map<*, *>
                ?: throw IllegalArgumentException("Material asset is not an LLSD map")
            val version = envelope["version"] as? String
                ?: throw IllegalArgumentException("Material asset has no version")
            require(version in ACCEPTED_ASSET_VERSIONS) { "Unaccepted material asset version '$version'" }
            val type = envelope["type"] as? String
                ?: throw IllegalArgumentException("Material asset has no type")
            require(type == ASSET_TYPE) { "Material asset type '$type' is not '$ASSET_TYPE'" }
            val data = envelope["data"] as? String
                ?: throw IllegalArgumentException("Material asset has no data string")
            return parseGltf(data)
        }

        /** Parse the glTF JSON string of a material asset (model index 0 only). */
        fun parseGltf(json: String): GltfMaterial {
            val root = Json.parseToJsonElement(json).jsonObject
            val materials = root["materials"]?.jsonArray
                ?: throw IllegalArgumentException("glTF JSON has no materials array")
            require(materials.isNotEmpty()) { "glTF JSON materials array is empty" }
            val mat = materials[0].jsonObject
            val textures = root["textures"]?.jsonArray
            val images = root["images"]?.jsonArray

            fun textureSlot(slot: TextureSlot, info: JsonObject?): Pair<UUID?, TextureTransform> {
                if (info == null) return null to TextureTransform()
                val index = info["index"]?.jsonPrimitive?.intOrNull ?: return null to TextureTransform()
                val uri = textures?.getOrNull(index)?.jsonObject
                    ?.get("source")?.jsonPrimitive?.intOrNull
                    ?.let { images?.getOrNull(it)?.jsonObject?.get("uri")?.jsonPrimitive?.content }
                val id = uri?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                val ext = info["extensions"]?.jsonObject?.get("KHR_texture_transform")?.jsonObject
                val transform = if (ext == null) {
                    TextureTransform()
                } else {
                    TextureTransform(
                        offsetU = ext["offset"]?.jsonArray?.floatAt(0) ?: 0f,
                        offsetV = ext["offset"]?.jsonArray?.floatAt(1) ?: 0f,
                        scaleU = ext["scale"]?.jsonArray?.floatAt(0) ?: 1f,
                        scaleV = ext["scale"]?.jsonArray?.floatAt(1) ?: 1f,
                        rotation = ext["rotation"]?.jsonPrimitive?.floatOrNull ?: 0f,
                    )
                }
                return id to transform
            }

            val pbr = mat["pbrMetallicRoughness"] as? JsonObject ?: JsonObject(emptyMap())
            val normalInfo = mat["normalTexture"] as? JsonObject
            val occlusionInfo = mat["occlusionTexture"] as? JsonObject
            val matExtensions = mat["extensions"] as? JsonObject
            val emissiveStrengthExt = matExtensions?.get("KHR_materials_emissive_strength") as? JsonObject
            val iorExt = matExtensions?.get("KHR_materials_ior") as? JsonObject
            val specularExt = matExtensions?.get("KHR_materials_specular") as? JsonObject
            val clearcoatExt = matExtensions?.get("KHR_materials_clearcoat") as? JsonObject
            val sheenExt = matExtensions?.get("KHR_materials_sheen") as? JsonObject
            val anisotropyExt = matExtensions?.get("KHR_materials_anisotropy") as? JsonObject
            val unlit = matExtensions?.get("KHR_materials_unlit") is JsonObject
            val transmissionExt = matExtensions?.get("KHR_materials_transmission") as? JsonObject
            val volumeExt = matExtensions?.get("KHR_materials_volume") as? JsonObject
            val iridescenceExt = matExtensions?.get("KHR_materials_iridescence") as? JsonObject
            val diffuseTransmissionExt = matExtensions?.get("KHR_materials_diffuse_transmission") as? JsonObject
            val dispersionExt = matExtensions?.get("KHR_materials_dispersion") as? JsonObject
            val (baseTex, baseXform) = textureSlot(TextureSlot.BASE_COLOR, pbr["baseColorTexture"] as? JsonObject)
            val (mrTex, mrXform) = textureSlot(TextureSlot.METALLIC_ROUGHNESS, pbr["metallicRoughnessTexture"] as? JsonObject)
            val (normalTex, normalXform) = textureSlot(TextureSlot.NORMAL, normalInfo)
            val (emissiveTex, emissiveXform) = textureSlot(TextureSlot.EMISSIVE, mat["emissiveTexture"] as? JsonObject)
            val (occlusionTex, occlusionXform) = textureSlot(TextureSlot.OCCLUSION, occlusionInfo)
            val (specTex, specXform) = textureSlot(TextureSlot.SPECULAR, specularExt?.get("specularTexture") as? JsonObject)
            val (specColorTex, specColorXform) = textureSlot(TextureSlot.SPECULAR, specularExt?.get("specularColorTexture") as? JsonObject)
            val clearcoatNormalInfo = clearcoatExt?.get("clearcoatNormalTexture") as? JsonObject
            val (clearcoatTex, clearcoatXform) = textureSlot(TextureSlot.CLEARCOAT, clearcoatExt?.get("clearcoatTexture") as? JsonObject)
            val (clearcoatRoughnessTex, clearcoatRoughnessXform) = textureSlot(
                TextureSlot.CLEARCOAT_ROUGHNESS,
                clearcoatExt?.get("clearcoatRoughnessTexture") as? JsonObject,
            )
            val (clearcoatNormalTex, clearcoatNormalXform) = textureSlot(TextureSlot.CLEARCOAT_NORMAL, clearcoatNormalInfo)
            val (sheenColorTex, sheenColorXform) = textureSlot(TextureSlot.SHEEN_COLOR, sheenExt?.get("sheenColorTexture") as? JsonObject)
            val (sheenRoughnessTex, sheenRoughnessXform) = textureSlot(
                TextureSlot.SHEEN_ROUGHNESS,
                sheenExt?.get("sheenRoughnessTexture") as? JsonObject,
            )
            val (anisotropyTex, anisotropyXform) = textureSlot(TextureSlot.ANISOTROPY, anisotropyExt?.get("anisotropyTexture") as? JsonObject)
            val (transmissionTex, transmissionXform) = textureSlot(TextureSlot.BASE_COLOR, transmissionExt?.get("transmissionTexture") as? JsonObject)
            val (thicknessTex, thicknessXform) = textureSlot(TextureSlot.BASE_COLOR, volumeExt?.get("thicknessTexture") as? JsonObject)
            val (iridescenceTex, iridescenceXform) = textureSlot(
                TextureSlot.IRIDESCENCE,
                iridescenceExt?.get("iridescenceTexture") as? JsonObject,
            )
            val (iridescenceThicknessTex, iridescenceThicknessXform) = textureSlot(
                TextureSlot.IRIDESCENCE_THICKNESS,
                iridescenceExt?.get("iridescenceThicknessTexture") as? JsonObject,
            )
            val (diffuseTransmissionTex, diffuseTransmissionXform) = textureSlot(
                TextureSlot.DIFFUSE_TRANSMISSION,
                diffuseTransmissionExt?.get("diffuseTransmissionTexture") as? JsonObject,
            )
            val (diffuseTransmissionColorTex, diffuseTransmissionColorXform) = textureSlot(
                TextureSlot.DIFFUSE_TRANSMISSION_COLOR,
                diffuseTransmissionExt?.get("diffuseTransmissionColorTexture") as? JsonObject,
            )
            val primarySpecTex = specColorTex ?: specTex
            val primarySpecXform = if (specColorTex != null) specColorXform else specXform

            val normalScale = (normalInfo?.get("scale") as? JsonPrimitive)
                ?.floatOrNull
                ?.takeIf { it.isFinite() }
                ?: 1f
            val occlusionStrength = if (occlusionTex != null) {
                (occlusionInfo?.get("strength") as? JsonPrimitive)
                    ?.floatOrNull
                    ?.takeIf { it.isFinite() }
                    ?.coerceIn(0f, 1f)
                    ?: 1f
            } else {
                0f
            }
            val emissiveStrength = (emissiveStrengthExt?.get("emissiveStrength") as? JsonPrimitive)
                ?.floatOrNull
                ?.takeIf { it.isFinite() }
                ?.coerceAtLeast(0f)
                ?: 1f
            val ior = (iorExt?.get("ior") as? JsonPrimitive)
                ?.floatOrNull
                ?.takeIf { it.isFinite() }
                ?.coerceAtLeast(1f)
                ?: DEFAULT_IOR
            val specularFactor = (specularExt?.get("specularFactor") as? JsonPrimitive)
                ?.floatOrNull
                ?.takeIf { it.isFinite() }
                ?.coerceIn(0f, 1f)
                ?: 1f
            val rawSpecColor = (specularExt?.get("specularColorFactor") as? JsonArray)?.floatArray(3)
            val specularColorFactor = if (rawSpecColor != null && rawSpecColor.all { it.isFinite() }) {
                floatArrayOf(
                    rawSpecColor[0].coerceAtLeast(0f),
                    rawSpecColor[1].coerceAtLeast(0f),
                    rawSpecColor[2].coerceAtLeast(0f),
                )
            } else {
                floatArrayOf(1f, 1f, 1f)
            }
            val clearcoatFactor = (clearcoatExt?.get("clearcoatFactor") as? JsonPrimitive)
                ?.floatOrNull
                ?.takeIf { it.isFinite() }
                ?.coerceIn(0f, 1f)
                ?: 0f
            val clearcoatRoughnessFactor = (clearcoatExt?.get("clearcoatRoughnessFactor") as? JsonPrimitive)
                ?.floatOrNull
                ?.takeIf { it.isFinite() }
                ?.coerceIn(0f, 1f)
                ?: 0f
            val clearcoatNormalScale = (clearcoatNormalInfo?.get("scale") as? JsonPrimitive)
                ?.floatOrNull
                ?.takeIf { it.isFinite() }
                ?: 1f
            val rawSheenColor = (sheenExt?.get("sheenColorFactor") as? JsonArray)?.floatArray(3)
            val sheenColorFactor = if (rawSheenColor != null && rawSheenColor.all { it.isFinite() }) {
                floatArrayOf(
                    rawSheenColor[0].coerceIn(0f, 1f),
                    rawSheenColor[1].coerceIn(0f, 1f),
                    rawSheenColor[2].coerceIn(0f, 1f),
                )
            } else {
                floatArrayOf(0f, 0f, 0f)
            }
            val sheenRoughnessFactor = (sheenExt?.get("sheenRoughnessFactor") as? JsonPrimitive)
                ?.floatOrNull
                ?.takeIf { it.isFinite() }
                ?.coerceIn(0f, 1f)
                ?: 0f
            val anisotropyStrength = (anisotropyExt?.get("anisotropyStrength") as? JsonPrimitive)
                ?.floatOrNull
                ?.takeIf { it.isFinite() }
                ?.coerceIn(0f, 1f)
                ?: 0f
            val transmissionFactor = (transmissionExt?.get("transmissionFactor") as? JsonPrimitive)
                ?.floatOrNull
                ?.takeIf { it.isFinite() }
                ?.coerceIn(0f, 1f)
                ?: 0f
            val anisotropyRotation = (anisotropyExt?.get("anisotropyRotation") as? JsonPrimitive)
                ?.floatOrNull
                ?.takeIf { it.isFinite() }
                ?: 0f
            val thicknessFactor = (volumeExt?.get("thicknessFactor") as? JsonPrimitive)
                ?.floatOrNull
                ?.takeIf { it.isFinite() }
                ?.coerceAtLeast(0f)
                ?: 0f
            val attenuationDistance = (volumeExt?.get("attenuationDistance") as? JsonPrimitive)
                ?.floatOrNull
                ?.takeIf { it.isFinite() && it > 0f }
                ?: Float.POSITIVE_INFINITY
            val rawAttenuationColor = (volumeExt?.get("attenuationColor") as? JsonArray)?.floatArray(3)
            val attenuationColor = if (rawAttenuationColor != null && rawAttenuationColor.all { it.isFinite() }) {
                floatArrayOf(
                    rawAttenuationColor[0].coerceIn(0f, 1f),
                    rawAttenuationColor[1].coerceIn(0f, 1f),
                    rawAttenuationColor[2].coerceIn(0f, 1f),
                )
            } else {
                floatArrayOf(1f, 1f, 1f)
            }
            val iridescenceFactor = (iridescenceExt?.get("iridescenceFactor") as? JsonPrimitive)
                ?.floatOrNull
                ?.takeIf { it.isFinite() }
                ?.coerceIn(0f, 1f)
                ?: 0f
            val iridescenceIor = (iridescenceExt?.get("iridescenceIor") as? JsonPrimitive)
                ?.floatOrNull
                ?.takeIf { it.isFinite() }
                ?.coerceAtLeast(1f)
                ?: DEFAULT_IRIDESCENCE_IOR
            val iridescenceThicknessMinimum = (iridescenceExt?.get("iridescenceThicknessMinimum") as? JsonPrimitive)
                ?.floatOrNull
                ?.takeIf { it.isFinite() }
                ?.coerceAtLeast(0f)
                ?: DEFAULT_IRIDESCENCE_THICKNESS_MINIMUM
            val iridescenceThicknessMaximum = (iridescenceExt?.get("iridescenceThicknessMaximum") as? JsonPrimitive)
                ?.floatOrNull
                ?.takeIf { it.isFinite() }
                ?.coerceAtLeast(0f)
                ?: DEFAULT_IRIDESCENCE_THICKNESS_MAXIMUM
            val diffuseTransmissionFactor = (diffuseTransmissionExt?.get("diffuseTransmissionFactor") as? JsonPrimitive)
                ?.floatOrNull
                ?.takeIf { it.isFinite() }
                ?.coerceIn(0f, 1f)
                ?: 0f
            val rawDiffuseTransmissionColor =
                (diffuseTransmissionExt?.get("diffuseTransmissionColorFactor") as? JsonArray)?.floatArray(3)
            val diffuseTransmissionColorFactor =
                if (rawDiffuseTransmissionColor != null && rawDiffuseTransmissionColor.all { it.isFinite() }) {
                    floatArrayOf(
                        rawDiffuseTransmissionColor[0].coerceIn(0f, 1f),
                        rawDiffuseTransmissionColor[1].coerceIn(0f, 1f),
                        rawDiffuseTransmissionColor[2].coerceIn(0f, 1f),
                    )
                } else {
                    floatArrayOf(1f, 1f, 1f)
                }
            val dispersion = (dispersionExt?.get("dispersion") as? JsonPrimitive)
                ?.floatOrNull
                ?.takeIf { it.isFinite() }
                ?.coerceAtLeast(0f)
                ?: 0f

            return GltfMaterial(
                baseColor = pbr["baseColorFactor"]?.jsonArray?.floatArray(4) ?: floatArrayOf(1f, 1f, 1f, 1f),
                metallicFactor = pbr["metallicFactor"]?.jsonPrimitive?.floatOrNull?.coerceIn(0f, 1f) ?: 1f,
                roughnessFactor = pbr["roughnessFactor"]?.jsonPrimitive?.floatOrNull?.coerceIn(0f, 1f) ?: 1f,
                emissive = mat["emissiveFactor"]?.jsonArray?.floatArray(3) ?: floatArrayOf(0f, 0f, 0f),
                alphaMode = when (mat["alphaMode"]?.jsonPrimitive?.content) {
                    "MASK" -> AlphaMode.MASK
                    "BLEND" -> AlphaMode.BLEND
                    else -> AlphaMode.OPAQUE
                },
                alphaCutoff = mat["alphaCutoff"]?.jsonPrimitive?.floatOrNull?.coerceIn(0f, 1f) ?: 0.5f,
                doubleSided = mat["doubleSided"]?.jsonPrimitive?.booleanOrNull ?: false,
                textures = mapOfNotNull(
                    TextureSlot.BASE_COLOR to baseTex,
                    TextureSlot.NORMAL to normalTex,
                    TextureSlot.METALLIC_ROUGHNESS to mrTex,
                    TextureSlot.EMISSIVE to emissiveTex,
                    TextureSlot.OCCLUSION to occlusionTex,
                    TextureSlot.SPECULAR to primarySpecTex,
                    TextureSlot.CLEARCOAT to clearcoatTex,
                    TextureSlot.CLEARCOAT_ROUGHNESS to clearcoatRoughnessTex,
                    TextureSlot.CLEARCOAT_NORMAL to clearcoatNormalTex,
                    TextureSlot.SHEEN_COLOR to sheenColorTex,
                    TextureSlot.SHEEN_ROUGHNESS to sheenRoughnessTex,
                    TextureSlot.ANISOTROPY to anisotropyTex,
                    TextureSlot.IRIDESCENCE to iridescenceTex,
                    TextureSlot.IRIDESCENCE_THICKNESS to iridescenceThicknessTex,
                    TextureSlot.DIFFUSE_TRANSMISSION to diffuseTransmissionTex,
                    TextureSlot.DIFFUSE_TRANSMISSION_COLOR to diffuseTransmissionColorTex,
                ),
                transforms = mapOf(
                    TextureSlot.BASE_COLOR to baseXform,
                    TextureSlot.NORMAL to normalXform,
                    TextureSlot.METALLIC_ROUGHNESS to mrXform,
                    TextureSlot.EMISSIVE to emissiveXform,
                    TextureSlot.OCCLUSION to occlusionXform,
                    TextureSlot.SPECULAR to primarySpecXform,
                    TextureSlot.CLEARCOAT to clearcoatXform,
                    TextureSlot.CLEARCOAT_ROUGHNESS to clearcoatRoughnessXform,
                    TextureSlot.CLEARCOAT_NORMAL to clearcoatNormalXform,
                    TextureSlot.SHEEN_COLOR to sheenColorXform,
                    TextureSlot.SHEEN_ROUGHNESS to sheenRoughnessXform,
                    TextureSlot.ANISOTROPY to anisotropyXform,
                    TextureSlot.IRIDESCENCE to iridescenceXform,
                    TextureSlot.IRIDESCENCE_THICKNESS to iridescenceThicknessXform,
                    TextureSlot.DIFFUSE_TRANSMISSION to diffuseTransmissionXform,
                    TextureSlot.DIFFUSE_TRANSMISSION_COLOR to diffuseTransmissionColorXform,
                ),
                normalScale = normalScale,
                occlusionStrength = occlusionStrength,
                emissiveStrength = emissiveStrength,
                ior = ior,
                specularFactor = specularFactor,
                specularColorFactor = specularColorFactor,
                specularTextureId = specTex,
                specularTextureTransform = specXform,
                specularColorTextureId = specColorTex,
                specularColorTextureTransform = specColorXform,
                clearcoatFactor = clearcoatFactor,
                clearcoatRoughnessFactor = clearcoatRoughnessFactor,
                clearcoatNormalScale = clearcoatNormalScale,
                sheenColorFactor = sheenColorFactor,
                sheenRoughnessFactor = sheenRoughnessFactor,
                anisotropyStrength = anisotropyStrength,
                anisotropyRotation = anisotropyRotation,
                unlit = unlit,
                transmissionFactor = transmissionFactor,
                transmissionTextureId = transmissionTex,
                transmissionTextureTransform = transmissionXform,
                thicknessFactor = thicknessFactor,
                thicknessTextureId = thicknessTex,
                thicknessTextureTransform = thicknessXform,
                attenuationDistance = attenuationDistance,
                attenuationColor = attenuationColor,
                iridescenceFactor = iridescenceFactor,
                iridescenceIor = iridescenceIor,
                iridescenceThicknessMinimum = iridescenceThicknessMinimum,
                iridescenceThicknessMaximum = iridescenceThicknessMaximum,
                diffuseTransmissionFactor = diffuseTransmissionFactor,
                diffuseTransmissionColorFactor = diffuseTransmissionColorFactor,
                dispersion = dispersion,
            )
        }

        private fun JsonArray.floatAt(i: Int): Float? = getOrNull(i)?.jsonPrimitive?.floatOrNull

        private fun JsonArray.floatArray(n: Int): FloatArray? {
            if (size < n) return null
            val out = FloatArray(n)
            for (i in 0 until n) out[i] = floatAt(i) ?: return null
            return out
        }

        private fun <K, V> mapOfNotNull(vararg pairs: Pair<K, V?>): Map<K, V> = pairs.mapNotNull { (k, v) -> if (v == null) null else k to v }.toMap()
    }
}

/**
 * One per-face override, as carried in the `od` array of a 0x4175 payload
 * (LLGLTFMaterial::applyOverrideLLSD, pinned cf58687). Every field is nullable:
 * absent means "this override does not touch the field" — the trunk tracks
 * presence, so it does not need the official viewer's epsilon-nudge hack for
 * default-valued overrides.
 */
data class MaterialOverride(
    val baseColor: FloatArray? = null,
    val emissive: FloatArray? = null,
    val metallicFactor: Float? = null,
    val roughnessFactor: Float? = null,
    val alphaMode: AlphaMode? = null,
    val alphaCutoff: Float? = null,
    val doubleSided: Boolean? = null,
    /** Texture UUIDs by wire 0x4175 slot index ([WIRE_OVERRIDE_TEXTURE_SLOTS]); null entries are untouched. */
    val textures: List<UUID?> = emptyList(),
    val transforms: Map<TextureSlot, TextureTransformOverride> = emptyMap(),
    val ior: Float? = null,
    val specularFactor: Float? = null,
    val specularColorFactor: FloatArray? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MaterialOverride) return false
        return nullableFloatArrayEquals(baseColor, other.baseColor) &&
            nullableFloatArrayEquals(emissive, other.emissive) &&
            metallicFactor == other.metallicFactor &&
            roughnessFactor == other.roughnessFactor &&
            alphaMode == other.alphaMode &&
            alphaCutoff == other.alphaCutoff &&
            doubleSided == other.doubleSided &&
            textures == other.textures &&
            transforms == other.transforms &&
            ior == other.ior &&
            specularFactor == other.specularFactor &&
            nullableFloatArrayEquals(specularColorFactor, other.specularColorFactor)
    }

    override fun hashCode(): Int {
        var result = baseColor?.contentHashCode() ?: 0
        result = 31 * result + (emissive?.contentHashCode() ?: 0)
        result = 31 * result + (metallicFactor?.hashCode() ?: 0)
        result = 31 * result + (roughnessFactor?.hashCode() ?: 0)
        result = 31 * result + (alphaMode?.hashCode() ?: 0)
        result = 31 * result + (alphaCutoff?.hashCode() ?: 0)
        result = 31 * result + (doubleSided?.hashCode() ?: 0)
        result = 31 * result + textures.hashCode()
        result = 31 * result + transforms.hashCode()
        result = 31 * result + (ior?.hashCode() ?: 0)
        result = 31 * result + (specularFactor?.hashCode() ?: 0)
        result = 31 * result + (specularColorFactor?.contentHashCode() ?: 0)
        return result
    }

    private fun nullableFloatArrayEquals(a: FloatArray?, b: FloatArray?): Boolean = when {
        a === b -> true
        a == null || b == null -> false
        else -> a.contentEquals(b)
    }

    companion object {
        /** Parse one per-face override map (an element of the 0x4175 `od` array). */
        fun parse(map: Map<*, *>): MaterialOverride {
            fun numbers(key: String, n: Int): FloatArray? {
                val list = map[key] as? List<*> ?: return null
                if (list.size < n) return null
                val out = FloatArray(n)
                for (i in 0 until n) out[i] = (list[i] as? Number)?.toFloat() ?: return null
                return out
            }
            fun real(key: String): Float? = (map[key] as? Number)?.toFloat()
            // "am" is an integer AlphaMode at the pinned commit (0 OPAQUE / 1 BLEND /
            // 2 MASK); the string form ("MASK"/"BLEND") is accepted too, for tolerance.
            val alphaMode = when (val am = map["am"]) {
                is Number -> when (am.toInt()) {
                    1 -> AlphaMode.BLEND
                    2 -> AlphaMode.MASK
                    else -> AlphaMode.OPAQUE
                }

                is String -> when (am) {
                    "MASK" -> AlphaMode.MASK
                    "BLEND" -> AlphaMode.BLEND
                    else -> AlphaMode.OPAQUE
                }

                else -> null
            }
            val texList = (map["tex"] as? List<*>)?.map { el ->
                when (el) {
                    is UUID -> el
                    is String -> runCatching { UUID.fromString(el) }.getOrNull()
                    else -> null
                }
            } ?: emptyList()
            val transforms = LinkedHashMap<TextureSlot, TextureTransformOverride>()
            val ti = map["ti"] as? List<*>
            if (ti != null) {
                for (i in WIRE_OVERRIDE_TEXTURE_SLOTS.indices) {
                    val slot = WIRE_OVERRIDE_TEXTURE_SLOTS[i]
                    val entry = ti.getOrNull(i) as? Map<*, *> ?: continue
                    val oList = entry["o"] as? List<*>
                    val sList = entry["s"] as? List<*>
                    val overrideXform = TextureTransformOverride(
                        offsetU = (oList?.getOrNull(0) as? Number)?.toFloat(),
                        offsetV = (oList?.getOrNull(1) as? Number)?.toFloat(),
                        scaleU = (sList?.getOrNull(0) as? Number)?.toFloat(),
                        scaleV = (sList?.getOrNull(1) as? Number)?.toFloat(),
                        rotation = (entry["r"] as? Number)?.toFloat(),
                    )
                    if (!overrideXform.isEmpty) {
                        transforms[slot] = overrideXform
                    }
                }
            }
            return MaterialOverride(
                baseColor = numbers("bc", 4),
                emissive = numbers("ec", 3),
                metallicFactor = real("mf"),
                roughnessFactor = real("rf"),
                alphaMode = alphaMode,
                alphaCutoff = real("ac"),
                doubleSided = map["ds"] as? Boolean,
                textures = texList,
                transforms = transforms,
                ior = real("ior"),
                specularFactor = real("sf"),
                specularColorFactor = numbers("sc", 3),
            )
        }
    }
}

/** One 0x4175 payload: the object's local id plus its per-face overrides. */
data class OverridePayload(val localId: Int, val faces: List<Pair<Int, MaterialOverride>>)

/** The 0x4175 wire ceiling: at most MAX_TES faces per message (llmin(tes.size(), MAX_TES)). */
const val MAX_TES = 45

/**
 * ExtraParams type for the per-face base glTF material UUIDs (design §6, step 3b;
 * pinned official viewer cf58687, indra/llprimitive/llprimitive.h:100–113,
 * anonymous enum in LLNetworkData). 0x50 is PARAMS_RESERVED (server-side), NOT
 * the render-material type — an earlier 0x50 guess was wrong and is withdrawn.
 */
const val PARAMS_RENDER_MATERIAL = 0x80

/**
 * Parse an LLRenderMaterialParams payload (the ParamData of a PARAMS_RENDER_MATERIAL
 * extra parameter in an ObjectUpdate): a U8 entry count followed by [count] entries
 * of (U8 te_idx, 16-byte UUID) (LLRenderMaterialParams::unpack, llprimitive.cpp:2350;
 * OpenSim PrimitiveBaseShape.ReadRenderMaterials). Returns a face-indexed list where
 * omitted faces have the null UUID. Throws IllegalArgumentException when the bytes
 * are empty or too short for the claimed count.
 */
fun parseRenderMaterialParams(data: ByteArray): List<java.util.UUID> {
    if (data.isEmpty()) throw IllegalArgumentException("RenderMaterialParams: empty payload")
    val count = data[0].toInt() and 0xFF
    require(1 + count * 17 <= data.size) { "RenderMaterialParams: count $count exceeds payload" }
    if (count == 0) return emptyList()
    val entries = ArrayList<Pair<Int, java.util.UUID>>(count)
    var maxFace = -1
    var p = 1
    repeat(count) {
        val teIdx = data[p++].toInt() and 0xFF
        var msb = 0L
        var lsb = 0L
        for (i in 0 until 8) msb = (msb shl 8) or (data[p + i].toLong() and 0xFF)
        for (i in 8 until 16) lsb = (lsb shl 8) or (data[p + i].toLong() and 0xFF)
        p += 16
        entries += teIdx to java.util.UUID(msb, lsb)
        if (teIdx > maxFace) maxFace = teIdx
    }
    val out = MutableList(maxFace + 1) { java.util.UUID(0, 0) }
    for ((teIdx, id) in entries) out[teIdx] = id
    return out
}

/**
 * Encode an LLRenderMaterialParams payload: a U8 entry count followed by one
 * (U8 te_idx, 16-byte big-endian UUID) entry per face — the inverse of
 * [parseRenderMaterialParams] and the ParamData the viewer sends in
 * ObjectExtraParams for type 0x80 (LLRenderMaterialParams::pack / OpenSim
 * PrimitiveBaseShape.ReadRenderMaterials).
 */
fun renderMaterialPayload(ids: List<java.util.UUID>): ByteArray {
    require(ids.size <= 255) { "RenderMaterialParams: count ${ids.size} exceeds U8 max" }
    val out = ByteArray(1 + ids.size * 17)
    out[0] = ids.size.toByte()
    var p = 1
    ids.forEachIndexed { idx, id ->
        out[p++] = idx.toByte()
        for (s in 56 downTo 0 step 8) out[p++] = ((id.mostSignificantBits ushr s) and 0xFF).toByte()
        for (s in 56 downTo 0 step 8) out[p++] = ((id.leastSignificantBits ushr s) and 0xFF).toByte()
    }
    return out
}

/** GenericStreamingMessage method for GLTF material overrides (llgenericstreamingmessage.h L37–40). */
const val METHOD_GLTF_MATERIAL_OVERRIDE = 0x4175

/**
 * Parse a GenericStreamingMessage 0x4175 payload (LLSD Notation, keys `id`/`te`/`od`).
 * Faces beyond [MAX_TES] are dropped, matching the official viewer's llmin cap.
 * Faces not listed keep no override — the caller nulls any existing override for
 * them (LLGLTFMaterialList::applyOverrideMessage). The GenericStreamingMessage
 * codec arm that delivers this payload to this parser is a later chunk.
 */
fun parseOverridePayload(data: ByteArray): OverridePayload {
    val top = LlsdBinary.parse(data).value as? Map<*, *>
        ?: throw IllegalArgumentException("0x4175 payload is not an LLSD map")
    val localId = (top["id"] as? Number)?.toInt()
        ?: throw IllegalArgumentException("0x4175 payload has no id")
    val tes = (top["te"] as? List<*>)?.mapNotNull { (it as? Number)?.toInt() }
        ?: throw IllegalArgumentException("0x4175 payload has no te array")
    val ods = (top["od"] as? List<*>) ?: emptyList<Any?>()
    val faces = tes.take(MAX_TES).mapIndexed { i, face ->
        face to ((ods.getOrNull(i) as? Map<*, *>)?.let { MaterialOverride.parse(it) } ?: MaterialOverride())
    }
    return OverridePayload(localId, faces)
}

/**
 * The effective PBR values for one face after asset + override resolution:
 * per field, override → base asset → sDefault. Factors clamp to [0,1]
 * (setFromModel clamps; applyOverrideLLSD does not, so resolve clamps).
 * The face colour × texture multiply happens in the renderer; [baseColor] here
 * is the material factor only.
 */
data class ResolvedPbr(
    val baseColor: FloatArray,
    val metallic: Float,
    val roughness: Float,
    val emissive: FloatArray,
    val alphaMode: AlphaMode,
    val alphaCutoff: Float,
    val doubleSided: Boolean,
    val textures: Map<TextureSlot, UUID>,
    val transforms: Map<TextureSlot, TextureTransform>,
    val normalScale: Float = 1f,
    val occlusionStrength: Float = if (TextureSlot.OCCLUSION in textures) 1f else 0f,
    val emissiveStrength: Float = 1f,
    val legacySpecular: LegacySpecularParams? = null,
    val ior: Float = GltfMaterial.DEFAULT_IOR,
    val specularFactor: Float = 1f,
    val specularColorFactor: FloatArray = floatArrayOf(1f, 1f, 1f),
    val specularTextureId: UUID? = textures[TextureSlot.SPECULAR],
    val specularTextureTransform: TextureTransform = transforms[TextureSlot.SPECULAR] ?: TextureTransform(),
    val specularColorTextureId: UUID? = textures[TextureSlot.SPECULAR],
    val specularColorTextureTransform: TextureTransform = transforms[TextureSlot.SPECULAR] ?: TextureTransform(),
    val specularChannelMode: SpecularChannelMode = SpecularChannelMode.derive(
        specularTextureId = specularTextureId,
        specularTextureTransform = specularTextureTransform,
        specularColorTextureId = specularColorTextureId,
        specularColorTextureTransform = specularColorTextureTransform,
    ),
    val clearcoatFactor: Float = 0f,
    val clearcoatRoughnessFactor: Float = 0f,
    val clearcoatNormalScale: Float = 1f,
    val sheenColorFactor: FloatArray = floatArrayOf(0f, 0f, 0f),
    val sheenRoughnessFactor: Float = 0f,
    val anisotropyStrength: Float = 0f,
    val anisotropyRotation: Float = 0f,
    val unlit: Boolean = false,
    val transmissionFactor: Float = 0f,
    val transmissionTextureId: UUID? = null,
    val transmissionTextureTransform: TextureTransform = TextureTransform(),
    val thicknessFactor: Float = 0f,
    val thicknessTextureId: UUID? = null,
    val thicknessTextureTransform: TextureTransform = TextureTransform(),
    val attenuationDistance: Float = Float.POSITIVE_INFINITY,
    val attenuationColor: FloatArray = floatArrayOf(1f, 1f, 1f),
    val iridescenceFactor: Float = 0f,
    val iridescenceIor: Float = GltfMaterial.DEFAULT_IRIDESCENCE_IOR,
    val iridescenceThicknessMinimum: Float = GltfMaterial.DEFAULT_IRIDESCENCE_THICKNESS_MINIMUM,
    val iridescenceThicknessMaximum: Float = GltfMaterial.DEFAULT_IRIDESCENCE_THICKNESS_MAXIMUM,
    val diffuseTransmissionFactor: Float = 0f,
    val diffuseTransmissionColorFactor: FloatArray = floatArrayOf(1f, 1f, 1f),
    val dispersion: Float = 0f,
) {
    /** True when any extended PBR texture slot (clearcoat, sheen, anisotropy, iridescence, or diffuse transmission) is present. */
    val hasExtendedPbrTextures: Boolean
        get() = TextureSlot.CLEARCOAT in textures ||
            TextureSlot.CLEARCOAT_ROUGHNESS in textures ||
            TextureSlot.CLEARCOAT_NORMAL in textures ||
            TextureSlot.SHEEN_COLOR in textures ||
            TextureSlot.SHEEN_ROUGHNESS in textures ||
            TextureSlot.ANISOTROPY in textures ||
            TextureSlot.IRIDESCENCE in textures ||
            TextureSlot.IRIDESCENCE_THICKNESS in textures ||
            TextureSlot.DIFFUSE_TRANSMISSION in textures ||
            TextureSlot.DIFFUSE_TRANSMISSION_COLOR in textures

    /**
     * Computes Beer-Lambert linear RGB absorption coefficients (`-ln(clamp(attenuationColor, 1e-5, 1.0)) / attenuationDistance`)
     * for Filament's `material.absorption` input when [attenuationDistance] is positive and finite,
     * or `(0, 0, 0)` otherwise.
     */
    fun computeAbsorption(): FloatArray = computeAbsorption(attenuationColor, attenuationDistance)

    /**
     * Projects this resolved PBR state back into a full [GltfMaterial] carrying every base and
     * extended PBR property (clearcoat, sheen, anisotropy, unlit, transmission, thickness, and
     * volume attenuation) so wire serialization via [GltfMaterial.toGltfJson] preserves full fidelity.
     */
    fun toGltfMaterial(): GltfMaterial = GltfMaterial(
        baseColor = baseColor.copyOf(),
        metallicFactor = metallic,
        roughnessFactor = roughness,
        emissive = emissive.copyOf(),
        alphaMode = alphaMode,
        alphaCutoff = alphaCutoff,
        doubleSided = doubleSided,
        textures = textures.toMap(),
        transforms = transforms.toMap(),
        normalScale = normalScale,
        occlusionStrength = occlusionStrength,
        emissiveStrength = emissiveStrength,
        ior = ior,
        specularFactor = specularFactor,
        specularColorFactor = specularColorFactor.copyOf(),
        specularTextureId = specularTextureId,
        specularTextureTransform = specularTextureTransform,
        specularColorTextureId = specularColorTextureId,
        specularColorTextureTransform = specularColorTextureTransform,
        clearcoatFactor = clearcoatFactor,
        clearcoatRoughnessFactor = clearcoatRoughnessFactor,
        clearcoatNormalScale = clearcoatNormalScale,
        sheenColorFactor = sheenColorFactor.copyOf(),
        sheenRoughnessFactor = sheenRoughnessFactor,
        anisotropyStrength = anisotropyStrength,
        anisotropyRotation = anisotropyRotation,
        unlit = unlit,
        transmissionFactor = transmissionFactor,
        transmissionTextureId = transmissionTextureId,
        transmissionTextureTransform = transmissionTextureTransform,
        thicknessFactor = thicknessFactor,
        thicknessTextureId = thicknessTextureId,
        thicknessTextureTransform = thicknessTextureTransform,
        attenuationDistance = attenuationDistance,
        attenuationColor = attenuationColor.copyOf(),
        iridescenceFactor = iridescenceFactor,
        iridescenceIor = iridescenceIor,
        iridescenceThicknessMinimum = iridescenceThicknessMinimum,
        iridescenceThicknessMaximum = iridescenceThicknessMaximum,
        diffuseTransmissionFactor = diffuseTransmissionFactor,
        diffuseTransmissionColorFactor = diffuseTransmissionColorFactor.copyOf(),
        dispersion = dispersion,
    )

    companion object {
        private const val MIN_ATTENUATION_CHANNEL: Float = 1e-5f

        /**
         * Pure Beer-Lambert absorption helper: returns `-ln(clamp(c, 1e-5, 1.0)) / distance` per RGB
         * channel when [attenuationDistance] is positive and finite, or `(0, 0, 0)` otherwise.
         */
        fun computeAbsorption(attenuationColor: FloatArray, attenuationDistance: Float): FloatArray {
            if (!attenuationDistance.isFinite() || attenuationDistance <= 0f) {
                return floatArrayOf(0f, 0f, 0f)
            }
            return FloatArray(3) { idx ->
                val c = attenuationColor.getOrElse(idx) { 1f }
                    .takeIf { it.isFinite() }
                    ?.coerceIn(MIN_ATTENUATION_CHANNEL, 1f)
                    ?: 1f
                val value = (-ln(c.toDouble()) / attenuationDistance.toDouble()).toFloat()
                if (value.isFinite() && value > 0f) value else 0f
            }
        }
        private val WIRE_SPECULAR_OVERRIDE_INDEX: Int = WIRE_OVERRIDE_TEXTURE_SLOTS.indexOf(TextureSlot.SPECULAR)

        fun resolve(base: GltfMaterial?, override: MaterialOverride?): ResolvedPbr {
            val o = override
            val textures = LinkedHashMap<TextureSlot, UUID>()
            textures.putAll(base?.textures ?: emptyMap())
            val baseMrId = base?.textures?.get(TextureSlot.METALLIC_ROUGHNESS)
            val baseOccId = base?.textures?.get(TextureSlot.OCCLUSION)
            val basePackedOrm = baseMrId != null && baseOccId != null && baseMrId == baseOccId
            val baseMrXform = base?.transforms?.get(TextureSlot.METALLIC_ROUGHNESS) ?: TextureTransform()
            val baseOccXform = base?.transforms?.get(TextureSlot.OCCLUSION) ?: TextureTransform()
            val basePackedOrmTransform = basePackedOrm && baseMrXform == baseOccXform

            o?.textures?.forEachIndexed { i, id ->
                val slot = wireOverrideSlot(i) ?: return@forEachIndexed
                if (id != null) textures[slot] = id
            }
            val overrideMrId = o?.textures?.getOrNull(TextureSlot.METALLIC_ROUGHNESS.ordinal)
            if (basePackedOrm && overrideMrId != null) {
                textures[TextureSlot.OCCLUSION] = overrideMrId
            }

            val transforms = LinkedHashMap<TextureSlot, TextureTransform>()
            transforms.putAll(base?.transforms ?: emptyMap())
            o?.transforms?.forEach { (slot, xformOverride) ->
                if (!xformOverride.isEmpty) {
                    val baseXform = transforms[slot] ?: TextureTransform()
                    transforms[slot] = xformOverride.applyTo(baseXform)
                }
            }
            val overrideMrXform = o?.transforms?.get(TextureSlot.METALLIC_ROUGHNESS)
            val overrideOccXform = o?.transforms?.get(TextureSlot.OCCLUSION)
            if (basePackedOrmTransform && overrideMrXform != null && !overrideMrXform.isEmpty &&
                (overrideOccXform == null || overrideOccXform.isEmpty)
            ) {
                transforms[TextureSlot.OCCLUSION] = overrideMrXform.applyTo(baseOccXform)
            }

            // Preserve split glTF KHR_materials_specular texture references & transforms, while
            // Second Life 0x4175 wire index 4 overrides replace the slot in PACKED_RGBA mode.
            val baseHasExplicitSpecularRefs = base != null &&
                (base.specularTextureId != null || base.specularColorTextureId != null)
            var resolvedSpecTexId: UUID? = if (baseHasExplicitSpecularRefs) {
                base.specularTextureId
            } else {
                base?.textures?.get(TextureSlot.SPECULAR)
            }
            var resolvedSpecTexXform: TextureTransform = if (baseHasExplicitSpecularRefs) {
                base.specularTextureTransform
            } else {
                base?.transforms?.get(TextureSlot.SPECULAR) ?: TextureTransform()
            }
            var resolvedSpecColorTexId: UUID? = if (baseHasExplicitSpecularRefs) {
                base.specularColorTextureId
            } else {
                base?.textures?.get(TextureSlot.SPECULAR)
            }
            var resolvedSpecColorTexXform: TextureTransform = if (baseHasExplicitSpecularRefs) {
                base.specularColorTextureTransform
            } else {
                base?.transforms?.get(TextureSlot.SPECULAR) ?: TextureTransform()
            }
            val overrideSpecId = o?.textures?.getOrNull(WIRE_SPECULAR_OVERRIDE_INDEX)
            val overrideSpecXform = o?.transforms?.get(TextureSlot.SPECULAR)
            if (overrideSpecId != null) {
                val packedSpecXform = transforms[TextureSlot.SPECULAR] ?: TextureTransform()
                resolvedSpecTexId = overrideSpecId
                resolvedSpecColorTexId = overrideSpecId
                resolvedSpecTexXform = packedSpecXform
                resolvedSpecColorTexXform = packedSpecXform
            } else if (overrideSpecXform != null && !overrideSpecXform.isEmpty) {
                if (resolvedSpecTexId != null) {
                    resolvedSpecTexXform = overrideSpecXform.applyTo(resolvedSpecTexXform)
                }
                if (resolvedSpecColorTexId != null) {
                    resolvedSpecColorTexXform = overrideSpecXform.applyTo(resolvedSpecColorTexXform)
                }
            }
            val specularChannelMode = SpecularChannelMode.derive(
                specularTextureId = resolvedSpecTexId,
                specularTextureTransform = resolvedSpecTexXform,
                specularColorTextureId = resolvedSpecColorTexId,
                specularColorTextureTransform = resolvedSpecColorTexXform,
            )

            val hasOcclusion = textures[TextureSlot.OCCLUSION] != null
            val occlusionStrength = if (hasOcclusion) {
                (base?.occlusionStrength ?: 1f).takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 1f
            } else {
                0f
            }
            val resolvedIor = (o?.ior ?: base?.ior ?: GltfMaterial.DEFAULT_IOR)
                .takeIf { it.isFinite() }
                ?.coerceAtLeast(1f)
                ?: GltfMaterial.DEFAULT_IOR
            val resolvedSpecularFactor = (o?.specularFactor ?: base?.specularFactor ?: 1f)
                .takeIf { it.isFinite() }
                ?.coerceIn(0f, 1f)
                ?: 1f
            val rawSpecColor = o?.specularColorFactor ?: base?.specularColorFactor
            val resolvedSpecularColorFactor = if (rawSpecColor != null) {
                FloatArray(3) { idx ->
                    rawSpecColor.getOrElse(idx) { 1f }
                        .takeIf { it.isFinite() }
                        ?.coerceAtLeast(0f)
                        ?: 1f
                }
            } else {
                floatArrayOf(1f, 1f, 1f)
            }
            val resolvedClearcoatFactor = (base?.clearcoatFactor ?: 0f)
                .takeIf { it.isFinite() }
                ?.coerceIn(0f, 1f)
                ?: 0f
            val resolvedClearcoatRoughnessFactor = (base?.clearcoatRoughnessFactor ?: 0f)
                .takeIf { it.isFinite() }
                ?.coerceIn(0f, 1f)
                ?: 0f
            val resolvedClearcoatNormalScale = (base?.clearcoatNormalScale ?: 1f)
                .takeIf { it.isFinite() }
                ?: 1f
            val rawSheenColor = base?.sheenColorFactor
            val resolvedSheenColorFactor = if (rawSheenColor != null) {
                FloatArray(3) { idx ->
                    rawSheenColor.getOrElse(idx) { 0f }
                        .takeIf { it.isFinite() }
                        ?.coerceIn(0f, 1f)
                        ?: 0f
                }
            } else {
                floatArrayOf(0f, 0f, 0f)
            }
            val resolvedSheenRoughnessFactor = (base?.sheenRoughnessFactor ?: 0f)
                .takeIf { it.isFinite() }
                ?.coerceIn(0f, 1f)
                ?: 0f
            val resolvedAnisotropyStrength = (base?.anisotropyStrength ?: 0f)
                .takeIf { it.isFinite() }
                ?.coerceIn(0f, 1f)
                ?: 0f
            val resolvedAnisotropyRotation = (base?.anisotropyRotation ?: 0f)
                .takeIf { it.isFinite() }
                ?: 0f
            val resolvedUnlit = base?.unlit ?: false
            val resolvedTransmissionFactor = (base?.transmissionFactor ?: 0f)
                .takeIf { it.isFinite() }
                ?.coerceIn(0f, 1f)
                ?: 0f
            val resolvedThicknessFactor = (base?.thicknessFactor ?: 0f)
                .takeIf { it.isFinite() }
                ?.coerceAtLeast(0f)
                ?: 0f
            val resolvedAttenuationDistance = (base?.attenuationDistance ?: Float.POSITIVE_INFINITY)
                .takeIf { it.isFinite() && it > 0f }
                ?: Float.POSITIVE_INFINITY
            val rawAttenuationColor = base?.attenuationColor
            val resolvedAttenuationColor = if (rawAttenuationColor != null) {
                FloatArray(3) { idx ->
                    rawAttenuationColor.getOrElse(idx) { 1f }
                        .takeIf { it.isFinite() }
                        ?.coerceIn(0f, 1f)
                        ?: 1f
                }
            } else {
                floatArrayOf(1f, 1f, 1f)
            }
            val resolvedIridescenceFactor = (base?.iridescenceFactor ?: 0f)
                .takeIf { it.isFinite() }
                ?.coerceIn(0f, 1f)
                ?: 0f
            val resolvedIridescenceIor = (base?.iridescenceIor ?: GltfMaterial.DEFAULT_IRIDESCENCE_IOR)
                .takeIf { it.isFinite() }
                ?.coerceAtLeast(1f)
                ?: GltfMaterial.DEFAULT_IRIDESCENCE_IOR
            val resolvedIridescenceThicknessMinimum =
                (base?.iridescenceThicknessMinimum ?: GltfMaterial.DEFAULT_IRIDESCENCE_THICKNESS_MINIMUM)
                    .takeIf { it.isFinite() }
                    ?.coerceAtLeast(0f)
                    ?: GltfMaterial.DEFAULT_IRIDESCENCE_THICKNESS_MINIMUM
            val resolvedIridescenceThicknessMaximum =
                (base?.iridescenceThicknessMaximum ?: GltfMaterial.DEFAULT_IRIDESCENCE_THICKNESS_MAXIMUM)
                    .takeIf { it.isFinite() }
                    ?.coerceAtLeast(0f)
                    ?: GltfMaterial.DEFAULT_IRIDESCENCE_THICKNESS_MAXIMUM
            val resolvedDiffuseTransmissionFactor = (base?.diffuseTransmissionFactor ?: 0f)
                .takeIf { it.isFinite() }
                ?.coerceIn(0f, 1f)
                ?: 0f
            val rawDiffuseTransmissionColor = base?.diffuseTransmissionColorFactor
            val resolvedDiffuseTransmissionColorFactor = if (rawDiffuseTransmissionColor != null) {
                FloatArray(3) { idx ->
                    rawDiffuseTransmissionColor.getOrElse(idx) { 1f }
                        .takeIf { it.isFinite() }
                        ?.coerceIn(0f, 1f)
                        ?: 1f
                }
            } else {
                floatArrayOf(1f, 1f, 1f)
            }
            val resolvedDispersion = (base?.dispersion ?: 0f)
                .takeIf { it.isFinite() }
                ?.coerceAtLeast(0f)
                ?: 0f
            return ResolvedPbr(
                baseColor = o?.baseColor ?: base?.baseColor ?: floatArrayOf(1f, 1f, 1f, 1f),
                metallic = (o?.metallicFactor ?: base?.metallicFactor ?: 1f).coerceIn(0f, 1f),
                roughness = (o?.roughnessFactor ?: base?.roughnessFactor ?: 1f).coerceIn(0f, 1f),
                emissive = o?.emissive ?: base?.emissive ?: floatArrayOf(0f, 0f, 0f),
                alphaMode = o?.alphaMode ?: base?.alphaMode ?: AlphaMode.OPAQUE,
                alphaCutoff = (o?.alphaCutoff ?: base?.alphaCutoff ?: 0.5f).coerceIn(0f, 1f),
                doubleSided = o?.doubleSided ?: base?.doubleSided ?: false,
                textures = textures,
                transforms = transforms,
                normalScale = (base?.normalScale ?: 1f).takeIf { it.isFinite() } ?: 1f,
                occlusionStrength = occlusionStrength,
                emissiveStrength = (base?.emissiveStrength ?: 1f).takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 1f,
                ior = resolvedIor,
                specularFactor = resolvedSpecularFactor,
                specularColorFactor = resolvedSpecularColorFactor,
                specularTextureId = resolvedSpecTexId,
                specularTextureTransform = resolvedSpecTexXform,
                specularColorTextureId = resolvedSpecColorTexId,
                specularColorTextureTransform = resolvedSpecColorTexXform,
                specularChannelMode = specularChannelMode,
                clearcoatFactor = resolvedClearcoatFactor,
                clearcoatRoughnessFactor = resolvedClearcoatRoughnessFactor,
                clearcoatNormalScale = resolvedClearcoatNormalScale,
                sheenColorFactor = resolvedSheenColorFactor,
                sheenRoughnessFactor = resolvedSheenRoughnessFactor,
                anisotropyStrength = resolvedAnisotropyStrength,
                anisotropyRotation = resolvedAnisotropyRotation,
                unlit = resolvedUnlit,
                transmissionFactor = resolvedTransmissionFactor,
                transmissionTextureId = base?.transmissionTextureId,
                transmissionTextureTransform = base?.transmissionTextureTransform ?: TextureTransform(),
                thicknessFactor = resolvedThicknessFactor,
                thicknessTextureId = base?.thicknessTextureId,
                thicknessTextureTransform = base?.thicknessTextureTransform ?: TextureTransform(),
                attenuationDistance = resolvedAttenuationDistance,
                attenuationColor = resolvedAttenuationColor,
                iridescenceFactor = resolvedIridescenceFactor,
                iridescenceIor = resolvedIridescenceIor,
                iridescenceThicknessMinimum = resolvedIridescenceThicknessMinimum,
                iridescenceThicknessMaximum = resolvedIridescenceThicknessMaximum,
                diffuseTransmissionFactor = resolvedDiffuseTransmissionFactor,
                diffuseTransmissionColorFactor = resolvedDiffuseTransmissionColorFactor,
                dispersion = resolvedDispersion,
            )
        }
    }

    /**
     * Stable fingerprint of the resolved values (design §6, step 4): the renderer
     * re-applies a face's material instance when this moves, so a material asset
     * that arrives after the face was built still lands its factors, texture and
     * transform. Null-pbr faces fingerprint as 0 (the sDefault resolve).
     */
    fun fingerprint(): Int {
        var h = 7
        h = 31 * h + baseColor.contentHashCode()
        h = 31 * h + metallic.hashCode()
        h = 31 * h + roughness.hashCode()
        h = 31 * h + emissive.contentHashCode()
        h = 31 * h + alphaMode.hashCode()
        h = 31 * h + alphaCutoff.hashCode()
        h = 31 * h + doubleSided.hashCode()
        h = 31 * h + textures.hashCode()
        h = 31 * h + transforms.hashCode()
        h = 31 * h + normalScale.hashCode()
        h = 31 * h + occlusionStrength.hashCode()
        h = 31 * h + emissiveStrength.hashCode()
        h = 31 * h + (legacySpecular?.hashCode() ?: 0)
        h = 31 * h + ior.hashCode()
        h = 31 * h + specularFactor.hashCode()
        h = 31 * h + specularColorFactor.contentHashCode()
        h = 31 * h + (specularTextureId?.hashCode() ?: 0)
        h = 31 * h + specularTextureTransform.hashCode()
        h = 31 * h + (specularColorTextureId?.hashCode() ?: 0)
        h = 31 * h + specularColorTextureTransform.hashCode()
        h = 31 * h + specularChannelMode.hashCode()
        h = 31 * h + clearcoatFactor.hashCode()
        h = 31 * h + clearcoatRoughnessFactor.hashCode()
        h = 31 * h + clearcoatNormalScale.hashCode()
        h = 31 * h + sheenColorFactor.contentHashCode()
        h = 31 * h + sheenRoughnessFactor.hashCode()
        h = 31 * h + anisotropyStrength.hashCode()
        h = 31 * h + anisotropyRotation.hashCode()
        h = 31 * h + unlit.hashCode()
        h = 31 * h + transmissionFactor.hashCode()
        h = 31 * h + (transmissionTextureId?.hashCode() ?: 0)
        h = 31 * h + transmissionTextureTransform.hashCode()
        h = 31 * h + thicknessFactor.hashCode()
        h = 31 * h + (thicknessTextureId?.hashCode() ?: 0)
        h = 31 * h + thicknessTextureTransform.hashCode()
        h = 31 * h + attenuationDistance.hashCode()
        h = 31 * h + attenuationColor.contentHashCode()
        h = 31 * h + iridescenceFactor.hashCode()
        h = 31 * h + iridescenceIor.hashCode()
        h = 31 * h + iridescenceThicknessMinimum.hashCode()
        h = 31 * h + iridescenceThicknessMaximum.hashCode()
        h = 31 * h + diffuseTransmissionFactor.hashCode()
        h = 31 * h + diffuseTransmissionColorFactor.contentHashCode()
        h = 31 * h + dispersion.hashCode()
        return h
    }
}

/**
 * Zero-allocation lookup of the resolved `BASE_COLOR` texture UUID from a base [GltfMaterial]
 * and optional [MaterialOverride], matching `ResolvedPbr.resolve(base, override).textures[TextureSlot.BASE_COLOR]`.
 */
fun resolveBaseColorTexture(base: GltfMaterial?, override: MaterialOverride?): UUID? = override?.textures?.getOrNull(TextureSlot.BASE_COLOR.ordinal)
    ?: base?.textures?.get(TextureSlot.BASE_COLOR)

/**
 * The texture id a face actually samples (design §6, step 4; pinned official viewer
 * cf58687, llvovolume.cpp rebuildGeom + llfetchedgltfmaterial.cpp bind): the resolved
 * material's BASE_COLOR texture replaces the face (TextureEntry) texture for
 * rendering — the TE texture stays stored in the TE, the material texture goes in the
 * BASECOLOR_MAP channel. A media texture wins over both (`bind`, :84–86:
 * `baseColorTex = media_tex ? media_tex : render_texture(BASE_COLOR, ...)`):
 * with a material it is swapped in by bind; without one the media texture already
 * sits on the face's DIFFUSE_MAP slot (rebuildGeom :5851–5867 skips the whole block
 * when there is no material, so DIFFUSE_MAP is left untouched) and the legacy path
 * samples it as the diffuse texture — either way the sampled base colour is the
 * media texture. [faceTextureId] is null when the face has no texture
 * (null/blank id); the result is null when neither supplies one.
 */
fun effectiveBaseColorTexture(
    pbr: ResolvedPbr?,
    faceTextureId: java.util.UUID?,
    mediaTextureId: java.util.UUID? = null,
): java.util.UUID? {
    if (mediaTextureId != null) return mediaTextureId
    pbr?.textures?.get(TextureSlot.BASE_COLOR)?.let { return it }
    if (pbr?.alphaMode == AlphaMode.OPAQUE && AvatarTextureSlots.isInvisibleTexture(faceTextureId)) {
        return null
    }
    return faceTextureId
}

/**
 * The texture id a face samples for one of the other three PBR channels (design §6,
 * step 5; pinned official viewer cf58687, llfetchedgltfmaterial.cpp bind): the
 * resolved material's texture for [slot], or null. There is NO face-texture fallback
 * for these slots — the TE texture feeds base colour only, and rebuildGeom nulls the
 * legacy NORMAL/SPECULAR channels when a material is present, so a face with no
 * material texture for the slot samples nothing there (the renderer binds white and
 * skips sampling, which is the viewer's always-bound fallback reduced to the factors
 * alone — see the design). A media texture replaces the EMISSIVE texture only
 * (`bind`, :84–86: `emissiveTex = media_tex ? media_tex : render_texture(EMISSIVE,
 * ...)`), and only inside bind — which runs solely on a bound material — so with no
 * material there is no emissive slot for media to take, and the result stays null.
 * NORMAL and METALLIC_ROUGHNESS are never overridden by media (bind :81–82 resolve
 * them from the material alone, with no media branch); [mediaTextureId] is ignored
 * for those slots.
 */
fun effectiveSlotTexture(pbr: ResolvedPbr?, slot: TextureSlot, mediaTextureId: java.util.UUID? = null): java.util.UUID? = if (slot == TextureSlot.EMISSIVE && pbr != null) mediaTextureId ?: pbr.textures[slot] else pbr?.textures?.get(slot)
