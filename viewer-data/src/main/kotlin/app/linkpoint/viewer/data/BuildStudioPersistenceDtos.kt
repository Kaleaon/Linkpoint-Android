package app.linkpoint.viewer.data

import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PhysicalMaterial
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

private val buildStudioPersistenceJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}

/**
 * Encodes a Build Studio undo-journal snapshot DTO using `:viewer-data`'s generated serializer so
 * `:app` does not need the Kotlin serialization compiler plugin.
 */
fun encodeJournalBuildObjectSnapshotDto(dto: JournalBuildObjectSnapshotDto): String = buildStudioPersistenceJson.encodeToString(JournalBuildObjectSnapshotDto.serializer(), dto)

/**
 * Decodes a Build Studio undo-journal snapshot DTO using `:viewer-data`'s generated serializer.
 */
fun decodeJournalBuildObjectSnapshotDto(rawJson: String): JournalBuildObjectSnapshotDto = buildStudioPersistenceJson.decodeFromString(JournalBuildObjectSnapshotDto.serializer(), rawJson)

/**
 * Encodes a list of Build Studio material swatch DTOs using `:viewer-data`'s generated serializer
 * so `:viewer-ui-state` does not need the Kotlin serialization compiler plugin.
 */
fun encodeMaterialSwatchDtos(dtos: List<MaterialSwatchDto>): String = buildStudioPersistenceJson.encodeToString(ListSerializer(MaterialSwatchDto.serializer()), dtos)

/**
 * Decodes a list of Build Studio material swatch DTOs using `:viewer-data`'s generated serializer.
 */
fun decodeMaterialSwatchDtos(rawJson: String): List<MaterialSwatchDto> = buildStudioPersistenceJson.decodeFromString(ListSerializer(MaterialSwatchDto.serializer()), rawJson)

@Serializable
data class JournalVec3Dto(
    val x: Float = 0f,
    val y: Float = 0f,
    val z: Float = 0f,
)

@Serializable
data class JournalPrimParamsDto(
    val pathCurve: Int = 0x10,
    val profileCurve: Int = 1,
    val pathBegin: Float = 0f,
    val pathEnd: Float = 1f,
    val pathScaleX: Float = 1f,
    val pathScaleY: Float = 1f,
    val shearX: Float = 0f,
    val shearY: Float = 0f,
    val twist: Float = 0f,
    val twistBegin: Float = 0f,
    val radiusOffset: Float = 0f,
    val taperX: Float = 0f,
    val taperY: Float = 0f,
    val revolutions: Float = 1f,
    val skew: Float = 0f,
    val profileBegin: Float = 0f,
    val profileEnd: Float = 1f,
    val profileHollow: Float = 0f,
)

@Serializable
data class JournalFaceDto(
    val textureId: String = FaceAppearance.BLANK_ID.toString(),
    val color: List<Float> = listOf(1f, 1f, 1f, 1f),
    val repeatU: Float = 1f,
    val repeatV: Float = 1f,
    val glow: Float = 0f,
    val offsetU: Float = 0f,
    val offsetV: Float = 0f,
    val rotation: Float = 0f,
    val fullbright: Boolean = false,
    val materialId: String? = null,
    val bumpiness: Int = 0,
    val shininess: Int = 0,
    val texGen: Int = FaceAppearance.TEX_GEN_DEFAULT,
    val hasMedia: Boolean = false,
    val mediaReservedFlags: Int = 0,
)

@Serializable
data class JournalTextureSnapshotDto(
    val defaultFace: JournalFaceDto,
    val explicitFaces: Map<String, JournalFaceDto> = emptyMap(),
)

@Serializable
data class JournalLightDto(
    val colorR: Float,
    val colorG: Float,
    val colorB: Float,
    val intensity: Float,
    val radius: Float,
    val falloff: Float,
    val cutoff: Float,
)

@Serializable
data class JournalLightImageDto(
    val texture: String,
    val fov: Float,
    val focus: Float,
    val ambiance: Float,
)

@Serializable
data class JournalFlexibleDto(
    val softness: Int = 2,
    val gravity: Float = 0.3f,
    val drag: Float = 2.0f,
    val wind: Float = 0.0f,
    val tension: Float = 1.0f,
    val force: JournalVec3Dto = JournalVec3Dto(),
)

@Serializable
data class JournalPhysicsDto(
    val physicsShapeType: Int = ObjectPhysicsData.PHYSICS_SHAPE_PRIM,
    val density: Float = ObjectPhysicsData.DEFAULT_DENSITY,
    val friction: Float = ObjectPhysicsData.DEFAULT_FRICTION,
    val restitution: Float = ObjectPhysicsData.DEFAULT_RESTITUTION,
    val gravityMultiplier: Float = ObjectPhysicsData.DEFAULT_GRAVITY_MULTIPLIER,
)

@Serializable
data class JournalReflectionProbeDto(
    val ambiance: Float = 0f,
    val clipDistance: Float = 0f,
    val isBox: Boolean = false,
    val isDynamic: Boolean = false,
    val isMirror: Boolean = false,
)

@Serializable
data class JournalFeaturesSnapshotDto(
    val light: JournalLightDto? = null,
    val lightImage: JournalLightImageDto? = null,
    val flexible: JournalFlexibleDto? = null,
    val physicsData: JournalPhysicsDto? = null,
    val reflectionProbe: JournalReflectionProbeDto? = null,
    val isAnimesh: Boolean = false,
    val physicalMaterial: Int = PhysicalMaterial.WOOD,
)

@Serializable
data class JournalFlagsDto(
    val physics: Boolean = false,
    val temporary: Boolean = false,
    val phantom: Boolean = false,
    val castShadows: Boolean = true,
)

@Serializable
data class JournalSaleDto(
    val saleType: Int = 0,
    val salePrice: Int = 0,
)

@Serializable
data class JournalLegacyTextureTransformDto(
    val repeatU: Float = 1f,
    val repeatV: Float = 1f,
    val offsetU: Float = 0f,
    val offsetV: Float = 0f,
    val rotation: Float = 0f,
)

@Serializable
data class JournalLegacyMaterialDto(
    val normalMapId: String? = null,
    val normalTransform: JournalLegacyTextureTransformDto = JournalLegacyTextureTransformDto(),
    val specularMapId: String? = null,
    val specularTransform: JournalLegacyTextureTransformDto = JournalLegacyTextureTransformDto(),
    val specularColor: List<Float> = listOf(1f, 1f, 1f, 1f),
    val specularExponent: Int = 51,
    val environmentIntensity: Int = 0,
    val diffuseAlphaMode: Int = LegacyAlphaMode.BLEND.wireValue,
    val alphaMaskCutoff: Int = 0,
)

@Serializable
data class JournalLegacyMaterialSnapshotDto(
    val faces: Map<String, JournalLegacyMaterialDto> = emptyMap(),
)

@Serializable
data class JournalPbrMaterialSnapshotDto(
    val baseMaterialIds: Map<String, String> = emptyMap(),
    val overridesGltfJson: Map<String, String> = emptyMap(),
)

@Serializable
data class JournalSculptDto(
    val assetId: String,
    val type: Int,
)

@Serializable
data class JournalBuildObjectSnapshotDto(
    val position: JournalVec3Dto,
    val rotationEulerDeg: JournalVec3Dto,
    val scale: JournalVec3Dto,
    val params: JournalPrimParamsDto,
    val texture: JournalTextureSnapshotDto,
    val features: JournalFeaturesSnapshotDto,
    val flags: JournalFlagsDto,
    val sale: JournalSaleDto,
    val kind: String,
    val legacyMaterial: JournalLegacyMaterialSnapshotDto = JournalLegacyMaterialSnapshotDto(),
    val pbrMaterial: JournalPbrMaterialSnapshotDto = JournalPbrMaterialSnapshotDto(),
    val sculpt: JournalSculptDto? = null,
)

@Serializable
data class SwatchFaceDto(
    val textureId: String = FaceAppearance.BLANK_ID.toString(),
    val color: List<Float> = listOf(1f, 1f, 1f, 1f),
    val repeatU: Float = 1f,
    val repeatV: Float = 1f,
    val offsetU: Float = 0f,
    val offsetV: Float = 0f,
    val rotation: Float = 0f,
    val glow: Float = 0f,
    val fullbright: Boolean = false,
    val bumpiness: Int = 0,
    val shininess: Int = 0,
    val texGen: Int = FaceAppearance.TEX_GEN_DEFAULT,
)

@Serializable
data class SwatchTextureTransformDto(
    val repeatU: Float = 1f,
    val repeatV: Float = 1f,
    val offsetU: Float = 0f,
    val offsetV: Float = 0f,
    val rotation: Float = 0f,
)

@Serializable
data class SwatchLegacyMaterialDto(
    val normalMapId: String? = null,
    val normalTransform: SwatchTextureTransformDto = SwatchTextureTransformDto(),
    val specularMapId: String? = null,
    val specularTransform: SwatchTextureTransformDto = SwatchTextureTransformDto(),
    val specularColor: List<Float> = listOf(1f, 1f, 1f, 1f),
    val specularExponent: Int = 51,
    val environmentIntensity: Int = 0,
    val diffuseAlphaMode: Int = LegacyAlphaMode.BLEND.wireValue,
    val alphaMaskCutoff: Int = 0,
)

@Serializable
data class MaterialSwatchDto(
    val id: String,
    val label: String,
    val pinned: Boolean = false,
    val face: SwatchFaceDto,
    val legacyMaterial: SwatchLegacyMaterialDto? = null,
    val pbrBaseMaterialId: String? = null,
    val pbrOverrideGltfJson: String? = null,
    val sourceObjectName: String? = null,
    val sourceFaceIndex: Int? = null,
)
