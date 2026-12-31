package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.ui.components.LocaleFormatters
import java.util.Locale
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/** Launch mode for the standalone Inventory PBR Material Editor. */
sealed interface MaterialEditMode {
    data class Create(val folderId: UUID) : MaterialEditMode
    data class Edit(val item: InventoryItem) : MaterialEditMode
}

/** Read-only reason surfaced in the standalone Material Editor banner. */
enum class MaterialReadOnlyReason {
    OFFLINE,
    CAPABILITY_UNAVAILABLE,
    LIBRARY_ITEM,
    IN_TRASH,
    NO_MODIFY,
}

/** Editable PBR texture slots exposed in the standalone Material Editor. */
enum class MaterialEditorTextureSlot(
    val slot: TextureSlot,
    val tagKey: String,
) {
    BASE_COLOR(TextureSlot.BASE_COLOR, "base_color"),
    METALLIC_ROUGHNESS(TextureSlot.METALLIC_ROUGHNESS, "metallic_roughness"),
    NORMAL(TextureSlot.NORMAL, "normal"),
    EMISSIVE(TextureSlot.EMISSIVE, "emissive"),
}

/** Immutable value-comparable snapshot of editable PBR material fields for dirty tracking. */
data class MaterialEditorDraft(
    val baseColorR: Float = 1f,
    val baseColorG: Float = 1f,
    val baseColorB: Float = 1f,
    val baseColorA: Float = 1f,
    val metallicFactor: Float = 0f,
    val roughnessFactor: Float = 0.5f,
    val emissiveR: Float = 0f,
    val emissiveG: Float = 0f,
    val emissiveB: Float = 0f,
    val alphaMode: AlphaMode = AlphaMode.OPAQUE,
    val alphaCutoff: Float = 0.5f,
    val doubleSided: Boolean = false,
    val textures: Map<TextureSlot, UUID> = emptyMap(),
    val transforms: Map<TextureSlot, TextureTransform> = emptyMap(),
) {
    val transparencyPercent: Float
        get() = ((1f - baseColorA.coerceIn(0f, 1f)) * 100f).coerceIn(0f, 100f)

    fun withTransparencyPercent(percent: Float): MaterialEditorDraft {
        val alpha = (1f - (percent.coerceIn(0f, 100f) / 100f)).coerceIn(0f, 1f)
        return copy(baseColorA = alpha)
    }

    fun baseColorHex(): String = rgbToHex(baseColorR, baseColorG, baseColorB)

    fun emissiveHex(): String = rgbToHex(emissiveR, emissiveG, emissiveB)

    fun transformFor(slot: TextureSlot): TextureTransform = transforms[slot] ?: TextureTransform()

    fun withTransform(slot: TextureSlot, transform: TextureTransform): MaterialEditorDraft {
        val next = if (transform == TextureTransform()) {
            transforms - slot
        } else {
            transforms + (slot to transform)
        }
        return copy(transforms = next)
    }

    fun withTexture(slot: TextureSlot, assetId: UUID?): MaterialEditorDraft {
        val next = if (assetId == null) textures - slot else textures + (slot to assetId)
        return copy(textures = next)
    }

    /** Merge edited properties back into [base] so untouched glTF extensions are preserved. */
    fun toGltfMaterial(base: GltfMaterial = GltfMaterial()): GltfMaterial {
        val mergedTextures = base.textures.toMutableMap()
        val mergedTransforms = base.transforms.toMutableMap()
        for (entry in MaterialEditorTextureSlot.entries) {
            val slot = entry.slot
            val texId = textures[slot]
            if (texId != null) {
                mergedTextures[slot] = texId
            } else {
                val _ = mergedTextures.remove(slot)
            }
            val xf = transforms[slot]
            if (xf != null && xf != TextureTransform()) {
                mergedTransforms[slot] = xf
            } else {
                val _ = mergedTransforms.remove(slot)
            }
        }
        return base.copy(
            baseColor = floatArrayOf(
                baseColorR.coerceIn(0f, 1f),
                baseColorG.coerceIn(0f, 1f),
                baseColorB.coerceIn(0f, 1f),
                baseColorA.coerceIn(0f, 1f),
            ),
            metallicFactor = metallicFactor.coerceIn(0f, 1f),
            roughnessFactor = roughnessFactor.coerceIn(0f, 1f),
            emissive = floatArrayOf(
                emissiveR.coerceIn(0f, 1f),
                emissiveG.coerceIn(0f, 1f),
                emissiveB.coerceIn(0f, 1f),
            ),
            alphaMode = alphaMode,
            alphaCutoff = alphaCutoff.coerceIn(0f, 1f),
            doubleSided = doubleSided,
            textures = mergedTextures,
            transforms = mergedTransforms,
        )
    }

    companion object {
        fun from(material: GltfMaterial): MaterialEditorDraft {
            val editableSlots = MaterialEditorTextureSlot.entries.map { it.slot }.toSet()
            return MaterialEditorDraft(
                baseColorR = material.baseColor.getOrElse(0) { 1f }.coerceIn(0f, 1f),
                baseColorG = material.baseColor.getOrElse(1) { 1f }.coerceIn(0f, 1f),
                baseColorB = material.baseColor.getOrElse(2) { 1f }.coerceIn(0f, 1f),
                baseColorA = material.baseColor.getOrElse(3) { 1f }.coerceIn(0f, 1f),
                metallicFactor = material.metallicFactor.coerceIn(0f, 1f),
                roughnessFactor = material.roughnessFactor.coerceIn(0f, 1f),
                emissiveR = material.emissive.getOrElse(0) { 0f }.coerceIn(0f, 1f),
                emissiveG = material.emissive.getOrElse(1) { 0f }.coerceIn(0f, 1f),
                emissiveB = material.emissive.getOrElse(2) { 0f }.coerceIn(0f, 1f),
                alphaMode = material.alphaMode,
                alphaCutoff = material.alphaCutoff.coerceIn(0f, 1f),
                doubleSided = material.doubleSided,
                textures = material.textures.filterKeys { it in editableSlots },
                transforms = material.transforms.filterKeys { it in editableSlots }
                    .filterValues { it != TextureTransform() },
            )
        }

        fun defaultForNew(): MaterialEditorDraft = MaterialEditorDraft(
            baseColorR = 0.85f,
            baseColorG = 0.85f,
            baseColorB = 0.85f,
            baseColorA = 1f,
            metallicFactor = 0f,
            roughnessFactor = 0.5f,
        )
    }
}

fun resolveMaterialReadOnlyReason(
    mode: MaterialEditMode,
    inv: InventoryState,
    isConnected: Boolean,
    hasUpdateMaterialCap: Boolean,
): MaterialReadOnlyReason? {
    if (!isConnected) return MaterialReadOnlyReason.OFFLINE
    if (!hasUpdateMaterialCap) return MaterialReadOnlyReason.CAPABILITY_UNAVAILABLE
    val item = (mode as? MaterialEditMode.Edit)?.item ?: return null
    val resolved = inv.resolveItem(item)
    return when {
        inv.isLibraryItem(item) || inv.isLibraryItem(resolved) -> MaterialReadOnlyReason.LIBRARY_ITEM
        inv.isItemInTrash(item) || inv.isItemInTrash(resolved) -> MaterialReadOnlyReason.IN_TRASH
        !resolved.canModify -> MaterialReadOnlyReason.NO_MODIFY
        else -> null
    }
}

fun resolveSaveAsTargetFolderId(
    mode: MaterialEditMode,
    inv: InventoryState,
): UUID? {
    fun isWritable(folderId: UUID?): Boolean {
        if (folderId == null) return false
        val trashId = inv.trashFolderId()
        return !inv.isLibraryFolder(folderId) &&
            folderId != trashId &&
            !inv.isFolderInTrash(folderId)
    }
    val preferred = when (mode) {
        is MaterialEditMode.Create -> mode.folderId
        is MaterialEditMode.Edit -> inv.resolveItem(mode.item).parentId
    }
    if (isWritable(preferred)) return preferred
    val materialsFolder = inv.personalSystemFolderId(InventoryActionLogic.ASSET_MATERIAL)
    if (isWritable(materialsFolder)) return materialsFolder
    val rootId = inv.rootId
    return if (isWritable(rootId)) rootId else null
}

fun parseHexRgb(hex: String): Triple<Float, Float, Float>? {
    val cleaned = hex.trim().removePrefix("#")
    if (cleaned.length != 6) return null
    val rgb = cleaned.toIntOrNull(16) ?: return null
    val r = ((rgb shr 16) and 0xFF) / 255f
    val g = ((rgb shr 8) and 0xFF) / 255f
    val b = (rgb and 0xFF) / 255f
    return Triple(r, g, b)
}

fun radiansToDegrees(rad: Float): Float = (rad * 180.0 / PI).toFloat()

fun degreesToRadians(deg: Float): Float = (deg * PI / 180.0).toFloat()

fun formatUvNumber(
    value: Float,
    locale: Locale,
    decimals: Int = 2,
): String = LocaleFormatters.formatTrimmedDecimal(value.toDouble(), maxDecimals = decimals, locale = locale)

fun MaterialEditorTextureSlot.labelRes(): Int = when (this) {
    MaterialEditorTextureSlot.BASE_COLOR -> FeatureWorldToolsR.string.material_editor_base_color_map
    MaterialEditorTextureSlot.METALLIC_ROUGHNESS -> FeatureWorldToolsR.string.material_editor_metallic_roughness_map
    MaterialEditorTextureSlot.NORMAL -> FeatureWorldToolsR.string.material_editor_normal_map
    MaterialEditorTextureSlot.EMISSIVE -> FeatureWorldToolsR.string.material_editor_emissive_map
}

fun MaterialEditorTextureSlot.shortLabelRes(): Int = when (this) {
    MaterialEditorTextureSlot.BASE_COLOR -> FeatureWorldToolsR.string.material_editor_uv_slot_base_color
    MaterialEditorTextureSlot.METALLIC_ROUGHNESS -> FeatureWorldToolsR.string.material_editor_uv_slot_metallic_roughness
    MaterialEditorTextureSlot.NORMAL -> FeatureWorldToolsR.string.material_editor_uv_slot_normal
    MaterialEditorTextureSlot.EMISSIVE -> FeatureWorldToolsR.string.material_editor_uv_slot_emissive
}

fun rgbToHsvTriple(r: Float, g: Float, b: Float): Triple<Float, Float, Float> {
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val delta = max - min
    val h = when {
        delta <= 1e-6f -> 0f
        max == r -> 60f * (((g - b) / delta) % 6f)
        max == g -> 60f * (((b - r) / delta) + 2f)
        else -> 60f * (((r - g) / delta) + 4f)
    }.let { if (it < 0f) it + 360f else it }
    val s = if (max <= 1e-6f) 0f else delta / max
    return Triple(h.coerceIn(0f, 360f), s.coerceIn(0f, 1f), max.coerceIn(0f, 1f))
}

fun hsvToRgbTriple(h: Float, s: Float, v: Float): Triple<Float, Float, Float> {
    val c = v * s
    val x = c * (1f - abs(((h / 60f) % 2f) - 1f))
    val m = v - c
    val (rp, gp, bp) = when {
        h < 60f -> Triple(c, x, 0f)
        h < 120f -> Triple(x, c, 0f)
        h < 180f -> Triple(0f, c, x)
        h < 240f -> Triple(0f, x, c)
        h < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    return Triple(
        (rp + m).coerceIn(0f, 1f),
        (gp + m).coerceIn(0f, 1f),
        (bp + m).coerceIn(0f, 1f),
    )
}
