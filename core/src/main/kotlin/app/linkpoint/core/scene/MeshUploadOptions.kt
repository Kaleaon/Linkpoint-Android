package app.linkpoint.core.scene

/**
 * Mesh-upload option types, extracted verbatim from MeshUploadEncoder.kt
 * so that file stays within its file-size ratchet budget. Same package;
 * callers unchanged.
 */
/** Level-of-detail tier in a Second Life / OpenSim `LLMesh` package. */
enum class MeshLodTier {
    HIGH,
    MEDIUM,
    LOW,
    LOWEST,
}

/** Source rule for generating or supplying geometry for a single [MeshLodTier]. */
enum class MeshLodSourceMode {
    AUTO_GENERATE,
    USE_LOD_ABOVE,
    LOAD_FROM_FILE,
}

/** Per-LOD configuration for [MeshUploadOptions]. */
data class MeshLodLevelOption(
    val mode: MeshLodSourceMode = MeshLodSourceMode.AUTO_GENERATE,
    val triangleLimit: Int? = null,
    val targetRatio: Float = 1.0f,
    val customModel: MeshUploadEncoder.ParsedModel? = null,
    val customFileName: String? = null,
)

/** Geometry source used to build the physics shape for an uploaded mesh. */
enum class MeshPhysicsSource {
    HIGH,
    MEDIUM,
    LOW,
    LOWEST,
    CUSTOM_FILE,
}

/** Physics representation encoded into the `LLMesh` archive and `asset_resources`. */
enum class MeshPhysicsShapeMode {
    CONVEX_HULL,
    TRIANGLE_MESH,
}

/** Analyze/Simplify decomposition preset used when [MeshPhysicsShapeMode.CONVEX_HULL] is selected. */
enum class MeshPhysicsDecompositionMode {
    SINGLE_HULL,
    BOUNDING_BOX,
    MULTI_HULL,
}

/**
 * Creator-configurable LOD, physics, scale, texture, and rigging options for 3D mesh uploads.
 * Defaults preserve the legacy auto-decimation (`0.50` / `0.50` / `0.40`) and single convex hull
 * behavior so callers omitting [MeshUploadOptions] remain backward compatible.
 */
data class MeshUploadOptions(
    val highLod: MeshLodLevelOption = MeshLodLevelOption(
        mode = MeshLodSourceMode.AUTO_GENERATE,
        targetRatio = 1.0f,
    ),
    val mediumLod: MeshLodLevelOption = MeshLodLevelOption(
        mode = MeshLodSourceMode.AUTO_GENERATE,
        targetRatio = 0.50f,
    ),
    val lowLod: MeshLodLevelOption = MeshLodLevelOption(
        mode = MeshLodSourceMode.AUTO_GENERATE,
        targetRatio = 0.50f,
    ),
    val lowestLod: MeshLodLevelOption = MeshLodLevelOption(
        mode = MeshLodSourceMode.AUTO_GENERATE,
        targetRatio = 0.40f,
    ),
    val physicsSource: MeshPhysicsSource = MeshPhysicsSource.HIGH,
    val physicsShapeMode: MeshPhysicsShapeMode = MeshPhysicsShapeMode.CONVEX_HULL,
    val physicsDecompositionMode: MeshPhysicsDecompositionMode = MeshPhysicsDecompositionMode.SINGLE_HULL,
    val customPhysicsModel: MeshUploadEncoder.ParsedModel? = null,
    val customPhysicsFileName: String? = null,
    val scaleMultiplier: Float = 1.0f,
    val includeTextures: Boolean = false,
    val includeSkinWeights: Boolean = false,
    val includeJointPositions: Boolean = false,
    val skin: LlMesh.MeshSkin? = null,
) {
    fun lodOption(tier: MeshLodTier): MeshLodLevelOption = when (tier) {
        MeshLodTier.HIGH -> highLod
        MeshLodTier.MEDIUM -> mediumLod
        MeshLodTier.LOW -> lowLod
        MeshLodTier.LOWEST -> lowestLod
    }

    fun withLodOption(tier: MeshLodTier, option: MeshLodLevelOption): MeshUploadOptions = when (tier) {
        MeshLodTier.HIGH -> copy(highLod = option)
        MeshLodTier.MEDIUM -> copy(mediumLod = option)
        MeshLodTier.LOW -> copy(lowLod = option)
        MeshLodTier.LOWEST -> copy(lowestLod = option)
    }
}
