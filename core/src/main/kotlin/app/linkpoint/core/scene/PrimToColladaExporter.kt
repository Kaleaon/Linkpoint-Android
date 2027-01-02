package app.linkpoint.core.scene

import app.linkpoint.core.diagnostics.MeshAnomalyType
import app.linkpoint.core.diagnostics.MeshAssetDiagnosticReport
import app.linkpoint.core.diagnostics.MeshAssetDiagnostics
import app.linkpoint.core.diagnostics.MeshAssetSourceKind
import app.linkpoint.core.diagnostics.MeshFaceMetadataReport
import java.io.BufferedWriter
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStreamWriter
import java.io.Writer
import java.util.UUID

/**
 * Pure-Kotlin streaming COLLADA 1.4.1 (`.dae`) exporter for offline Second Life prims and
 * multi-prim linksets.
 *
 * Consumes [PrimVolume.build] and [PrimMesh.triangulated] geometry buffers, streams XML directly
 * to a [Writer] without building a full DOM in memory, preserves per-face [FaceAppearance]
 * materials and linkset transforms in `<library_visual_scenes>`, enforces Second Life's
 * 8-material-face limit per mesh, optionally generates 4 LOD `.dae` files plus a convex-hull
 * physics `.dae`, and validates output through [ColladaDomParser] and [MeshAssetDiagnostics].
 */
object PrimToColladaExporter {

    const val MAX_SL_MATERIAL_FACES: Int = 8
    const val COLLADA_NAMESPACE: String = "http://www.collada.org/2005/11/COLLADASchema"
    const val COLLADA_VERSION: String = "1.4.1"

    enum class FaceLimitPolicy {
        /** Fail deterministically with [FaceLimitExceededException] when a prim exceeds 8 material faces. */
        FAIL,

        /** Split any prim with >8 faces into multiple geometries of at most 8 faces sharing the same transform. */
        SPLIT_MESHES,

        /** Merge faces with index >= 8 into material slot 7 so the prim stays a single 8-face mesh. */
        REMAP_EXCESS_FACES,
    }

    enum class TransformMode {
        /** Preserve linkset hierarchy under a scale-free root frame node so child prims keep exact SL placement. */
        LOCAL_HIERARCHY,

        /** Emit every prim as a top-level node with its composed world transform matrix. */
        WORLD_FLAT,
    }

    class FaceLimitExceededException(
        val primName: String,
        val faceCount: Int,
        val maxFaces: Int = MAX_SL_MATERIAL_FACES,
        message: String =
            "Prim '$primName' has $faceCount material faces, exceeding the Second Life limit of $maxFaces. " +
                "Use FaceLimitPolicy.SPLIT_MESHES to split into <=$maxFaces-face meshes or " +
                "FaceLimitPolicy.REMAP_EXCESS_FACES to remap excess faces.",
    ) : IllegalArgumentException(message)

    data class PrimExportNode(
        val id: String,
        val name: String,
        val mesh: PrimMesh? = null,
        val params: PrimParams? = null,
        val textures: TextureEntry? = null,
        val position: Vec3 = Vec3.ZERO,
        val rotation: Quat = Quat.IDENTITY,
        val scale: Vec3 = Vec3(1f, 1f, 1f),
        val localId: Long = 0L,
        val parentId: Long = 0L,
        val pbrFaces: Map<Int, ResolvedPbr> = emptyMap(),
        val flexible: FlexibleParams? = null,
    ) {
        companion object {
            fun fromSimObject(
                obj: SimObject,
                mesh: PrimMesh? = null,
                name: String = "Prim_${obj.localId}",
                pbrFaces: Map<Int, ResolvedPbr> = emptyMap(),
            ): PrimExportNode = PrimExportNode(
                id = "prim_${obj.localId}",
                name = name,
                mesh = mesh,
                params = obj.params,
                textures = effectiveTexturesForSimObject(obj),
                position = obj.position,
                rotation = obj.rotation,
                scale = obj.scale,
                localId = obj.localId,
                parentId = obj.parentId,
                pbrFaces = pbrFaces,
                flexible = obj.flexible,
            )

            fun fromPrimMesh(
                mesh: PrimMesh,
                name: String = "Prim",
                textures: TextureEntry? = null,
                position: Vec3 = Vec3.ZERO,
                rotation: Quat = Quat.IDENTITY,
                scale: Vec3 = Vec3(1f, 1f, 1f),
                id: String = "prim_0",
                pbrFaces: Map<Int, ResolvedPbr> = emptyMap(),
                flexible: FlexibleParams? = null,
            ): PrimExportNode = PrimExportNode(
                id = id,
                name = name,
                mesh = mesh,
                params = null,
                textures = textures,
                position = position,
                rotation = rotation,
                scale = scale,
                pbrFaces = pbrFaces,
                flexible = flexible,
            )
        }
    }

    enum class ValidationMode {
        /** Skip post-export and inline diagnostic validation. */
        NONE,

        /**
         * Validate each prim's normalized faces inline via [MeshAssetDiagnostics.analyzeFace]
         * while streaming, keeping memory bounded to a single prim without reading the output
         * file back into heap or building a W3C DOM.
         */
        INLINE,

        /**
         * Re-parse the serialized `.dae` bytes through [ColladaDomParser.parseDocument] and
         * [ColladaDomParser.parseGeometries] after export for full XML round-trip verification.
         */
        DOM_ROUND_TRIP,
    }

    /**
     * Transform-only record for an omitted ancestor prim (such as a blocked or unselected linkset
     * root) so partial exports preserve world placement and shared `linkset_root` framing without
     * exporting omitted prim geometry, materials, textures, or names.
     */
    data class AncestorTransform(
        val localId: Long,
        val parentId: Long = 0L,
        val position: Vec3 = Vec3.ZERO,
        val rotation: Quat = Quat.IDENTITY,
    ) {
        companion object {
            fun fromSimObject(obj: SimObject): AncestorTransform = AncestorTransform(
                localId = obj.localId,
                parentId = obj.parentId,
                position = obj.position,
                rotation = obj.rotation,
            )
        }
    }

    data class ColladaExportOptions(
        val faceLimitPolicy: FaceLimitPolicy = FaceLimitPolicy.FAIL,
        val transformMode: TransformMode = TransformMode.LOCAL_HIERARCHY,
        val centerLinksetAtRoot: Boolean = false,
        val detail: Int = MeshLod.primDetailForTier(3),
        val validateOutput: Boolean = true,
        val validationMode: ValidationMode = if (validateOutput) ValidationMode.INLINE else ValidationMode.NONE,
        val authoringTool: String = "Linkpoint PrimToColladaExporter",
        val assetName: String = "LinkpointPrim",
        val timestampIso: String = "2026-01-01T00:00:00Z",
        val textureFileResolver: ((UUID) -> String?)? = null,
        val ancestorTransforms: Map<Long, AncestorTransform> = emptyMap(),
    ) {
        internal fun effectiveValidationMode(): ValidationMode = when {
            !validateOutput && validationMode == ValidationMode.INLINE -> ValidationMode.NONE
            else -> validationMode
        }
    }

    data class ColladaValidationResult(
        val parsedPrimitiveCount: Int,
        val totalVertices: Int,
        val totalTriangles: Int,
        val diagnostics: MeshAssetDiagnosticReport,
    )

    data class ColladaExportSummary(
        val geometryCount: Int,
        val materialCount: Int,
        val faceCount: Int,
        val vertexCount: Int,
        val triangleCount: Int,
        val warnings: List<String>,
        val validation: ColladaValidationResult? = null,
    )

    data class ColladaExportResult(
        val daeBytes: ByteArray,
        val summary: ColladaExportSummary,
    )

    data class ColladaFileExportResult(
        val file: File,
        val summary: ColladaExportSummary,
    )

    data class ColladaLodPackage(
        val highLod: ColladaExportResult,
        val mediumLod: ColladaExportResult,
        val lowLod: ColladaExportResult,
        val lowestLod: ColladaExportResult,
        val physicsConvex: ColladaExportResult,
    ) {
        fun entriesByName(): Map<String, ColladaExportResult> = linkedMapOf(
            "high_lod" to highLod,
            "medium_lod" to mediumLod,
            "low_lod" to lowLod,
            "lowest_lod" to lowestLod,
            "physics_convex" to physicsConvex,
        )
    }

    data class ColladaLodFilePackage(
        val outputDirectory: File,
        val highLod: ColladaFileExportResult,
        val mediumLod: ColladaFileExportResult,
        val lowLod: ColladaFileExportResult,
        val lowestLod: ColladaFileExportResult,
        val physicsConvex: ColladaFileExportResult,
    ) {
        fun entriesByName(): Map<String, ColladaFileExportResult> = linkedMapOf(
            "high_lod" to highLod,
            "medium_lod" to mediumLod,
            "low_lod" to lowLod,
            "lowest_lod" to lowestLod,
            "physics_convex" to physicsConvex,
        )
    }

    /** Lightweight per-face material metadata with no geometry buffer references. */
    internal data class PreparedFaceMeta(
        val faceIndex: Int,
        val materialId: String,
        val materialName: String,
        val effectId: String,
        val appearance: FaceAppearance,
        val imageId: String? = null,
        val pbr: ResolvedPbr? = null,
    )

    /** Lightweight per-geometry-part metadata and transform plan with no geometry buffer references. */
    internal data class PreparedGeometryPartMeta(
        val geometryId: String,
        val geometryName: String,
        val nodeId: String,
        val nodeName: String,
        val sourceNodeIndex: Int,
        val rootFrame: ResolvedRootFrame,
        val faces: List<PreparedFaceMeta>,
        val scale: Vec3,
        val worldPos: Vec3,
        val worldRot: Quat,
    )

    private val DEFAULT_APPEARANCE = FaceAppearance(
        textureId = FaceAppearance.BLANK_ID,
        color = floatArrayOf(1f, 1f, 1f, 1f),
        repeatU = 1f,
        repeatV = 1f,
        glow = 0f,
    )

    /**
     * Pre-flight inspection for the Second Life 8-material-face limit.
     * Returns actionable warnings for every prim whose resolved mesh has more than 8 faces.
     */
    fun inspectFaceLimits(
        nodes: List<PrimExportNode>,
        detail: Int = MeshLod.primDetailForTier(3),
    ): List<String> {
        val warnings = ArrayList<String>()
        for (node in nodes) {
            val mesh = resolvePrimMesh(node, detail)
            val nonEmptyFaces = countNonEmptyFaces(mesh)
            if (nonEmptyFaces > MAX_SL_MATERIAL_FACES) {
                warnings += "Prim '${node.name}' has $nonEmptyFaces material faces (Second Life limit is $MAX_SL_MATERIAL_FACES)."
            }
        }
        return warnings
    }

    /**
     * Collects explicit warnings for every face in [nodes] whose [ResolvedPbr] material uses
     * PBR-only channels or alpha modes that COLLADA 1.4.1 `<profile_COMMON><phong>` cannot
     * represent losslessly.
     */
    fun collectPbrWarnings(nodes: List<PrimExportNode>): List<String> {
        val warnings = ArrayList<String>()
        for (node in nodes) {
            if (node.pbrFaces.isEmpty()) continue
            val sortedEntries = node.pbrFaces.entries.sortedBy { it.key }
            for ((faceIndex, pbr) in sortedEntries) {
                formatLossyPbrWarning(node.name, faceIndex, pbr)?.let { warnings += it }
            }
        }
        return warnings
    }

    /**
     * Collects explicit notices for every flexible prim in [nodes] explaining that static COLLADA
     * export bakes the rest pose (`time = 0`) without real-time wind or physics animation.
     */
    fun collectFlexibleWarnings(nodes: List<PrimExportNode>): List<String> {
        val warnings = ArrayList<String>()
        for (node in nodes) {
            if (node.flexible != null) {
                warnings += formatFlexibleBakeWarning(node.name)
            }
        }
        return warnings
    }

    private fun formatFlexibleBakeWarning(primName: String): String = "Prim '$primName' is flexible; static COLLADA export bakes its rest pose (time = 0) without real-time wind or physics animation."

    private fun describeLossyPbrFeatures(pbr: ResolvedPbr): List<String> {
        val dropped = ArrayList<String>()
        if (pbr.metallic > 0f || pbr.roughness < 1f || TextureSlot.METALLIC_ROUGHNESS in pbr.textures) {
            dropped += "metallic/roughness"
        }
        if (TextureSlot.NORMAL in pbr.textures) {
            dropped += "normal map"
        }
        if (TextureSlot.OCCLUSION in pbr.textures) {
            dropped += "occlusion map"
        }
        if (TextureSlot.EMISSIVE in pbr.textures) {
            dropped += "emissive map"
        }
        if (
            TextureSlot.SPECULAR in pbr.textures ||
            pbr.specularTextureId != null ||
            pbr.specularColorTextureId != null
        ) {
            dropped += "specular map"
        }
        if (
            pbr.hasExtendedPbrTextures ||
            pbr.clearcoatFactor > 0f ||
            pbr.sheenRoughnessFactor > 0f ||
            pbr.sheenColorFactor.any { it > 0f } ||
            pbr.anisotropyStrength > 0f ||
            pbr.transmissionFactor > 0f ||
            pbr.thicknessFactor > 0f ||
            pbr.transmissionTextureId != null ||
            pbr.thicknessTextureId != null
        ) {
            dropped += "extended PBR channels"
        }
        if (pbr.alphaMode == AlphaMode.MASK) {
            dropped += "MASK alpha mode"
        }
        if (pbr.doubleSided) {
            dropped += "double-sided rendering"
        }
        if (pbr.unlit) {
            dropped += "unlit shading"
        }
        if (pbr.emissiveStrength.isFinite() && pbr.emissiveStrength > 1f) {
            dropped += "HDR emissive strength"
        }
        return dropped
    }

    private fun formatLossyPbrWarning(primName: String, faceIndex: Int, pbr: ResolvedPbr): String? {
        val dropped = describeLossyPbrFeatures(pbr)
        if (dropped.isEmpty()) return null
        return "Prim '$primName' face $faceIndex uses PBR features not losslessly supported by COLLADA 1.4.1 " +
            "(${dropped.joinToString(", ")}); exported with diffuse/emissive approximation."
    }

    /** Export a single [PrimMesh] to a validated COLLADA 1.4.1 byte array. */
    fun exportPrimMesh(
        mesh: PrimMesh,
        name: String = "Prim",
        textures: TextureEntry? = null,
        scale: Vec3 = Vec3(1f, 1f, 1f),
        position: Vec3 = Vec3.ZERO,
        rotation: Quat = Quat.IDENTITY,
        options: ColladaExportOptions = ColladaExportOptions(assetName = name),
    ): ColladaExportResult {
        val node = PrimExportNode.fromPrimMesh(
            mesh = mesh,
            name = name,
            textures = textures,
            position = position,
            rotation = rotation,
            scale = scale,
        )
        return exportNodes(listOf(node), options)
    }

    /** Build a prim via [PrimVolume.build] and export it to a validated COLLADA 1.4.1 byte array. */
    fun exportPrimParams(
        params: PrimParams,
        name: String = "Prim",
        textures: TextureEntry? = null,
        scale: Vec3 = Vec3(1f, 1f, 1f),
        position: Vec3 = Vec3.ZERO,
        rotation: Quat = Quat.IDENTITY,
        options: ColladaExportOptions = ColladaExportOptions(assetName = name),
    ): ColladaExportResult {
        val node = PrimExportNode(
            id = "prim_0",
            name = name,
            mesh = null,
            params = params,
            textures = textures,
            position = position,
            rotation = rotation,
            scale = scale,
        )
        return exportNodes(listOf(node), options)
    }

    private fun defaultSimObjectMesh(obj: SimObject, detail: Int): PrimMesh = if (PCode.isFoliage(obj.pcode)) {
        val tier = MeshLod.detailTierForPrimDetail(detail)
        PrimMesh(FoliageMeshGenerator.build(obj, detailTier = tier, heightmap = null))
    } else {
        PrimVolume.build(obj.params, detail)
    }

    private fun effectiveTexturesForSimObject(obj: SimObject): TextureEntry? {
        if (!PCode.isFoliage(obj.pcode)) return obj.textures
        return when {
            PCode.isTree(obj.pcode) -> {
                val trunk = FoliageMeshGenerator.defaultFaceAppearance(obj, FoliageMeshGenerator.FACE_TRUNK)
                val foliage = FoliageMeshGenerator.defaultFaceAppearance(obj, FoliageMeshGenerator.FACE_FOLIAGE)
                TextureEntry(
                    default = foliage,
                    faces = mapOf(
                        FoliageMeshGenerator.FACE_TRUNK to trunk,
                        FoliageMeshGenerator.FACE_FOLIAGE to foliage,
                    ),
                )
            }

            PCode.isGrass(obj.pcode) -> {
                val grass = FoliageMeshGenerator.defaultFaceAppearance(obj, FoliageMeshGenerator.FACE_GRASS)
                TextureEntry(
                    default = grass,
                    faces = mapOf(FoliageMeshGenerator.FACE_GRASS to grass),
                )
            }

            else -> obj.textures
        }
    }

    /** Export a single [SimObject] or multi-prim linkset to a validated COLLADA 1.4.1 byte array. */
    fun exportLinkset(
        objects: List<SimObject>,
        options: ColladaExportOptions = ColladaExportOptions(),
        meshResolver: (SimObject, Int) -> PrimMesh = ::defaultSimObjectMesh,
        pbrResolver: ((SimObject) -> Map<Int, ResolvedPbr>)? = null,
    ): ColladaExportResult {
        require(objects.isNotEmpty()) { "Linkset contains no objects to export" }
        val nodes = objects.mapIndexed { idx, obj ->
            PrimExportNode.fromSimObject(
                obj = obj,
                mesh = null,
                name = "Prim_${obj.localId.takeIf { it != 0L } ?: idx}",
                pbrFaces = pbrResolver?.invoke(obj).orEmpty(),
            )
        }
        return exportNodesInternal(
            nodes = nodes,
            options = options,
            meshProvider = { idx, _, detail -> meshResolver(objects[idx], detail) },
        )
    }

    /** Stream a [SimObject] linkset directly to [writer] without building an XML DOM in memory. */
    fun exportLinksetToWriter(
        objects: List<SimObject>,
        writer: Writer,
        options: ColladaExportOptions = ColladaExportOptions(),
        meshResolver: (SimObject, Int) -> PrimMesh = ::defaultSimObjectMesh,
        pbrResolver: ((SimObject) -> Map<Int, ResolvedPbr>)? = null,
        primNameResolver: ((SimObject, Int) -> String)? = null,
    ): ColladaExportSummary {
        require(objects.isNotEmpty()) { "Linkset contains no objects to export" }
        val nodes = objects.mapIndexed { idx, obj ->
            PrimExportNode.fromSimObject(
                obj = obj,
                mesh = null,
                name = primNameResolver?.invoke(obj, idx)?.takeIf { it.isNotBlank() }
                    ?: "Prim_${obj.localId.takeIf { it != 0L } ?: idx}",
                pbrFaces = pbrResolver?.invoke(obj).orEmpty(),
            )
        }
        return exportToWriterInternal(
            nodes = nodes,
            writer = writer,
            options = options,
            meshProvider = { idx, _, detail -> meshResolver(objects[idx], detail) },
        )
    }

    /** Export arbitrary [PrimExportNode] assemblies to a COLLADA 1.4.1 byte array. */
    fun exportNodes(
        nodes: List<PrimExportNode>,
        options: ColladaExportOptions = ColladaExportOptions(),
    ): ColladaExportResult = exportNodesInternal(
        nodes = nodes,
        options = options,
        meshProvider = { _, node, detail -> resolvePrimMesh(node, detail) },
    )

    private fun exportNodesInternal(
        nodes: List<PrimExportNode>,
        options: ColladaExportOptions,
        meshProvider: (Int, PrimExportNode, Int) -> PrimMesh,
        onPrimMeshResolved: ((Int, PrimMesh, List<MeshFace>) -> Unit)? = null,
    ): ColladaExportResult {
        val baos = ByteArrayOutputStream()
        val summary = OutputStreamWriter(baos, Charsets.UTF_8).use { writer ->
            exportToWriterInternal(
                nodes = nodes,
                writer = writer,
                options = options,
                meshProvider = meshProvider,
                onPrimMeshResolved = onPrimMeshResolved,
            )
        }
        val bytes = baos.toByteArray()
        val finalSummary = if (options.effectiveValidationMode() == ValidationMode.DOM_ROUND_TRIP) {
            val validation = validateCollada(bytes, assetName = options.assetName, lod = lodLabelForDetail(options.detail))
            val extraWarnings = collectValidationWarnings(validation)
            summary.copy(
                warnings = summary.warnings + extraWarnings,
                validation = validation,
            )
        } else {
            summary
        }
        return ColladaExportResult(daeBytes = bytes, summary = finalSummary)
    }

    /**
     * Stream COLLADA 1.4.1 XML directly to [outputFile] on disk via a [BufferedWriter], keeping
     * peak memory bounded to a single prim for large multi-prim linksets.
     *
     * By default ([ValidationMode.INLINE]), normalized faces are validated inline via
     * [MeshAssetDiagnostics.analyzeFace] as each prim streams without reading [outputFile] back
     * into memory or building a W3C DOM. Set [ColladaExportOptions.validationMode] to
     * [ValidationMode.DOM_ROUND_TRIP] to explicitly re-parse [outputFile] via [ColladaDomParser].
     */
    fun exportToFile(
        nodes: List<PrimExportNode>,
        outputFile: File,
        options: ColladaExportOptions = ColladaExportOptions(),
    ): ColladaExportSummary = exportToFileInternal(
        nodes = nodes,
        outputFile = outputFile,
        options = options,
        meshProvider = { _, node, detail -> resolvePrimMesh(node, detail) },
    )

    private fun exportToFileInternal(
        nodes: List<PrimExportNode>,
        outputFile: File,
        options: ColladaExportOptions,
        meshProvider: (Int, PrimExportNode, Int) -> PrimMesh,
        onPrimMeshResolved: ((Int, PrimMesh, List<MeshFace>) -> Unit)? = null,
    ): ColladaExportSummary {
        val _ = outputFile.parentFile?.mkdirs()
        val summary = outputFile.bufferedWriter(Charsets.UTF_8).use { writer ->
            exportToWriterInternal(
                nodes = nodes,
                writer = writer,
                options = options,
                meshProvider = meshProvider,
                onPrimMeshResolved = onPrimMeshResolved,
            )
        }
        return if (options.effectiveValidationMode() == ValidationMode.DOM_ROUND_TRIP) {
            val validation = validateCollada(
                outputFile.readBytes(),
                assetName = options.assetName,
                lod = lodLabelForDetail(options.detail),
            )
            summary.copy(
                warnings = summary.warnings + collectValidationWarnings(validation),
                validation = validation,
            )
        } else {
            summary
        }
    }

    /**
     * Stream COLLADA 1.4.1 XML directly to [writer].
     * Does not close [writer]; flushes buffered output before returning.
     *
     * Geometry arrays (`positions`, `normals`, `uvs`, `indices`) are resolved, normalized,
     * optionally validated inline via [MeshAssetDiagnostics.analyzeFace], written, and released
     * one prim at a time so heap usage stays bounded by a single prim.
     */
    fun exportToWriter(
        nodes: List<PrimExportNode>,
        writer: Writer,
        options: ColladaExportOptions = ColladaExportOptions(),
    ): ColladaExportSummary = exportToWriterInternal(
        nodes = nodes,
        writer = writer,
        options = options,
        meshProvider = { _, node, detail -> resolvePrimMesh(node, detail) },
    )

    private fun exportToWriterInternal(
        nodes: List<PrimExportNode>,
        writer: Writer,
        options: ColladaExportOptions,
        meshProvider: (Int, PrimExportNode, Int) -> PrimMesh,
        onPrimMeshResolved: ((Int, PrimMesh, List<MeshFace>) -> Unit)? = null,
    ): ColladaExportSummary {
        require(nodes.isNotEmpty()) { "At least one prim node is required for COLLADA export" }

        val warnings = ArrayList<String>()
        val worldTransforms = computeWorldTransforms(nodes, options.ancestorTransforms)
        val rootFrames = resolveRootFrames(nodes, worldTransforms, options.ancestorTransforms)
        val resolvedImages = LinkedHashMap<UUID, Pair<String, String>>()

        // Pass 1: Collect lightweight part & material metadata only (no vertex/normal/UV/index buffers retained).
        val parts = ArrayList<PreparedGeometryPartMeta>()
        var totalFaces = 0
        var singleNodeMesh: PrimMesh? = null

        for ((nodeIdx, node) in nodes.withIndex()) {
            val resolvedMesh = meshProvider(nodeIdx, node, options.detail)
            val validFaceIndices = extractValidFaceIndices(resolvedMesh)
            if (validFaceIndices.isEmpty()) continue
            if (nodes.size == 1) {
                singleNodeMesh = resolvedMesh
            }

            if (node.flexible != null) {
                warnings += formatFlexibleBakeWarning(node.name)
            }

            val (worldPos, worldRot) = worldTransforms[nodeIdx]
            val rootFrame = rootFrames[nodeIdx]
            val baseId = sanitizeXmlId(node.id.ifBlank { "prim_$nodeIdx" }) + "_$nodeIdx"

            val faceIndexGroups: List<Pair<String, List<Int>>> = when {
                validFaceIndices.size <= MAX_SL_MATERIAL_FACES -> {
                    listOf("" to validFaceIndices)
                }

                options.faceLimitPolicy == FaceLimitPolicy.FAIL -> {
                    throw FaceLimitExceededException(
                        primName = node.name,
                        faceCount = validFaceIndices.size,
                    )
                }

                options.faceLimitPolicy == FaceLimitPolicy.SPLIT_MESHES -> {
                    val chunks = validFaceIndices.chunked(MAX_SL_MATERIAL_FACES)
                    warnings += "Prim '${node.name}' had ${validFaceIndices.size} faces (>${MAX_SL_MATERIAL_FACES}); " +
                        "split into ${chunks.size} meshes."
                    chunks.mapIndexed { chunkIdx, chunk -> "_part$chunkIdx" to chunk }
                }

                else -> {
                    warnings += "Prim '${node.name}' had ${validFaceIndices.size} faces (>${MAX_SL_MATERIAL_FACES}); " +
                        "remapped excess faces into material slot ${MAX_SL_MATERIAL_FACES - 1}."
                    listOf("" to validFaceIndices.take(MAX_SL_MATERIAL_FACES))
                }
            }

            for ((suffix, groupFaceIndices) in faceIndexGroups) {
                val geomId = "${baseId}$suffix-mesh"
                val geomName = if (suffix.isEmpty()) node.name else "${node.name}$suffix"
                val nodeId = "${baseId}$suffix-node"
                val preparedFaces = ArrayList<PreparedFaceMeta>(groupFaceIndices.size)

                for ((slotIdx, faceIndex) in groupFaceIndices.withIndex()) {
                    val appearance = node.textures?.face(faceIndex) ?: DEFAULT_APPEARANCE
                    val pbr = node.pbrFaces[faceIndex]
                    if (pbr != null) {
                        formatLossyPbrWarning(node.name, faceIndex, pbr)?.let { warnings += it }
                    }
                    val diffuseTextureId: UUID? = if (pbr != null) {
                        pbr.textures[TextureSlot.BASE_COLOR]
                            ?.takeUnless { it == FaceAppearance.NULL_ID || it == FaceAppearance.BLANK_ID }
                    } else if (appearance.hasTexture) {
                        appearance.textureId
                    } else {
                        null
                    }
                    val resolvedImageId = if (diffuseTextureId != null && options.textureFileResolver != null) {
                        val existing = resolvedImages[diffuseTextureId]
                        if (existing != null) {
                            existing.first
                        } else {
                            val relativePath = options.textureFileResolver.invoke(diffuseTextureId)
                                ?.takeIf { it.isNotBlank() }
                            if (relativePath != null) {
                                val imgId = sanitizeXmlId("img_$diffuseTextureId")
                                resolvedImages[diffuseTextureId] = imgId to relativePath
                                imgId
                            } else {
                                null
                            }
                        }
                    } else {
                        null
                    }
                    val matId = "mat_${baseId}${suffix}_f$slotIdx"
                    val effId = "eff_${baseId}${suffix}_f$slotIdx"
                    val matName = "${geomName}_Face_$faceIndex"
                    preparedFaces += PreparedFaceMeta(
                        faceIndex = faceIndex,
                        materialId = matId,
                        materialName = matName,
                        effectId = effId,
                        appearance = appearance,
                        imageId = resolvedImageId,
                        pbr = pbr,
                    )
                    totalFaces++
                }

                parts += PreparedGeometryPartMeta(
                    geometryId = geomId,
                    geometryName = geomName,
                    nodeId = nodeId,
                    nodeName = geomName,
                    sourceNodeIndex = nodeIdx,
                    rootFrame = rootFrame,
                    faces = preparedFaces,
                    scale = node.scale,
                    worldPos = worldPos,
                    worldRot = worldRot,
                )
            }
        }

        require(parts.isNotEmpty()) { "Exported prims contain no triangle geometry" }

        val runInlineValidation = options.effectiveValidationMode() == ValidationMode.INLINE
        val inlineFaceReports = if (runInlineValidation) ArrayList<MeshFaceMetadataReport>(totalFaces) else null
        var totalVertices = 0
        var totalTriangles = 0

        val streamMeshProvider: (Int, PrimExportNode, Int) -> PrimMesh =
            if (singleNodeMesh != null) {
                { idx, node, detail ->
                    if (idx == 0) {
                        val reused = singleNodeMesh
                        singleNodeMesh = null
                        reused ?: meshProvider(idx, node, detail)
                    } else {
                        meshProvider(idx, node, detail)
                    }
                }
            } else {
                meshProvider
            }

        val out = if (writer is BufferedWriter) writer else BufferedWriter(writer, 16 * 1024)
        streamColladaDocument(
            out = out,
            nodes = nodes,
            parts = parts,
            worldTransforms = worldTransforms,
            resolvedImages = resolvedImages.values.toList(),
            options = options,
            meshProvider = streamMeshProvider,
            onPrimMeshResolved = onPrimMeshResolved,
            inlineFaceReports = inlineFaceReports,
            onGeometryStats = { verts, tris ->
                totalVertices += verts
                totalTriangles += tris
            },
        )
        out.flush()

        val inlineValidation = if (inlineFaceReports != null) {
            val validation = enforceAndBuildValidationResult(
                faceReports = inlineFaceReports,
                assetName = options.assetName,
                lod = lodLabelForDetail(options.detail),
            )
            warnings += collectValidationWarnings(validation)
            validation
        } else {
            null
        }

        return ColladaExportSummary(
            geometryCount = parts.size,
            materialCount = totalFaces,
            faceCount = totalFaces,
            vertexCount = totalVertices,
            triangleCount = totalTriangles,
            warnings = warnings,
            validation = inlineValidation,
        )
    }

    /**
     * Generate all 4 Second Life LOD `.dae` variants (`high_lod`, `medium_lod`, `low_lod`,
     * `lowest_lod`) using [MeshLod.PRIM_DETAIL_STEPS] and [MeshUploadEncoder.decimateSubmesh],
     * plus a watertight convex-hull physics `.dae` using [MeshUploadEncoder.computePhysicsConvexHull].
     *
     * Releases each LOD tier's [PrimMesh] buffers before building the next tier and derives
     * physics convex hulls per prim during the high-LOD pass. For large linksets on memory-
     * constrained devices, prefer [exportLodPackageToDirectory] to stream each tier directly
     * to disk without retaining all 5 `.dae` byte arrays in RAM.
     */
    fun exportLodPackage(
        nodes: List<PrimExportNode>,
        options: ColladaExportOptions = ColladaExportOptions(),
    ): ColladaLodPackage = exportLodPackageInternal(
        nodes = nodes,
        options = options,
        tierMeshProvider = { _, node, detail -> resolvePrimMesh(node, detail) },
        hasCustomMeshResolver = false,
    )

    private fun exportLodPackageInternal(
        nodes: List<PrimExportNode>,
        options: ColladaExportOptions,
        tierMeshProvider: (Int, PrimExportNode, Int) -> PrimMesh,
        hasCustomMeshResolver: Boolean,
    ): ColladaLodPackage {
        require(nodes.isNotEmpty()) { "At least one prim node is required for LOD package export" }

        val highDetail = MeshLod.primDetailForTier(3)
        val physicsHulls = arrayOfNulls<PrimMesh>(nodes.size)
        val prevTriCounts = IntArray(nodes.size)
        val prevFaceCounts = IntArray(nodes.size)
        // Retain at most one tier's PrimMesh for nodes that cannot be rebuilt directly from PrimParams.
        val carriedMeshes = arrayOfNulls<PrimMesh>(nodes.size)

        val highRes = exportNodesInternal(
            nodes = nodes,
            options = options.copy(detail = highDetail),
            meshProvider = tierMeshProvider,
            onPrimMeshResolved = { idx, highMesh, preparedFaces ->
                physicsHulls[idx] = buildPhysicsHullPrimMesh(PrimMesh(preparedFaces), nodes[idx].name)
                prevTriCounts[idx] = totalTriangles(highMesh)
                prevFaceCounts[idx] = highMesh.faces.size
                if (nodes[idx].mesh != null || nodes[idx].params == null) {
                    carriedMeshes[idx] = highMesh
                }
            },
        )
        populateMissingPhysicsHulls(nodes, highDetail, physicsHulls, tierMeshProvider, options.ancestorTransforms)

        val medRes = exportLowerLodTierInMemory(
            nodes = nodes,
            options = options,
            detailTier = 2,
            prevDetailTier = 3,
            targetRatio = 0.50f,
            gridCells = 24,
            prevTriCounts = prevTriCounts,
            prevFaceCounts = prevFaceCounts,
            carriedMeshes = carriedMeshes,
            tierMeshProvider = tierMeshProvider,
            hasCustomMeshResolver = hasCustomMeshResolver,
        )
        val lowRes = exportLowerLodTierInMemory(
            nodes = nodes,
            options = options,
            detailTier = 1,
            prevDetailTier = 2,
            targetRatio = 0.50f,
            gridCells = 12,
            prevTriCounts = prevTriCounts,
            prevFaceCounts = prevFaceCounts,
            carriedMeshes = carriedMeshes,
            tierMeshProvider = tierMeshProvider,
            hasCustomMeshResolver = hasCustomMeshResolver,
        )
        val lowestRes = exportLowerLodTierInMemory(
            nodes = nodes,
            options = options,
            detailTier = 0,
            prevDetailTier = 1,
            targetRatio = 0.40f,
            gridCells = 6,
            prevTriCounts = prevTriCounts,
            prevFaceCounts = prevFaceCounts,
            carriedMeshes = carriedMeshes,
            tierMeshProvider = tierMeshProvider,
            hasCustomMeshResolver = hasCustomMeshResolver,
        )
        carriedMeshes.fill(null)

        val physicsNodes = buildPhysicsExportNodes(nodes, physicsHulls)
        physicsHulls.fill(null)
        val physicsRes = exportNodes(
            physicsNodes,
            options.copy(
                assetName = "${options.assetName}_physics",
                faceLimitPolicy = FaceLimitPolicy.FAIL,
                detail = MeshLod.primDetailForTier(0),
            ),
        )

        return ColladaLodPackage(
            highLod = highRes,
            mediumLod = medRes,
            lowLod = lowRes,
            lowestLod = lowestRes,
            physicsConvex = physicsRes,
        )
    }

    /** Convenience overload for generating a 4-LOD + convex-hull physics `.dae` package from [SimObject]s. */
    fun exportLinksetLodPackage(
        objects: List<SimObject>,
        options: ColladaExportOptions = ColladaExportOptions(),
        meshResolver: ((SimObject, Int) -> PrimMesh)? = null,
        pbrResolver: ((SimObject) -> Map<Int, ResolvedPbr>)? = null,
    ): ColladaLodPackage {
        require(objects.isNotEmpty()) { "Linkset contains no objects to export" }
        val nodes = objects.mapIndexed { idx, obj ->
            PrimExportNode.fromSimObject(
                obj = obj,
                mesh = null,
                name = "Prim_${obj.localId.takeIf { it != 0L } ?: idx}",
                pbrFaces = pbrResolver?.invoke(obj).orEmpty(),
            )
        }
        val effectiveResolver = meshResolver ?: if (objects.any { PCode.isFoliage(it.pcode) }) {
            ::defaultSimObjectMesh
        } else {
            null
        }
        return if (effectiveResolver != null) {
            exportLodPackageInternal(
                nodes = nodes,
                options = options,
                tierMeshProvider = { idx, _, detail -> effectiveResolver(objects[idx], detail) },
                hasCustomMeshResolver = true,
            )
        } else {
            exportLodPackage(nodes, options)
        }
    }

    /**
     * Sequentially stream all 4 Second Life LOD variants (`high_lod.dae`, `medium_lod.dae`,
     * `low_lod.dae`, `lowest_lod.dae`) plus `physics_convex.dae` into [outputDirectory].
     *
     * Each tier is written directly to disk and its [PrimMesh] buffers are released before the
     * next tier begins. Physics convex hulls are derived per prim during the high-LOD pass so
     * high-LOD meshes never remain resident across all 5 exports.
     */
    fun exportLodPackageToDirectory(
        nodes: List<PrimExportNode>,
        outputDirectory: File,
        options: ColladaExportOptions = ColladaExportOptions(),
    ): ColladaLodFilePackage = exportLodPackageToDirectoryInternal(
        nodes = nodes,
        outputDirectory = outputDirectory,
        options = options,
        tierMeshProvider = { _, node, detail -> resolvePrimMesh(node, detail) },
        hasCustomMeshResolver = false,
    )

    private fun exportLodPackageToDirectoryInternal(
        nodes: List<PrimExportNode>,
        outputDirectory: File,
        options: ColladaExportOptions,
        tierMeshProvider: (Int, PrimExportNode, Int) -> PrimMesh,
        hasCustomMeshResolver: Boolean,
    ): ColladaLodFilePackage {
        require(nodes.isNotEmpty()) { "At least one prim node is required for LOD package export" }
        val _ = outputDirectory.mkdirs()

        val highDetail = MeshLod.primDetailForTier(3)
        val physicsHulls = arrayOfNulls<PrimMesh>(nodes.size)
        val prevTriCounts = IntArray(nodes.size)
        val prevFaceCounts = IntArray(nodes.size)
        // Retain at most one tier's PrimMesh for nodes that require decimation from the previous tier.
        val carriedMeshes = arrayOfNulls<PrimMesh>(nodes.size)

        val highFile = File(outputDirectory, "high_lod.dae")
        val highSummary = exportToFileInternal(
            nodes = nodes,
            outputFile = highFile,
            options = options.copy(detail = highDetail),
            meshProvider = tierMeshProvider,
            onPrimMeshResolved = { idx, highMesh, preparedFaces ->
                physicsHulls[idx] = buildPhysicsHullPrimMesh(PrimMesh(preparedFaces), nodes[idx].name)
                prevTriCounts[idx] = totalTriangles(highMesh)
                prevFaceCounts[idx] = highMesh.faces.size
                if (nodes[idx].mesh != null || nodes[idx].params == null) {
                    carriedMeshes[idx] = highMesh
                }
            },
        )
        populateMissingPhysicsHulls(nodes, highDetail, physicsHulls, tierMeshProvider, options.ancestorTransforms)

        val medFile = File(outputDirectory, "medium_lod.dae")
        val medSummary = exportLowerLodTierToFile(
            nodes = nodes,
            outputFile = medFile,
            options = options,
            detailTier = 2,
            prevDetailTier = 3,
            targetRatio = 0.50f,
            gridCells = 24,
            prevTriCounts = prevTriCounts,
            prevFaceCounts = prevFaceCounts,
            carriedMeshes = carriedMeshes,
            tierMeshProvider = tierMeshProvider,
            hasCustomMeshResolver = hasCustomMeshResolver,
        )

        val lowFile = File(outputDirectory, "low_lod.dae")
        val lowSummary = exportLowerLodTierToFile(
            nodes = nodes,
            outputFile = lowFile,
            options = options,
            detailTier = 1,
            prevDetailTier = 2,
            targetRatio = 0.50f,
            gridCells = 12,
            prevTriCounts = prevTriCounts,
            prevFaceCounts = prevFaceCounts,
            carriedMeshes = carriedMeshes,
            tierMeshProvider = tierMeshProvider,
            hasCustomMeshResolver = hasCustomMeshResolver,
        )

        val lowestFile = File(outputDirectory, "lowest_lod.dae")
        val lowestSummary = exportLowerLodTierToFile(
            nodes = nodes,
            outputFile = lowestFile,
            options = options,
            detailTier = 0,
            prevDetailTier = 1,
            targetRatio = 0.40f,
            gridCells = 6,
            prevTriCounts = prevTriCounts,
            prevFaceCounts = prevFaceCounts,
            carriedMeshes = carriedMeshes,
            tierMeshProvider = tierMeshProvider,
            hasCustomMeshResolver = hasCustomMeshResolver,
        )
        carriedMeshes.fill(null)

        val physicsFile = File(outputDirectory, "physics_convex.dae")
        val physicsNodes = buildPhysicsExportNodes(nodes, physicsHulls)
        physicsHulls.fill(null)
        val physicsSummary = exportToFile(
            nodes = physicsNodes,
            outputFile = physicsFile,
            options = options.copy(
                assetName = "${options.assetName}_physics",
                faceLimitPolicy = FaceLimitPolicy.FAIL,
                detail = MeshLod.primDetailForTier(0),
            ),
        )

        return ColladaLodFilePackage(
            outputDirectory = outputDirectory,
            highLod = ColladaFileExportResult(highFile, highSummary),
            mediumLod = ColladaFileExportResult(medFile, medSummary),
            lowLod = ColladaFileExportResult(lowFile, lowSummary),
            lowestLod = ColladaFileExportResult(lowestFile, lowestSummary),
            physicsConvex = ColladaFileExportResult(physicsFile, physicsSummary),
        )
    }

    /** Convenience overload for streaming a 4-LOD + convex-hull physics `.dae` package from [SimObject]s to disk. */
    fun exportLinksetLodPackageToDirectory(
        objects: List<SimObject>,
        outputDirectory: File,
        options: ColladaExportOptions = ColladaExportOptions(),
        meshResolver: ((SimObject, Int) -> PrimMesh)? = null,
        pbrResolver: ((SimObject) -> Map<Int, ResolvedPbr>)? = null,
        primNameResolver: ((SimObject, Int) -> String)? = null,
    ): ColladaLodFilePackage {
        require(objects.isNotEmpty()) { "Linkset contains no objects to export" }
        val nodes = objects.mapIndexed { idx, obj ->
            PrimExportNode.fromSimObject(
                obj = obj,
                mesh = null,
                name = primNameResolver?.invoke(obj, idx)?.takeIf { it.isNotBlank() }
                    ?: "Prim_${obj.localId.takeIf { it != 0L } ?: idx}",
                pbrFaces = pbrResolver?.invoke(obj).orEmpty(),
            )
        }
        val effectiveResolver = meshResolver ?: if (objects.any { PCode.isFoliage(it.pcode) }) {
            ::defaultSimObjectMesh
        } else {
            null
        }
        return if (effectiveResolver != null) {
            exportLodPackageToDirectoryInternal(
                nodes = nodes,
                outputDirectory = outputDirectory,
                options = options,
                tierMeshProvider = { idx, _, detail -> effectiveResolver(objects[idx], detail) },
                hasCustomMeshResolver = true,
            )
        } else {
            exportLodPackageToDirectory(nodes, outputDirectory, options)
        }
    }

    private fun populateMissingPhysicsHulls(
        nodes: List<PrimExportNode>,
        highDetail: Int,
        physicsHulls: Array<PrimMesh?>,
        tierMeshProvider: (Int, PrimExportNode, Int) -> PrimMesh,
        ancestorTransforms: Map<Long, AncestorTransform> = emptyMap(),
    ) {
        if (physicsHulls.none { it == null }) return
        val worldTransforms = computeWorldTransforms(nodes, ancestorTransforms)
        for (i in nodes.indices) {
            if (physicsHulls[i] == null) {
                val node = nodes[i]
                val highMesh = tierMeshProvider(i, node, highDetail)
                val normalizedFaces = extractNormalizedFaces(highMesh)
                if (normalizedFaces.isEmpty()) continue
                val preparedFaces = PrimGeometryNormalizer.prepareUnprojectedUnitSpaceFaces(
                    faces = normalizedFaces,
                    scale = node.scale,
                    flexible = node.flexible,
                    worldRot = worldTransforms[i].second,
                )
                if (preparedFaces.isEmpty()) continue
                physicsHulls[i] = buildPhysicsHullPrimMesh(PrimMesh(preparedFaces), node.name)
            }
        }
    }

    private fun buildPhysicsExportNodes(
        nodes: List<PrimExportNode>,
        physicsHulls: Array<PrimMesh?>,
    ): List<PrimExportNode> = nodes.mapIndexedNotNull { i, n ->
        val hull = physicsHulls[i] ?: return@mapIndexedNotNull null
        n.copy(
            id = "${n.id}_phys",
            name = "${n.name}_physics",
            mesh = hull,
            params = null,
            textures = null,
            scale = PrimGeometryNormalizer.positiveScale(n.scale),
            pbrFaces = emptyMap(),
            flexible = null,
        )
    }

    private fun exportLowerLodTierInMemory(
        nodes: List<PrimExportNode>,
        options: ColladaExportOptions,
        detailTier: Int,
        prevDetailTier: Int,
        targetRatio: Float,
        gridCells: Int,
        prevTriCounts: IntArray,
        prevFaceCounts: IntArray,
        carriedMeshes: Array<PrimMesh?>,
        tierMeshProvider: (Int, PrimExportNode, Int) -> PrimMesh,
        hasCustomMeshResolver: Boolean,
    ): ColladaExportResult {
        val tierDetail = MeshLod.primDetailForTier(detailTier)
        val prevDetail = MeshLod.primDetailForTier(prevDetailTier)
        val nextTriCounts = IntArray(nodes.size)
        val nextFaceCounts = IntArray(nodes.size)
        val nextCarried = arrayOfNulls<PrimMesh>(nodes.size)

        val result = exportNodesInternal(
            nodes = nodes,
            options = options.copy(detail = tierDetail),
            meshProvider = { idx, node, detail ->
                nextCarried[idx] ?: run {
                    val built = buildLowerLodMeshForNode(
                        nodeIndex = idx,
                        node = node,
                        prevMesh = carriedMeshes[idx],
                        prevDetail = prevDetail,
                        prevTris = prevTriCounts[idx],
                        prevFaces = prevFaceCounts[idx],
                        detail = detail,
                        targetRatio = targetRatio,
                        gridCells = gridCells,
                        tierMeshProvider = tierMeshProvider,
                        hasCustomMeshResolver = hasCustomMeshResolver,
                    )
                    if (built.wasDecimated) {
                        nextCarried[idx] = built.mesh
                        carriedMeshes[idx] = null
                    }
                    built.mesh
                }
            },
            onPrimMeshResolved = { idx, mesh, _ ->
                nextTriCounts[idx] = totalTriangles(mesh)
                nextFaceCounts[idx] = mesh.faces.size
            },
        )

        for (i in nodes.indices) {
            prevTriCounts[i] = nextTriCounts[i]
            prevFaceCounts[i] = nextFaceCounts[i]
            carriedMeshes[i] = nextCarried[i]
        }
        return result
    }

    private fun exportLowerLodTierToFile(
        nodes: List<PrimExportNode>,
        outputFile: File,
        options: ColladaExportOptions,
        detailTier: Int,
        prevDetailTier: Int,
        targetRatio: Float,
        gridCells: Int,
        prevTriCounts: IntArray,
        prevFaceCounts: IntArray,
        carriedMeshes: Array<PrimMesh?>,
        tierMeshProvider: (Int, PrimExportNode, Int) -> PrimMesh,
        hasCustomMeshResolver: Boolean,
    ): ColladaExportSummary {
        val tierDetail = MeshLod.primDetailForTier(detailTier)
        val prevDetail = MeshLod.primDetailForTier(prevDetailTier)
        val nextTriCounts = IntArray(nodes.size)
        val nextFaceCounts = IntArray(nodes.size)
        val nextCarried = arrayOfNulls<PrimMesh>(nodes.size)

        val summary = exportToFileInternal(
            nodes = nodes,
            outputFile = outputFile,
            options = options.copy(detail = tierDetail),
            meshProvider = { idx, node, detail ->
                nextCarried[idx] ?: run {
                    val built = buildLowerLodMeshForNode(
                        nodeIndex = idx,
                        node = node,
                        prevMesh = carriedMeshes[idx],
                        prevDetail = prevDetail,
                        prevTris = prevTriCounts[idx],
                        prevFaces = prevFaceCounts[idx],
                        detail = detail,
                        targetRatio = targetRatio,
                        gridCells = gridCells,
                        tierMeshProvider = tierMeshProvider,
                        hasCustomMeshResolver = hasCustomMeshResolver,
                    )
                    if (built.wasDecimated) {
                        nextCarried[idx] = built.mesh
                        carriedMeshes[idx] = null
                    }
                    built.mesh
                }
            },
            onPrimMeshResolved = { idx, mesh, _ ->
                nextTriCounts[idx] = totalTriangles(mesh)
                nextFaceCounts[idx] = mesh.faces.size
            },
        )

        for (i in nodes.indices) {
            prevTriCounts[i] = nextTriCounts[i]
            prevFaceCounts[i] = nextFaceCounts[i]
            carriedMeshes[i] = nextCarried[i]
        }
        return summary
    }

    /**
     * Validate COLLADA `.dae` bytes through [ColladaDomParser.parseDocument],
     * [ColladaDomParser.parseGeometries], and [MeshAssetDiagnostics.analyzeAsset].
     *
     * Throws [IllegalStateException] if the document contains no geometry, degenerate/non-finite
     * normals, faces whose triangles are all degenerate, or normals opposing triangle winding.
     */
    fun validateCollada(
        daeBytes: ByteArray,
        assetName: String = "PrimExport",
        lod: String = "high_lod",
    ): ColladaValidationResult {
        val doc = ColladaDomParser.parseDocument(daeBytes, wrapErrors = true)
        val primitives = ColladaDomParser.parseGeometries(doc)
        check(primitives.isNotEmpty()) { "Exported COLLADA '$assetName' contains no parseable geometry" }

        val faces = primitives.mapIndexed { idx, prim ->
            val normals = prim.normals ?: ColladaDomParser.computeNormals(
                prim.positions,
                prim.indices,
                fallbackX = 0f,
                fallbackY = 0f,
                fallbackZ = 1f,
            )
            MeshFace(
                faceIndex = idx,
                positions = prim.positions,
                normals = normals,
                uvs = prim.uvs,
                indices = prim.indices,
            )
        }
        val diagnostics = MeshAssetDiagnostics.analyzeAsset(
            assetId = "export:$assetName",
            name = assetName,
            sourceKind = MeshAssetSourceKind.PRIM_VOLUME,
            lod = lod,
            faces = faces,
        )
        return enforceValidationOnDiagnostics(
            diagnostics = diagnostics,
            parsedPrimitiveCount = primitives.size,
            assetName = assetName,
        )
    }

    private fun enforceAndBuildValidationResult(
        faceReports: List<MeshFaceMetadataReport>,
        assetName: String,
        lod: String,
    ): ColladaValidationResult {
        check(faceReports.isNotEmpty()) { "Exported COLLADA '$assetName' contains no parseable geometry" }
        val totalVerts = faceReports.sumOf { it.vertexCount }
        val totalTriangles = faceReports.sumOf { it.triangleCount }
        val anomalies = ArrayList<MeshAnomalyType>()
        if (faceReports.any { it.hasReversedNormals }) {
            anomalies += MeshAnomalyType.REVERSED_NORMALS
        }
        if (faceReports.any { it.zeroOrNaNNormalCount > 0 }) {
            anomalies += MeshAnomalyType.DEGENERATE_NORMALS
        }
        if (faceReports.any { it.hasInvertedUvs }) {
            anomalies += MeshAnomalyType.INVERTED_UV_COORDS
        }
        if (faceReports.any { it.nonFiniteOrExtremeUvCount > 0 }) {
            anomalies += MeshAnomalyType.OUT_OF_RANGE_UVS
        }
        val defectAnomalies = anomalies.filterNot { it.isInformational }
        val infoAnomalies = anomalies.filter { it.isInformational }
        val summary = when {
            defectAnomalies.isNotEmpty() -> anomalies.joinToString(" · ") { it.label }

            infoAnomalies.isNotEmpty() ->
                "OK (${infoAnomalies.joinToString(" · ") { it.label }}) · ${faceReports.size} face(s), $totalVerts verts, $totalTriangles tris"

            else ->
                "OK · ${faceReports.size} face(s), $totalVerts verts, $totalTriangles tris — normals outward, UVs consistent, positive scale"
        }
        val diagnostics = MeshAssetDiagnosticReport(
            assetId = "export:$assetName",
            name = assetName,
            sourceKind = MeshAssetSourceKind.PRIM_VOLUME,
            lod = lod,
            totalVertices = totalVerts,
            totalTriangles = totalTriangles,
            faceReports = faceReports,
            anomalies = anomalies,
            summaryMessage = summary,
        )
        return enforceValidationOnDiagnostics(
            diagnostics = diagnostics,
            parsedPrimitiveCount = faceReports.size,
            assetName = assetName,
        )
    }

    private fun enforceValidationOnDiagnostics(
        diagnostics: MeshAssetDiagnosticReport,
        parsedPrimitiveCount: Int,
        assetName: String,
    ): ColladaValidationResult {
        val degenerateNormals = diagnostics.faceReports.sumOf { it.zeroOrNaNNormalCount }
        check(degenerateNormals == 0) {
            "Exported COLLADA '$assetName' failed validation: $degenerateNormals degenerate/non-finite normals"
        }

        val allDegenerateFaces = diagnostics.faceReports.filter { report ->
            report.triangleCount > 0 && report.degenerateTriangleCount == report.triangleCount
        }
        check(allDegenerateFaces.isEmpty()) {
            "Exported COLLADA '$assetName' failed validation: ${allDegenerateFaces.size} face(s) contain only degenerate triangles"
        }

        val windingBadFaces = diagnostics.faceReports.filter { report ->
            val validTris = (report.triangleCount - report.degenerateTriangleCount).coerceAtLeast(1)
            report.windingMismatchTriangleCount.toFloat() / validTris.toFloat() > 0.25f
        }
        check(windingBadFaces.isEmpty()) {
            "Exported COLLADA '$assetName' failed validation: ${windingBadFaces.size} face(s) have reversed normal winding"
        }

        return ColladaValidationResult(
            parsedPrimitiveCount = parsedPrimitiveCount,
            totalVertices = diagnostics.totalVertices,
            totalTriangles = diagnostics.totalTriangles,
            diagnostics = diagnostics,
        )
    }

    private fun collectValidationWarnings(validation: ColladaValidationResult): List<String> {
        val out = ArrayList<String>()
        if (validation.diagnostics.hasReversedNormals) {
            out += "MeshAssetDiagnostics flagged inward-facing normals (expected for hollow interior prim walls)."
        }
        return out
    }
}
