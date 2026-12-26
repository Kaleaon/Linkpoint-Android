package app.linkpoint.core.scene

import app.linkpoint.core.diagnostics.MeshAnomalyType
import app.linkpoint.core.diagnostics.MeshAssetDiagnosticReport
import app.linkpoint.core.diagnostics.MeshAssetDiagnostics
import app.linkpoint.core.diagnostics.MeshAssetSourceKind
import app.linkpoint.core.diagnostics.MeshFaceMetadataReport
import app.linkpoint.core.util.XmlSupport
import java.io.BufferedWriter
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStreamWriter
import java.io.Writer
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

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
                textures = obj.textures,
                position = obj.position,
                rotation = obj.rotation,
                scale = obj.scale,
                localId = obj.localId,
                parentId = obj.parentId,
                pbrFaces = pbrFaces,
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
    private data class PreparedFaceMeta(
        val faceIndex: Int,
        val materialId: String,
        val materialName: String,
        val effectId: String,
        val appearance: FaceAppearance,
        val imageId: String? = null,
        val pbr: ResolvedPbr? = null,
    )

    /** Lightweight per-geometry-part metadata and transform plan with no geometry buffer references. */
    private data class PreparedGeometryPartMeta(
        val geometryId: String,
        val geometryName: String,
        val nodeId: String,
        val nodeName: String,
        val sourceNodeIndex: Int,
        val rootNodeIndex: Int,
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

    /** Export a single [SimObject] or multi-prim linkset to a validated COLLADA 1.4.1 byte array. */
    fun exportLinkset(
        objects: List<SimObject>,
        options: ColladaExportOptions = ColladaExportOptions(),
        meshResolver: (SimObject, Int) -> PrimMesh = { obj, detail -> PrimVolume.build(obj.params, detail) },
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
        meshResolver: (SimObject, Int) -> PrimMesh = { obj, detail -> PrimVolume.build(obj.params, detail) },
        pbrResolver: ((SimObject) -> Map<Int, ResolvedPbr>)? = null,
    ): ColladaExportSummary {
        require(objects.isNotEmpty()) { "Linkset contains no objects to export" }
        val nodes = objects.mapIndexed { idx, obj ->
            PrimExportNode.fromSimObject(
                obj = obj,
                mesh = null,
                name = "Prim_${obj.localId.takeIf { it != 0L } ?: idx}",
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
        onPrimMeshResolved: ((Int, PrimMesh) -> Unit)? = null,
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
        onPrimMeshResolved: ((Int, PrimMesh) -> Unit)? = null,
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
        onPrimMeshResolved: ((Int, PrimMesh) -> Unit)? = null,
    ): ColladaExportSummary {
        require(nodes.isNotEmpty()) { "At least one prim node is required for COLLADA export" }

        val warnings = ArrayList<String>()
        val worldTransforms = computeWorldTransforms(nodes)
        val rootIndices = resolveRootNodeIndices(nodes)
        val resolvedImages = LinkedHashMap<UUID, Pair<String, String>>()

        // Pass 1: Collect lightweight part & material metadata only (no vertex/normal/UV/index buffers retained).
        val parts = ArrayList<PreparedGeometryPartMeta>()
        var totalFaces = 0

        for ((nodeIdx, node) in nodes.withIndex()) {
            val validFaceIndices = extractValidFaceIndices(meshProvider(nodeIdx, node, options.detail))
            if (validFaceIndices.isEmpty()) continue

            val (worldPos, worldRot) = worldTransforms[nodeIdx]
            val rootNodeIndex = rootIndices[nodeIdx]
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
                    rootNodeIndex = rootNodeIndex,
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

        val out = if (writer is BufferedWriter) writer else BufferedWriter(writer, 16 * 1024)
        streamColladaDocument(
            out = out,
            nodes = nodes,
            parts = parts,
            worldTransforms = worldTransforms,
            resolvedImages = resolvedImages.values.toList(),
            options = options,
            meshProvider = meshProvider,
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
            onPrimMeshResolved = { idx, highMesh ->
                physicsHulls[idx] = buildPhysicsHullPrimMesh(highMesh, nodes[idx].name)
                prevTriCounts[idx] = totalTriangles(highMesh)
                prevFaceCounts[idx] = highMesh.faces.size
                if (hasCustomMeshResolver || nodes[idx].mesh != null || nodes[idx].params == null) {
                    carriedMeshes[idx] = highMesh
                }
            },
        )
        populateMissingPhysicsHulls(nodes, highDetail, physicsHulls, tierMeshProvider)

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
        return if (meshResolver != null) {
            exportLodPackageInternal(
                nodes = nodes,
                options = options,
                tierMeshProvider = { idx, _, detail -> meshResolver(objects[idx], detail) },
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
            onPrimMeshResolved = { idx, highMesh ->
                physicsHulls[idx] = buildPhysicsHullPrimMesh(highMesh, nodes[idx].name)
                prevTriCounts[idx] = totalTriangles(highMesh)
                prevFaceCounts[idx] = highMesh.faces.size
                if (hasCustomMeshResolver || nodes[idx].mesh != null || nodes[idx].params == null) {
                    carriedMeshes[idx] = highMesh
                }
            },
        )
        populateMissingPhysicsHulls(nodes, highDetail, physicsHulls, tierMeshProvider)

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
    ): ColladaLodFilePackage {
        require(objects.isNotEmpty()) { "Linkset contains no objects to export" }
        val nodes = objects.mapIndexed { idx, obj ->
            PrimExportNode.fromSimObject(
                obj = obj,
                mesh = null,
                name = "Prim_${obj.localId.takeIf { it != 0L } ?: idx}",
                pbrFaces = pbrResolver?.invoke(obj).orEmpty(),
            )
        }
        return if (meshResolver != null) {
            exportLodPackageToDirectoryInternal(
                nodes = nodes,
                outputDirectory = outputDirectory,
                options = options,
                tierMeshProvider = { idx, _, detail -> meshResolver(objects[idx], detail) },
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
    ) {
        for (i in nodes.indices) {
            if (physicsHulls[i] == null) {
                val highMesh = tierMeshProvider(i, nodes[i], highDetail)
                physicsHulls[i] = buildPhysicsHullPrimMesh(highMesh, nodes[i].name)
            }
        }
    }

    private fun buildPhysicsExportNodes(
        nodes: List<PrimExportNode>,
        physicsHulls: Array<PrimMesh?>,
    ): List<PrimExportNode> = nodes.mapIndexed { i, n ->
        n.copy(
            id = "${n.id}_phys",
            name = "${n.name}_physics",
            mesh = requireNotNull(physicsHulls[i]) { "Missing physics hull for node ${n.name}" },
            params = null,
            textures = null,
            pbrFaces = emptyMap(),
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

        // Advance carried meshes in place for nodes that depend on the previous tier's mesh.
        for (i in nodes.indices) {
            if (carriedMeshes[i] != null) {
                val built = buildLowerLodMeshForNode(
                    nodeIndex = i,
                    node = nodes[i],
                    prevMesh = carriedMeshes[i],
                    prevDetail = prevDetail,
                    prevTris = prevTriCounts[i],
                    prevFaces = prevFaceCounts[i],
                    detail = tierDetail,
                    targetRatio = targetRatio,
                    gridCells = gridCells,
                    tierMeshProvider = tierMeshProvider,
                    hasCustomMeshResolver = hasCustomMeshResolver,
                )
                carriedMeshes[i] = built.mesh
                nextCarried[i] = built.mesh
            }
        }

        val result = exportNodesInternal(
            nodes = nodes,
            options = options.copy(detail = tierDetail),
            meshProvider = { idx, node, detail ->
                nextCarried[idx] ?: run {
                    val built = buildLowerLodMeshForNode(
                        nodeIndex = idx,
                        node = node,
                        prevMesh = null,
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
                    }
                    built.mesh
                }
            },
            onPrimMeshResolved = { idx, mesh ->
                nextTriCounts[idx] = totalTriangles(mesh)
                nextFaceCounts[idx] = mesh.faces.size
                if (hasCustomMeshResolver || nodes[idx].mesh != null || nodes[idx].params == null) {
                    nextCarried[idx] = mesh
                }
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

        // Advance carried meshes in place so the previous tier's buffers are immediately eligible for GC.
        for (i in nodes.indices) {
            if (carriedMeshes[i] != null) {
                val built = buildLowerLodMeshForNode(
                    nodeIndex = i,
                    node = nodes[i],
                    prevMesh = carriedMeshes[i],
                    prevDetail = prevDetail,
                    prevTris = prevTriCounts[i],
                    prevFaces = prevFaceCounts[i],
                    detail = tierDetail,
                    targetRatio = targetRatio,
                    gridCells = gridCells,
                    tierMeshProvider = tierMeshProvider,
                    hasCustomMeshResolver = hasCustomMeshResolver,
                )
                carriedMeshes[i] = built.mesh
                nextCarried[i] = built.mesh
            }
        }

        val summary = exportToFileInternal(
            nodes = nodes,
            outputFile = outputFile,
            options = options.copy(detail = tierDetail),
            meshProvider = { idx, node, detail ->
                nextCarried[idx] ?: run {
                    val built = buildLowerLodMeshForNode(
                        nodeIndex = idx,
                        node = node,
                        prevMesh = null,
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
                    }
                    built.mesh
                }
            },
            onPrimMeshResolved = { idx, mesh ->
                nextTriCounts[idx] = totalTriangles(mesh)
                nextFaceCounts[idx] = mesh.faces.size
                if (hasCustomMeshResolver || nodes[idx].mesh != null || nodes[idx].params == null) {
                    nextCarried[idx] = mesh
                }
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
     * normals, or normals opposing triangle winding.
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

    // ---- Streaming COLLADA 1.4.1 XML writer ------------------------------------------------------

    private fun streamColladaDocument(
        out: BufferedWriter,
        nodes: List<PrimExportNode>,
        parts: List<PreparedGeometryPartMeta>,
        worldTransforms: List<Pair<Vec3, Quat>>,
        resolvedImages: List<Pair<String, String>>,
        options: ColladaExportOptions,
        meshProvider: (Int, PrimExportNode, Int) -> PrimMesh,
        onPrimMeshResolved: ((Int, PrimMesh) -> Unit)?,
        inlineFaceReports: MutableList<MeshFaceMetadataReport>?,
        onGeometryStats: (verts: Int, tris: Int) -> Unit,
    ) {
        out.write("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        out.write("<COLLADA xmlns=\"$COLLADA_NAMESPACE\" version=\"$COLLADA_VERSION\">\n")

        // <asset>
        out.write("  <asset>\n")
        out.write("    <contributor>\n")
        out.write("      <author>Linkpoint</author>\n")
        out.write("      <authoring_tool>${XmlSupport.escapeXml(options.authoringTool)}</authoring_tool>\n")
        out.write("    </contributor>\n")
        out.write("    <created>${XmlSupport.escapeXml(options.timestampIso)}</created>\n")
        out.write("    <modified>${XmlSupport.escapeXml(options.timestampIso)}</modified>\n")
        out.write("    <unit name=\"meter\" meter=\"1.0\"/>\n")
        out.write("    <up_axis>Z_UP</up_axis>\n")
        out.write("  </asset>\n")

        // <library_images>
        if (resolvedImages.isNotEmpty()) {
            out.write("  <library_images>\n")
            for ((imageId, relativePath) in resolvedImages) {
                val idAttr = XmlSupport.escapeXml(imageId, escapeQuotes = true)
                val pathXml = XmlSupport.escapeXml(relativePath)
                out.write("    <image id=\"$idAttr\" name=\"$idAttr\">\n")
                out.write("      <init_from>$pathXml</init_from>\n")
                out.write("    </image>\n")
            }
            out.write("  </library_images>\n")
        }

        // <library_effects>
        out.write("  <library_effects>\n")
        for (part in parts) {
            for (face in part.faces) {
                writeEffect(out, face)
            }
        }
        out.write("  </library_effects>\n")

        // <library_materials>
        out.write("  <library_materials>\n")
        for (part in parts) {
            for (face in part.faces) {
                val idAttr = XmlSupport.escapeXml(face.materialId, escapeQuotes = true)
                val nameAttr = XmlSupport.escapeXml(face.materialName, escapeQuotes = true)
                val effAttr = XmlSupport.escapeXml(face.effectId, escapeQuotes = true)
                out.write("    <material id=\"$idAttr\" name=\"$nameAttr\">\n")
                out.write("      <instance_effect url=\"#$effAttr\"/>\n")
                out.write("    </material>\n")
            }
        }
        out.write("  </library_materials>\n")

        // <library_geometries>: resolve, normalize, validate inline, write, and release one prim at a time.
        out.write("  <library_geometries>\n")
        var partCursor = 0
        while (partCursor < parts.size) {
            val nodeIdx = parts[partCursor].sourceNodeIndex
            var partEnd = partCursor + 1
            while (partEnd < parts.size && parts[partEnd].sourceNodeIndex == nodeIdx) {
                partEnd++
            }
            val node = nodes[nodeIdx]
            val nodeParts = parts.subList(partCursor, partEnd)
            val rawMesh = meshProvider(nodeIdx, node, options.detail)
            onPrimMeshResolved?.invoke(nodeIdx, rawMesh)
            val normalizedFaces = extractNormalizedFaces(rawMesh)
            val planarFaces = PlanarUvProjector.applyIfNeeded(normalizedFaces, node.scale, node.textures)
            val legacyTransformedFaces = applyFaceAppearanceUvTransforms(planarFaces, node.textures)
            val transformedFaces = applyPbrBaseColorUvTransforms(legacyTransformedFaces, node.pbrFaces)
            val faceGroups = partitionFacesForPolicy(transformedFaces, options.faceLimitPolicy)
            check(faceGroups.size == nodeParts.size) {
                "Geometry part count mismatch for node $nodeIdx: expected ${nodeParts.size}, got ${faceGroups.size}"
            }

            val primCentroid = if (inlineFaceReports != null) computeFacesCentroid(transformedFaces) else null
            for (i in nodeParts.indices) {
                val partMeta = nodeParts[i]
                val groupFaces = faceGroups[i]
                check(groupFaces.size == partMeta.faces.size) {
                    "Face count mismatch for geometry '${partMeta.geometryId}': expected ${partMeta.faces.size}, got ${groupFaces.size}"
                }
                var partVerts = 0
                var partTris = 0
                for (face in groupFaces) {
                    partVerts += face.vertexCount
                    partTris += face.indices.size / 3
                    if (inlineFaceReports != null) {
                        val report = MeshAssetDiagnostics.analyzeFace(face, primCentroid)
                            .copy(faceIndex = inlineFaceReports.size)
                        val _ = inlineFaceReports.add(report)
                    }
                }
                onGeometryStats(partVerts, partTris)
                writeGeometry(out, partMeta, groupFaces)
            }
            partCursor = partEnd
        }
        out.write("  </library_geometries>\n")

        // <library_visual_scenes>
        out.write("  <library_visual_scenes>\n")
        out.write("    <visual_scene id=\"Scene\" name=\"Scene\">\n")
        writeVisualSceneNodes(out, nodes, parts, worldTransforms, options)
        out.write("    </visual_scene>\n")
        out.write("  </library_visual_scenes>\n")

        // <scene>
        out.write("  <scene>\n")
        out.write("    <instance_visual_scene url=\"#Scene\"/>\n")
        out.write("  </scene>\n")
        out.write("</COLLADA>\n")
    }

    private fun writeEffect(out: BufferedWriter, face: PreparedFaceMeta) {
        val pbr = face.pbr
        val r: Float
        val g: Float
        val b: Float
        val a: Float
        val er: Float
        val eg: Float
        val eb: Float
        val specStrength: Float
        val shininessVal: Float
        if (pbr != null) {
            r = pbr.baseColor.getOrElse(0) { 1f }.coerceIn(0f, 1f)
            g = pbr.baseColor.getOrElse(1) { 1f }.coerceIn(0f, 1f)
            b = pbr.baseColor.getOrElse(2) { 1f }.coerceIn(0f, 1f)
            val rawAlpha = pbr.baseColor.getOrElse(3) { 1f }.coerceIn(0f, 1f)
            a = if (pbr.alphaMode == AlphaMode.OPAQUE) 1f else rawAlpha
            val strength = if (pbr.emissiveStrength.isFinite()) pbr.emissiveStrength.coerceAtLeast(0f) else 1f
            er = (pbr.emissive.getOrElse(0) { 0f } * strength).coerceIn(0f, 1f)
            eg = (pbr.emissive.getOrElse(1) { 0f } * strength).coerceIn(0f, 1f)
            eb = (pbr.emissive.getOrElse(2) { 0f } * strength).coerceIn(0f, 1f)
            val smoothness = 1f - pbr.roughness.coerceIn(0f, 1f)
            specStrength = (smoothness * 0.5f).coerceIn(0f, 1f)
            shininessVal = (smoothness * 128f).coerceIn(0f, 128f)
        } else {
            val app = face.appearance
            r = app.color.getOrElse(0) { 1f }.coerceIn(0f, 1f)
            g = app.color.getOrElse(1) { 1f }.coerceIn(0f, 1f)
            b = app.color.getOrElse(2) { 1f }.coerceIn(0f, 1f)
            a = app.color.getOrElse(3) { 1f }.coerceIn(0f, 1f)
            val emitFactor = if (app.fullbright) 1f else app.glow.coerceIn(0f, 1f)
            er = (r * emitFactor).coerceIn(0f, 1f)
            eg = (g * emitFactor).coerceIn(0f, 1f)
            eb = (b * emitFactor).coerceIn(0f, 1f)
            specStrength = when (app.shininess.coerceIn(0, 3)) {
                1 -> 0.25f
                2 -> 0.55f
                3 -> 0.85f
                else -> 0.05f
            }
            shininessVal = when (app.shininess.coerceIn(0, 3)) {
                1 -> 32f
                2 -> 64f
                3 -> 128f
                else -> 0f
            }
        }
        val effId = XmlSupport.escapeXml(face.effectId, escapeQuotes = true)
        val imageId = face.imageId?.let { XmlSupport.escapeXml(it, escapeQuotes = true) }
        val surfaceSid = if (imageId != null) "$effId-surface" else null
        val samplerSid = if (imageId != null) "$effId-sampler" else null
        out.write("    <effect id=\"$effId\">\n")
        out.write("      <profile_COMMON>\n")
        if (imageId != null && surfaceSid != null && samplerSid != null) {
            out.write("        <newparam sid=\"$surfaceSid\">\n")
            out.write("          <surface type=\"2D\">\n")
            out.write("            <init_from>$imageId</init_from>\n")
            out.write("          </surface>\n")
            out.write("        </newparam>\n")
            out.write("        <newparam sid=\"$samplerSid\">\n")
            out.write("          <sampler2D>\n")
            out.write("            <source>$surfaceSid</source>\n")
            out.write("          </sampler2D>\n")
            out.write("        </newparam>\n")
        }
        out.write("        <technique sid=\"common\">\n")
        out.write("          <phong>\n")
        out.write("            <emission><color sid=\"emission\">${fmt(er)} ${fmt(eg)} ${fmt(eb)} 1</color></emission>\n")
        if (samplerSid != null) {
            out.write("            <diffuse><texture texture=\"$samplerSid\" texcoord=\"UVMap\"/></diffuse>\n")
        } else {
            out.write("            <diffuse><color sid=\"diffuse\">${fmt(r)} ${fmt(g)} ${fmt(b)} ${fmt(a)}</color></diffuse>\n")
        }
        out.write(
            "            <specular><color sid=\"specular\">" +
                "${fmt(specStrength)} ${fmt(specStrength)} ${fmt(specStrength)} 1" +
                "</color></specular>\n",
        )
        out.write("            <shininess><float sid=\"shininess\">${fmt(shininessVal)}</float></shininess>\n")
        out.write("            <transparency><float sid=\"transparency\">${fmt(a)}</float></transparency>\n")
        out.write("          </phong>\n")
        out.write("        </technique>\n")
        out.write("      </profile_COMMON>\n")
        out.write("    </effect>\n")
    }

    private fun writeGeometry(
        out: BufferedWriter,
        part: PreparedGeometryPartMeta,
        faces: List<MeshFace>,
    ) {
        val geomId = XmlSupport.escapeXml(part.geometryId, escapeQuotes = true)
        val geomName = XmlSupport.escapeXml(part.geometryName, escapeQuotes = true)
        val totalVerts = faces.sumOf { it.positions.size / 3 }
        val posSrcId = "$geomId-positions"
        val posArrId = "$geomId-positions-array"
        val normSrcId = "$geomId-normals"
        val normArrId = "$geomId-normals-array"
        val uvSrcId = "$geomId-uvs"
        val uvArrId = "$geomId-uvs-array"
        val vertsId = "$geomId-vertices"

        out.write("    <geometry id=\"$geomId\" name=\"$geomName\">\n")
        out.write("      <mesh>\n")

        // Positions source
        out.write("        <source id=\"$posSrcId\">\n")
        out.write("          <float_array id=\"$posArrId\" count=\"${totalVerts * 3}\">")
        var first = true
        for (face in faces) {
            val vCount = face.positions.size / 3
            for (i in 0 until vCount * 3) {
                if (!first) out.write(' '.code)
                out.write(fmt(face.positions[i]))
                first = false
            }
        }
        out.write("</float_array>\n")
        out.write("          <technique_common>\n")
        out.write("            <accessor source=\"#$posArrId\" count=\"$totalVerts\" stride=\"3\">\n")
        out.write("              <param name=\"X\" type=\"float\"/>\n")
        out.write("              <param name=\"Y\" type=\"float\"/>\n")
        out.write("              <param name=\"Z\" type=\"float\"/>\n")
        out.write("            </accessor>\n")
        out.write("          </technique_common>\n")
        out.write("        </source>\n")

        // Normals source
        out.write("        <source id=\"$normSrcId\">\n")
        out.write("          <float_array id=\"$normArrId\" count=\"${totalVerts * 3}\">")
        first = true
        for (face in faces) {
            val vCount = face.positions.size / 3
            for (i in 0 until vCount * 3) {
                if (!first) out.write(' '.code)
                out.write(fmt(face.normals[i]))
                first = false
            }
        }
        out.write("</float_array>\n")
        out.write("          <technique_common>\n")
        out.write("            <accessor source=\"#$normArrId\" count=\"$totalVerts\" stride=\"3\">\n")
        out.write("              <param name=\"X\" type=\"float\"/>\n")
        out.write("              <param name=\"Y\" type=\"float\"/>\n")
        out.write("              <param name=\"Z\" type=\"float\"/>\n")
        out.write("            </accessor>\n")
        out.write("          </technique_common>\n")
        out.write("        </source>\n")

        // UVs source
        out.write("        <source id=\"$uvSrcId\">\n")
        out.write("          <float_array id=\"$uvArrId\" count=\"${totalVerts * 2}\">")
        first = true
        for (face in faces) {
            val vCount = face.positions.size / 3
            for (i in 0 until vCount * 2) {
                if (!first) out.write(' '.code)
                out.write(fmt(face.uvs.getOrElse(i) { 0f }))
                first = false
            }
        }
        out.write("</float_array>\n")
        out.write("          <technique_common>\n")
        out.write("            <accessor source=\"#$uvArrId\" count=\"$totalVerts\" stride=\"2\">\n")
        out.write("              <param name=\"S\" type=\"float\"/>\n")
        out.write("              <param name=\"T\" type=\"float\"/>\n")
        out.write("            </accessor>\n")
        out.write("          </technique_common>\n")
        out.write("        </source>\n")

        // Vertices
        out.write("        <vertices id=\"$vertsId\">\n")
        out.write("          <input semantic=\"POSITION\" source=\"#$posSrcId\"/>\n")
        out.write("        </vertices>\n")

        // Per-face <triangles>
        var baseVertex = 0
        for (slotIdx in faces.indices) {
            val face = faces[slotIdx]
            val faceMeta = part.faces[slotIdx]
            val triCount = face.indices.size / 3
            val matSymbol = XmlSupport.escapeXml(faceMeta.materialId, escapeQuotes = true)
            out.write("        <triangles count=\"$triCount\" material=\"$matSymbol\">\n")
            out.write("          <input semantic=\"VERTEX\" source=\"#$vertsId\" offset=\"0\"/>\n")
            out.write("          <input semantic=\"NORMAL\" source=\"#$normSrcId\" offset=\"1\"/>\n")
            out.write("          <input semantic=\"TEXCOORD\" source=\"#$uvSrcId\" offset=\"2\" set=\"0\"/>\n")
            out.write("          <p>")
            var pFirst = true
            val idxLimit = triCount * 3
            for (i in 0 until idxLimit) {
                val vi = baseVertex + face.indices[i]
                if (!pFirst) out.write(' '.code)
                val s = vi.toString()
                out.write(s)
                out.write(' '.code)
                out.write(s)
                out.write(' '.code)
                out.write(s)
                pFirst = false
            }
            out.write("</p>\n")
            out.write("        </triangles>\n")
            baseVertex += face.positions.size / 3
        }

        out.write("      </mesh>\n")
        out.write("    </geometry>\n")
    }

    private fun writeVisualSceneNodes(
        out: BufferedWriter,
        nodes: List<PrimExportNode>,
        parts: List<PreparedGeometryPartMeta>,
        worldTransforms: List<Pair<Vec3, Quat>>,
        options: ColladaExportOptions,
    ) {
        val primaryRootIndex = parts.first().rootNodeIndex
        val (primaryRootPos, primaryRootRot) = worldTransforms[primaryRootIndex]
        val primaryInvRot = primaryRootRot.inverse()

        if (options.transformMode == TransformMode.LOCAL_HIERARCHY) {
            val partsByRoot = LinkedHashMap<Int, ArrayList<PreparedGeometryPartMeta>>()
            for (part in parts) {
                val group = partsByRoot.getOrPut(part.rootNodeIndex) { ArrayList() }
                val _ = group.add(part)
            }
            val linksetGroupCount = partsByRoot.values.count { it.size > 1 }
            for ((groupRootIdx, groupParts) in partsByRoot) {
                if (groupParts.size > 1) {
                    val rootNode = nodes[groupRootIdx]
                    val (groupRootPos, groupRootRot) = worldTransforms[groupRootIdx]
                    val groupRootInvRot = groupRootRot.inverse()
                    val framePos = if (options.centerLinksetAtRoot) {
                        if (groupRootIdx == primaryRootIndex) {
                            Vec3.ZERO
                        } else {
                            primaryInvRot.rotate(groupRootPos - primaryRootPos)
                        }
                    } else {
                        groupRootPos
                    }
                    val frameRot = if (options.centerLinksetAtRoot) {
                        if (groupRootIdx == primaryRootIndex) {
                            Quat.IDENTITY
                        } else {
                            (primaryInvRot * groupRootRot).normalized()
                        }
                    } else {
                        groupRootRot
                    }
                    val rawFrameId = if (linksetGroupCount == 1) {
                        "linkset_root"
                    } else {
                        val baseRootId = sanitizeXmlId(rootNode.id.ifBlank { "prim_$groupRootIdx" })
                        "linkset_root_${baseRootId}_$groupRootIdx"
                    }
                    val frameId = XmlSupport.escapeXml(rawFrameId, escapeQuotes = true)
                    val frameName = XmlSupport.escapeXml("${rootNode.name}_LinksetRoot", escapeQuotes = true)
                    out.write("      <node id=\"$frameId\" name=\"$frameName\" type=\"NODE\">\n")
                    writeColladaMatrix(out, "        ", framePos, frameRot, Vec3(1f, 1f, 1f))
                    for (part in groupParts) {
                        val isGroupRoot = part.sourceNodeIndex == groupRootIdx
                        val localPos = if (isGroupRoot) Vec3.ZERO else groupRootInvRot.rotate(part.worldPos - groupRootPos)
                        val localRot = if (isGroupRoot) Quat.IDENTITY else (groupRootInvRot * part.worldRot).normalized()
                        writeGeometryNode(out, "        ", part, localPos, localRot, part.scale)
                    }
                    out.write("      </node>\n")
                } else {
                    val part = groupParts[0]
                    val pos = if (options.centerLinksetAtRoot) {
                        if (part.sourceNodeIndex == primaryRootIndex) {
                            Vec3.ZERO
                        } else {
                            primaryInvRot.rotate(part.worldPos - primaryRootPos)
                        }
                    } else {
                        part.worldPos
                    }
                    val rot = if (options.centerLinksetAtRoot) {
                        if (part.sourceNodeIndex == primaryRootIndex) {
                            Quat.IDENTITY
                        } else {
                            (primaryInvRot * part.worldRot).normalized()
                        }
                    } else {
                        part.worldRot
                    }
                    writeGeometryNode(out, "      ", part, pos, rot, part.scale)
                }
            }
        } else {
            for (part in parts) {
                val pos = if (options.centerLinksetAtRoot) {
                    primaryInvRot.rotate(part.worldPos - primaryRootPos)
                } else {
                    part.worldPos
                }
                val rot = if (options.centerLinksetAtRoot) {
                    (primaryInvRot * part.worldRot).normalized()
                } else {
                    part.worldRot
                }
                writeGeometryNode(out, "      ", part, pos, rot, part.scale)
            }
        }
    }

    private fun writeGeometryNode(
        out: BufferedWriter,
        indent: String,
        part: PreparedGeometryPartMeta,
        position: Vec3,
        rotation: Quat,
        scale: Vec3,
    ) {
        val nodeId = XmlSupport.escapeXml(part.nodeId, escapeQuotes = true)
        val nodeName = XmlSupport.escapeXml(part.nodeName, escapeQuotes = true)
        val geomId = XmlSupport.escapeXml(part.geometryId, escapeQuotes = true)
        out.write("$indent<node id=\"$nodeId\" name=\"$nodeName\" type=\"NODE\">\n")
        writeColladaMatrix(out, "$indent  ", position, rotation, scale)
        out.write("$indent  <instance_geometry url=\"#$geomId\">\n")
        out.write("$indent    <bind_material>\n")
        out.write("$indent      <technique_common>\n")
        for (face in part.faces) {
            val matId = XmlSupport.escapeXml(face.materialId, escapeQuotes = true)
            out.write("$indent        <instance_material symbol=\"$matId\" target=\"#$matId\">\n")
            out.write("$indent          <bind_vertex_input semantic=\"UVMap\" input_semantic=\"TEXCOORD\" input_set=\"0\"/>\n")
            out.write("$indent        </instance_material>\n")
        }
        out.write("$indent      </technique_common>\n")
        out.write("$indent    </bind_material>\n")
        out.write("$indent  </instance_geometry>\n")
        out.write("$indent</node>\n")
    }

    /** Write row-major 4x4 COLLADA `<matrix sid="transform">` for `T(pos) * R(rot) * S(scale)`. */
    private fun writeColladaMatrix(
        out: BufferedWriter,
        indent: String,
        position: Vec3,
        rotation: Quat,
        scale: Vec3,
    ) {
        val q = rotation.normalized()
        // composeTrsMatrix writes column-major; transpose to COLLADA row-major order.
        val col = composeTrsMatrix(position, q, scale.x, scale.y, scale.z)
        out.write("$indent<matrix sid=\"transform\">")
        for (row in 0 until 4) {
            for (c in 0 until 4) {
                if (row > 0 || c > 0) out.write(' '.code)
                out.write(fmt(col[c * 4 + row]))
            }
        }
        out.write("</matrix>\n")
    }

    // ---- Geometry preparation, face-limit handling, LOD decimation, and convex hull --------------

    private fun resolvePrimMesh(node: PrimExportNode, detail: Int): PrimMesh = when {
        node.mesh != null -> node.mesh
        node.params != null -> PrimVolume.build(node.params, detail = detail)
        else -> PrimVolume.build(PrimParams(), detail = detail)
    }

    private fun countNonEmptyFaces(mesh: PrimMesh): Int = mesh.faces.count { face ->
        val idxCount = if (face.indices.isNotEmpty()) face.indices.size else face.vertexCount
        face.vertexCount >= 3 && idxCount >= 3
    }

    private fun hasValidTriangle(face: MeshFace): Boolean {
        val vCount = face.vertexCount
        if (vCount < 3) return false
        val rawIdx = face.indices
        if (rawIdx.isEmpty()) return true
        var t = 0
        while (t + 2 < rawIdx.size) {
            val a = rawIdx[t]
            val b = rawIdx[t + 1]
            val c = rawIdx[t + 2]
            if (a in 0 until vCount && b in 0 until vCount && c in 0 until vCount && a != b && b != c && a != c) {
                return true
            }
            t += 3
        }
        return false
    }

    private fun extractValidFaceIndices(mesh: PrimMesh): List<Int> {
        val out = ArrayList<Int>(mesh.faces.size)
        for (face in mesh.faces) {
            if (hasValidTriangle(face)) {
                val _ = out.add(face.faceIndex)
            }
        }
        return out
    }

    private fun partitionFacesForPolicy(
        normalizedFaces: List<MeshFace>,
        policy: FaceLimitPolicy,
    ): List<List<MeshFace>> = when {
        normalizedFaces.size <= MAX_SL_MATERIAL_FACES -> listOf(normalizedFaces)
        policy == FaceLimitPolicy.SPLIT_MESHES -> normalizedFaces.chunked(MAX_SL_MATERIAL_FACES)
        policy == FaceLimitPolicy.REMAP_EXCESS_FACES -> listOf(remapExcessFaces(normalizedFaces))
        else -> listOf(normalizedFaces)
    }

    private fun computeFacesCentroid(faces: List<MeshFace>): FloatArray? {
        var sumX = 0f
        var sumY = 0f
        var sumZ = 0f
        var totalVerts = 0
        for (f in faces) {
            val n = f.vertexCount
            for (v in 0 until n) {
                val px = f.positions[v * 3]
                val py = f.positions[v * 3 + 1]
                val pz = f.positions[v * 3 + 2]
                if (px.isFinite() && py.isFinite() && pz.isFinite()) {
                    sumX += px
                    sumY += py
                    sumZ += pz
                    totalVerts++
                }
            }
        }
        return if (totalVerts > 0) {
            floatArrayOf(sumX / totalVerts, sumY / totalVerts, sumZ / totalVerts)
        } else {
            null
        }
    }

    /**
     * Normalize [PrimMesh] faces (handling both indexed [PrimVolume.build] buffers and
     * non-indexed/triangulated [PrimMesh.triangulated] buffers), sanitize non-finite floats,
     * and guarantee valid unit normals aligned with triangle winding.
     */
    private fun extractNormalizedFaces(mesh: PrimMesh): List<MeshFace> {
        val out = ArrayList<MeshFace>(mesh.faces.size)
        for (face in mesh.faces) {
            val vCount = face.vertexCount
            if (vCount < 3) continue
            val rawIdx = if (face.indices.isNotEmpty()) face.indices else IntArray(vCount) { it }
            val validIdx = ArrayList<Int>(rawIdx.size)
            var t = 0
            while (t + 2 < rawIdx.size) {
                val a = rawIdx[t]
                val b = rawIdx[t + 1]
                val c = rawIdx[t + 2]
                if (a in 0 until vCount && b in 0 until vCount && c in 0 until vCount && a != b && b != c && a != c) {
                    validIdx += a
                    validIdx += b
                    validIdx += c
                }
                t += 3
            }
            if (validIdx.size < 3) continue

            val indices = validIdx.toIntArray()
            val positions = FloatArray(vCount * 3) { i -> sanitizeFloat(face.positions.getOrElse(i) { 0f }) }
            val uvs = FloatArray(vCount * 2) { i -> sanitizeFloat(face.uvs.getOrElse(i) { 0f }) }
            val normals = sanitizeOrComputeNormals(positions, face.normals, indices, vCount)
            out += MeshFace(
                faceIndex = face.faceIndex,
                positions = positions,
                normals = normals,
                uvs = uvs,
                indices = indices,
            )
        }
        return out
    }

    private fun applyFaceAppearanceUvTransforms(
        faces: List<MeshFace>,
        textures: TextureEntry?,
    ): List<MeshFace> {
        if (textures == null || faces.isEmpty()) return faces
        var anyChanged = false
        val out = ArrayList<MeshFace>(faces.size)
        val tmpUv = FloatArray(2)
        for (face in faces) {
            val appearance = textures.face(face.faceIndex)
            val repeatU = if (appearance.repeatU.isFinite()) appearance.repeatU else 1f
            val repeatV = if (appearance.repeatV.isFinite()) appearance.repeatV else 1f
            val offsetU = if (appearance.offsetU.isFinite()) appearance.offsetU else 0f
            val offsetV = if (appearance.offsetV.isFinite()) appearance.offsetV else 0f
            val rotation = if (appearance.rotation.isFinite()) appearance.rotation else 0f
            if (repeatU == 1f && repeatV == 1f && offsetU == 0f && offsetV == 0f && rotation == 0f) {
                val _ = out.add(face)
                continue
            }
            val vCount = face.vertexCount
            val transformedUvs = FloatArray(vCount * 2)
            for (v in 0 until vCount) {
                val u = sanitizeFloat(face.uvs.getOrElse(v * 2) { 0f })
                val w = sanitizeFloat(face.uvs.getOrElse(v * 2 + 1) { 0f })
                PlanarUvProjector.applyTextureEntryTransform(
                    u = u,
                    v = w,
                    repeatU = repeatU,
                    repeatV = repeatV,
                    offsetU = offsetU,
                    offsetV = offsetV,
                    rotation = rotation,
                    outUv = tmpUv,
                )
                transformedUvs[v * 2] = sanitizeFloat(tmpUv[0])
                transformedUvs[v * 2 + 1] = sanitizeFloat(tmpUv[1])
            }
            anyChanged = true
            val _ = out.add(
                MeshFace(
                    faceIndex = face.faceIndex,
                    positions = face.positions,
                    normals = face.normals,
                    uvs = transformedUvs,
                    indices = face.indices,
                    skinJoints = face.skinJoints,
                    skinWeights = face.skinWeights,
                ),
            )
        }
        return if (anyChanged) out else faces
    }

    /**
     * Bake the base-color KHR transform after the texture-entry transform, matching
     * materials/include/pbr_lit_helpers.glsl::khrUv. COLLADA has one diffuse UV source.
     */
    private fun applyPbrBaseColorUvTransforms(
        faces: List<MeshFace>,
        pbrFaces: Map<Int, ResolvedPbr>,
    ): List<MeshFace> {
        if (pbrFaces.isEmpty()) return faces
        return faces.map { face ->
            val pbr = pbrFaces[face.faceIndex] ?: return@map face
            if (TextureSlot.BASE_COLOR !in pbr.textures) return@map face
            val transform = pbr.transforms[TextureSlot.BASE_COLOR] ?: return@map face
            if (transform == TextureTransform()) return@map face
            val scaleU = transform.scaleU.takeIf { it.isFinite() } ?: 1f
            val scaleV = transform.scaleV.takeIf { it.isFinite() } ?: 1f
            val offsetU = transform.offsetU.takeIf { it.isFinite() } ?: 0f
            val offsetV = transform.offsetV.takeIf { it.isFinite() } ?: 0f
            val rotation = transform.rotation.takeIf { it.isFinite() } ?: 0f
            val cs = kotlin.math.cos(rotation)
            val sn = kotlin.math.sin(rotation)
            val uvs = FloatArray(face.vertexCount * 2)
            for (v in 0 until face.vertexCount) {
                val u = face.uvs[v * 2] * scaleU
                val w = face.uvs[v * 2 + 1] * scaleV
                uvs[v * 2] = sanitizeFloat(u * cs + w * sn + offsetU)
                uvs[v * 2 + 1] = sanitizeFloat(-u * sn + w * cs + offsetV)
            }
            MeshFace(
                faceIndex = face.faceIndex,
                positions = face.positions,
                normals = face.normals,
                uvs = uvs,
                indices = face.indices,
                skinJoints = face.skinJoints,
                skinWeights = face.skinWeights,
            )
        }
    }

    private fun sanitizeOrComputeNormals(
        positions: FloatArray,
        rawNormals: FloatArray,
        indices: IntArray,
        vCount: Int,
    ): FloatArray {
        var needsRecompute = rawNormals.size < vCount * 3
        val normals = FloatArray(vCount * 3)
        if (!needsRecompute) {
            for (v in 0 until vCount) {
                val nx = rawNormals[v * 3]
                val ny = rawNormals[v * 3 + 1]
                val nz = rawNormals[v * 3 + 2]
                if (!nx.isFinite() || !ny.isFinite() || !nz.isFinite()) {
                    needsRecompute = true
                    break
                }
                val len = sqrt(nx * nx + ny * ny + nz * nz)
                if (len < 1e-5f) {
                    needsRecompute = true
                    break
                }
                normals[v * 3] = nx / len
                normals[v * 3 + 1] = ny / len
                normals[v * 3 + 2] = nz / len
            }
        }
        if (needsRecompute) {
            return computeSmoothNormals(positions, indices, fallback = Vec3(0f, 0f, 1f))
        }
        return normals
    }

    /** Merge faces at indices >= 7 into a single face at slot 7 so the prim fits within 8 SL faces. */
    private fun remapExcessFaces(faces: List<MeshFace>): List<MeshFace> {
        val kept = ArrayList<MeshFace>(MAX_SL_MATERIAL_FACES)
        for (i in 0 until MAX_SL_MATERIAL_FACES - 1) {
            kept += faces[i]
        }
        val tail = faces.subList(MAX_SL_MATERIAL_FACES - 1, faces.size)
        val totalVerts = tail.sumOf { it.vertexCount }
        val totalIdx = tail.sumOf { it.indices.size }
        val mergedPos = FloatArray(totalVerts * 3)
        val mergedNorm = FloatArray(totalVerts * 3)
        val mergedUv = FloatArray(totalVerts * 2)
        val mergedIdx = IntArray(totalIdx)

        var vOffset = 0
        var iOffset = 0
        for (f in tail) {
            val vc = f.vertexCount
            f.positions.copyInto(mergedPos, destinationOffset = vOffset * 3, startIndex = 0, endIndex = vc * 3)
            f.normals.copyInto(mergedNorm, destinationOffset = vOffset * 3, startIndex = 0, endIndex = vc * 3)
            f.uvs.copyInto(mergedUv, destinationOffset = vOffset * 2, startIndex = 0, endIndex = vc * 2)
            for (k in f.indices.indices) {
                mergedIdx[iOffset + k] = f.indices[k] + vOffset
            }
            vOffset += vc
            iOffset += f.indices.size
        }

        kept += MeshFace(
            faceIndex = tail.first().faceIndex,
            positions = mergedPos,
            normals = mergedNorm,
            uvs = mergedUv,
            indices = mergedIdx,
        )
        return kept
    }

    private data class BuiltLodMesh(
        val mesh: PrimMesh,
        val wasDecimated: Boolean,
    )

    private fun buildLowerLodMeshForNode(
        nodeIndex: Int,
        node: PrimExportNode,
        prevMesh: PrimMesh?,
        prevDetail: Int,
        prevTris: Int,
        prevFaces: Int,
        detail: Int,
        targetRatio: Float,
        gridCells: Int,
        tierMeshProvider: (Int, PrimExportNode, Int) -> PrimMesh,
        hasCustomMeshResolver: Boolean,
    ): BuiltLodMesh {
        val fromParams = !hasCustomMeshResolver && node.mesh == null && node.params != null
        val candidate = when {
            hasCustomMeshResolver -> tierMeshProvider(nodeIndex, node, detail)

            fromParams -> PrimVolume.build(requireNotNull(node.params), detail = detail)

            else -> {
                val higher = prevMesh ?: tierMeshProvider(nodeIndex, node, prevDetail)
                decimatePrimMesh(higher, targetRatio = targetRatio, gridCells = gridCells)
            }
        }
        val candidateTris = totalTriangles(candidate)
        return if (candidateTris < prevTris) {
            BuiltLodMesh(mesh = candidate, wasDecimated = !fromParams && !hasCustomMeshResolver)
        } else if (prevTris > prevFaces * 2) {
            val higher = prevMesh ?: tierMeshProvider(nodeIndex, node, prevDetail)
            val decimated = decimatePrimMesh(higher, targetRatio = targetRatio, gridCells = gridCells)
            if (totalTriangles(decimated) <= prevTris) {
                BuiltLodMesh(mesh = decimated, wasDecimated = true)
            } else {
                BuiltLodMesh(mesh = candidate, wasDecimated = !fromParams && !hasCustomMeshResolver)
            }
        } else {
            BuiltLodMesh(mesh = candidate, wasDecimated = !fromParams && !hasCustomMeshResolver)
        }
    }

    private fun decimatePrimMesh(mesh: PrimMesh, targetRatio: Float, gridCells: Int): PrimMesh {
        val outFaces = mesh.faces.map { face ->
            val sub = MeshUploadEncoder.SubmeshInput(
                name = "face_${face.faceIndex}",
                positions = face.positions,
                normals = face.normals,
                uvs = face.uvs,
                indices = face.indices,
            )
            val dec = MeshUploadEncoder.decimateSubmesh(sub, targetRatio = targetRatio, gridCells = gridCells)
            val cleanNormals = computeSmoothNormals(dec.positions, dec.indices, fallback = Vec3(0f, 0f, 1f))
            MeshFace(
                faceIndex = face.faceIndex,
                positions = dec.positions,
                normals = cleanNormals,
                uvs = dec.uvs,
                indices = dec.indices,
            )
        }
        return PrimMesh(outFaces)
    }

    private fun totalTriangles(mesh: PrimMesh): Int = mesh.faces.sumOf { face ->
        val count = if (face.indices.isNotEmpty()) face.indices.size else face.vertexCount
        count / 3
    }

    // ---- 3D Convex Hull Triangulation for Physics COLLADA ---------------------------------------

    private data class HullTri(val a: Int, val b: Int, val c: Int, val nx: Float, val ny: Float, val nz: Float)

    private fun buildPhysicsHullPrimMesh(sourceMesh: PrimMesh, primName: String): PrimMesh {
        val submeshes = sourceMesh.faces.mapIndexed { idx, face ->
            MeshUploadEncoder.SubmeshInput(
                name = "${primName}_$idx",
                positions = face.positions,
                normals = face.normals,
                uvs = face.uvs,
                indices = face.indices,
            )
        }
        val hull = MeshUploadEncoder.computePhysicsConvexHull(submeshes)
        val pts = deduplicatePoints(hull.vertices)
        val triFace = triangulateConvexHull(pts) ?: buildBoxHullFace(hull.min, hull.max)
        return PrimMesh(listOf(triFace))
    }

    private fun deduplicatePoints(raw: List<FloatArray>, eps: Float = 1e-4f): List<FloatArray> {
        val out = ArrayList<FloatArray>(raw.size)
        val epsSq = eps * eps
        for (p in raw) {
            if (!p[0].isFinite() || !p[1].isFinite() || !p[2].isFinite()) continue
            val dup = out.any { q ->
                val dx = p[0] - q[0]
                val dy = p[1] - q[1]
                val dz = p[2] - q[2]
                dx * dx + dy * dy + dz * dz <= epsSq
            }
            if (!dup) out += p
        }
        return out
    }

    /**
     * Pure-Kotlin incremental 3D convex hull triangulation over the <=26 extremal points returned
     * by [MeshUploadEncoder.computePhysicsConvexHull]. Returns null if the point set is coplanar
     * or degenerate, triggering the AABB box fallback.
     */
    private fun triangulateConvexHull(pts: List<FloatArray>): MeshFace? {
        if (pts.size < 4) return null

        // 1. Pick p0 (min X) and p1 (farthest from p0).
        var i0 = 0
        for (i in 1 until pts.size) {
            if (pts[i][0] < pts[i0][0]) i0 = i
        }
        var i1 = -1
        var bestDistSq = 0f
        for (i in pts.indices) {
            if (i == i0) continue
            val d2 = distSq(pts[i0], pts[i])
            if (d2 > bestDistSq) {
                bestDistSq = d2
                i1 = i
            }
        }
        if (i1 < 0 || bestDistSq < 1e-10f) return null

        // 2. Pick p2 maximizing area with (p0, p1).
        var i2 = -1
        var bestAreaSq = 0f
        val e01x = pts[i1][0] - pts[i0][0]
        val e01y = pts[i1][1] - pts[i0][1]
        val e01z = pts[i1][2] - pts[i0][2]
        for (i in pts.indices) {
            if (i == i0 || i == i1) continue
            val ex = pts[i][0] - pts[i0][0]
            val ey = pts[i][1] - pts[i0][1]
            val ez = pts[i][2] - pts[i0][2]
            val cx = e01y * ez - e01z * ey
            val cy = e01z * ex - e01x * ez
            val cz = e01x * ey - e01y * ex
            val areaSq = cx * cx + cy * cy + cz * cz
            if (areaSq > bestAreaSq) {
                bestAreaSq = areaSq
                i2 = i
            }
        }
        if (i2 < 0 || bestAreaSq < 1e-10f) return null

        // 3. Pick p3 maximizing distance to plane (p0, p1, p2).
        val p0 = pts[i0]
        val p1 = pts[i1]
        val p2 = pts[i2]
        val baseN = crossUnit(p0, p1, p2) ?: return null
        var i3 = -1
        var bestPlaneDist = 0f
        for (i in pts.indices) {
            if (i == i0 || i == i1 || i == i2) continue
            val d = abs(
                (pts[i][0] - p0[0]) * baseN[0] +
                    (pts[i][1] - p0[1]) * baseN[1] +
                    (pts[i][2] - p0[2]) * baseN[2],
            )
            if (d > bestPlaneDist) {
                bestPlaneDist = d
                i3 = i
            }
        }
        if (i3 < 0 || bestPlaneDist < 1e-5f) return null

        val p3 = pts[i3]
        val centroid = floatArrayOf(
            (p0[0] + p1[0] + p2[0] + p3[0]) * 0.25f,
            (p0[1] + p1[1] + p2[1] + p3[1]) * 0.25f,
            (p0[2] + p1[2] + p2[2] + p3[2]) * 0.25f,
        )

        val faces = ArrayList<HullTri>()
        fun addOriented(a: Int, b: Int, c: Int) {
            val n = crossUnit(pts[a], pts[b], pts[c]) ?: return
            val dot = (pts[a][0] - centroid[0]) * n[0] +
                (pts[a][1] - centroid[1]) * n[1] +
                (pts[a][2] - centroid[2]) * n[2]
            if (dot >= 0f) {
                faces += HullTri(a, b, c, n[0], n[1], n[2])
            } else {
                faces += HullTri(a, c, b, -n[0], -n[1], -n[2])
            }
        }
        addOriented(i0, i1, i2)
        addOriented(i0, i1, i3)
        addOriented(i1, i2, i3)
        addOriented(i2, i0, i3)
        if (faces.size < 4) return null

        // 4. Incrementally add remaining points.
        for (idx in pts.indices) {
            if (idx == i0 || idx == i1 || idx == i2 || idx == i3) continue
            val p = pts[idx]
            val visible = ArrayList<HullTri>()
            for (f in faces) {
                val va = pts[f.a]
                val dist = (p[0] - va[0]) * f.nx + (p[1] - va[1]) * f.ny + (p[2] - va[2]) * f.nz
                if (dist > 1e-5f) {
                    visible += f
                }
            }
            if (visible.isEmpty()) continue

            val directedEdges = HashSet<Long>(visible.size * 3)
            for (f in visible) {
                val _ = directedEdges.add(edgeKey(f.a, f.b))
                val _ = directedEdges.add(edgeKey(f.b, f.c))
                val _ = directedEdges.add(edgeKey(f.c, f.a))
            }
            val horizon = ArrayList<Pair<Int, Int>>()
            for (f in visible) {
                if (edgeKey(f.b, f.a) !in directedEdges) horizon += f.a to f.b
                if (edgeKey(f.c, f.b) !in directedEdges) horizon += f.b to f.c
                if (edgeKey(f.a, f.c) !in directedEdges) horizon += f.c to f.a
            }
            val _ = faces.removeAll(visible.toSet())
            for ((u, v) in horizon) {
                addOriented(u, v, idx)
            }
        }

        if (faces.size < 4) return null

        // Emit flat-shaded outward-facing triangles so every vertex normal matches its face normal.
        val vertCount = faces.size * 3
        val pos = FloatArray(vertCount * 3)
        val norm = FloatArray(vertCount * 3)
        val uvs = FloatArray(vertCount * 2)
        val indices = IntArray(vertCount) { it }
        for ((fIdx, f) in faces.withIndex()) {
            val baseV = fIdx * 3
            val corners = intArrayOf(f.a, f.b, f.c)
            for (k in 0..2) {
                val vi = baseV + k
                val pt = pts[corners[k]]
                pos[vi * 3] = pt[0]
                pos[vi * 3 + 1] = pt[1]
                pos[vi * 3 + 2] = pt[2]
                norm[vi * 3] = f.nx
                norm[vi * 3 + 1] = f.ny
                norm[vi * 3 + 2] = f.nz
                uvs[vi * 2] = if (k == 1) 1f else 0f
                uvs[vi * 2 + 1] = if (k == 2) 1f else 0f
            }
        }
        return MeshFace(
            faceIndex = 0,
            positions = pos,
            normals = norm,
            uvs = uvs,
            indices = indices,
        )
    }

    private fun buildBoxHullFace(min: FloatArray, max: FloatArray): MeshFace {
        val x0 = min[0]
        val y0 = min[1]
        val z0 = min[2]
        val x1 = max(max[0], x0 + 1e-4f)
        val y1 = max(max[1], y0 + 1e-4f)
        val z1 = max(max[2], z0 + 1e-4f)
        val corners = arrayOf(
            floatArrayOf(x0, y0, z0),
            floatArrayOf(x1, y0, z0),
            floatArrayOf(x1, y1, z0),
            floatArrayOf(x0, y1, z0),
            floatArrayOf(x0, y0, z1),
            floatArrayOf(x1, y0, z1),
            floatArrayOf(x1, y1, z1),
            floatArrayOf(x0, y1, z1),
        )
        // 6 outward-facing quads (12 triangles), right-handed CCW.
        val quads = arrayOf(
            intArrayOf(4, 5, 6, 7), // +Z
            intArrayOf(0, 3, 2, 1), // -Z
            intArrayOf(1, 2, 6, 5), // +X
            intArrayOf(0, 4, 7, 3), // -X
            intArrayOf(3, 7, 6, 2), // +Y
            intArrayOf(0, 1, 5, 4), // -Y
        )
        val pos = FloatArray(12 * 3 * 3)
        val norm = FloatArray(12 * 3 * 3)
        val uvs = FloatArray(12 * 3 * 2)
        val indices = IntArray(12 * 3) { it }
        var vi = 0
        for (q in quads) {
            val n = crossUnit(corners[q[0]], corners[q[1]], corners[q[2]]) ?: floatArrayOf(0f, 0f, 1f)
            val tris = arrayOf(intArrayOf(q[0], q[1], q[2]), intArrayOf(q[0], q[2], q[3]))
            for (tri in tris) {
                for (k in 0..2) {
                    val p = corners[tri[k]]
                    pos[vi * 3] = p[0]
                    pos[vi * 3 + 1] = p[1]
                    pos[vi * 3 + 2] = p[2]
                    norm[vi * 3] = n[0]
                    norm[vi * 3 + 1] = n[1]
                    norm[vi * 3 + 2] = n[2]
                    uvs[vi * 2] = if (k == 1) 1f else 0f
                    uvs[vi * 2 + 1] = if (k == 2) 1f else 0f
                    vi++
                }
            }
        }
        return MeshFace(0, pos, norm, uvs, indices)
    }

    private fun edgeKey(u: Int, v: Int): Long = (u.toLong() shl 32) or (v.toLong() and 0xFFFFFFFFL)

    private fun distSq(a: FloatArray, b: FloatArray): Float {
        val dx = b[0] - a[0]
        val dy = b[1] - a[1]
        val dz = b[2] - a[2]
        return dx * dx + dy * dy + dz * dz
    }

    private fun crossUnit(a: FloatArray, b: FloatArray, c: FloatArray): FloatArray? {
        val ux = b[0] - a[0]
        val uy = b[1] - a[1]
        val uz = b[2] - a[2]
        val vx = c[0] - a[0]
        val vy = c[1] - a[1]
        val vz = c[2] - a[2]
        val nx = uy * vz - uz * vy
        val ny = uz * vx - ux * vz
        val nz = ux * vy - uy * vx
        val len = sqrt(nx * nx + ny * ny + nz * nz)
        if (len < 1e-8f || !len.isFinite()) return null
        return floatArrayOf(nx / len, ny / len, nz / len)
    }

    // ---- Linkset transform composition -----------------------------------------------------------

    private fun computeWorldTransforms(nodes: List<PrimExportNode>): List<Pair<Vec3, Quat>> {
        val byLocalId = HashMap<Long, PrimExportNode>(nodes.size)
        for (n in nodes) {
            if (n.localId != 0L) byLocalId[n.localId] = n
        }
        return nodes.map { node ->
            var pos = node.position
            var rot = node.rotation.normalized()
            var cur = node
            var depth = 0
            while (cur.parentId != 0L && depth < 8) {
                val parent = byLocalId[cur.parentId] ?: break
                val pRot = parent.rotation.normalized()
                pos = parent.position + pRot.rotate(pos)
                rot = (pRot * rot).normalized()
                cur = parent
                depth++
            }
            pos to rot
        }
    }

    private fun resolveRootNodeIndices(nodes: List<PrimExportNode>): IntArray {
        val indexByLocalId = HashMap<Long, Int>(nodes.size)
        for ((idx, n) in nodes.withIndex()) {
            if (n.localId != 0L) {
                indexByLocalId[n.localId] = idx
            }
        }
        return IntArray(nodes.size) { nodeIdx ->
            var curIdx = nodeIdx
            var depth = 0
            while (depth < 8) {
                val parentId = nodes[curIdx].parentId
                if (parentId == 0L) break
                val parentIdx = indexByLocalId[parentId] ?: break
                if (parentIdx == curIdx) break
                curIdx = parentIdx
                depth++
            }
            curIdx
        }
    }

    // ---- Formatting & ID helpers -----------------------------------------------------------------

    private fun lodLabelForDetail(detail: Int): String {
        val idx = MeshLod.PRIM_DETAIL_STEPS.indexOf(detail)
        return if (idx in MeshLod.LOD_NAMES.indices) MeshLod.LOD_NAMES[idx] else "high_lod"
    }

    private fun sanitizeFloat(v: Float): Float = if (v.isFinite()) (if (v == 0f) 0f else v) else 0f

    private fun fmt(v: Float): String {
        val clean = sanitizeFloat(v)
        val formatted = String.format(Locale.US, "%.6f", clean)
        // Trim trailing zeros while preserving clean decimals.
        var end = formatted.length
        if ('.' in formatted) {
            while (end > 1 && formatted[end - 1] == '0') end--
            if (end > 1 && formatted[end - 1] == '.') end--
        }
        val trimmed = formatted.substring(0, end)
        return if (trimmed == "-0") "0" else trimmed
    }

    private fun sanitizeXmlId(raw: String): String {
        val sb = StringBuilder(raw.length + 2)
        for ((i, ch) in raw.withIndex()) {
            val valid = ch in 'a'..'z' || ch in 'A'..'Z' || ch == '_' ||
                (i > 0 && (ch in '0'..'9' || ch == '-' || ch == '.'))
            val _ = sb.append(if (valid) ch else '_')
        }
        val res = sb.toString()
        return if (res.isEmpty() || res[0] in '0'..'9' || res[0] == '-' || res[0] == '.') {
            "id_$res"
        } else {
            res
        }
    }
}
