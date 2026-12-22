package app.linkpoint.core.scene

import app.linkpoint.core.diagnostics.MeshAssetDiagnosticReport
import app.linkpoint.core.diagnostics.MeshAssetDiagnostics
import app.linkpoint.core.diagnostics.MeshAssetSourceKind
import app.linkpoint.core.util.XmlSupport
import java.io.BufferedWriter
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStreamWriter
import java.io.Writer
import java.util.Locale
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
    ) {
        companion object {
            fun fromSimObject(
                obj: SimObject,
                mesh: PrimMesh? = null,
                name: String = "Prim_${obj.localId}",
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
            )

            fun fromPrimMesh(
                mesh: PrimMesh,
                name: String = "Prim",
                textures: TextureEntry? = null,
                position: Vec3 = Vec3.ZERO,
                rotation: Quat = Quat.IDENTITY,
                scale: Vec3 = Vec3(1f, 1f, 1f),
                id: String = "prim_0",
            ): PrimExportNode = PrimExportNode(
                id = id,
                name = name,
                mesh = mesh,
                params = null,
                textures = textures,
                position = position,
                rotation = rotation,
                scale = scale,
            )
        }
    }

    data class ColladaExportOptions(
        val faceLimitPolicy: FaceLimitPolicy = FaceLimitPolicy.FAIL,
        val transformMode: TransformMode = TransformMode.LOCAL_HIERARCHY,
        val centerLinksetAtRoot: Boolean = false,
        val detail: Int = MeshLod.primDetailForTier(3),
        val validateOutput: Boolean = true,
        val authoringTool: String = "Linkpoint PrimToColladaExporter",
        val assetName: String = "LinkpointPrim",
        val timestampIso: String = "2026-01-01T00:00:00Z",
    )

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

    private data class PreparedFace(
        val faceIndex: Int,
        val materialId: String,
        val materialName: String,
        val effectId: String,
        val appearance: FaceAppearance,
        val positions: FloatArray,
        val normals: FloatArray,
        val uvs: FloatArray,
        val indices: IntArray,
    )

    private data class PreparedGeometryPart(
        val geometryId: String,
        val geometryName: String,
        val nodeId: String,
        val nodeName: String,
        val sourceNodeIndex: Int,
        val faces: List<PreparedFace>,
        val scale: Vec3,
        val worldPos: Vec3,
        val worldRot: Quat,
        val isRoot: Boolean,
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
    ): ColladaExportResult {
        require(objects.isNotEmpty()) { "Linkset contains no objects to export" }
        val nodes = objects.mapIndexed { idx, obj ->
            PrimExportNode.fromSimObject(
                obj = obj,
                mesh = meshResolver(obj, options.detail),
                name = "Prim_${obj.localId.takeIf { it != 0L } ?: idx}",
            )
        }
        return exportNodes(nodes, options)
    }

    /** Stream a [SimObject] linkset directly to [writer] without building an XML DOM in memory. */
    fun exportLinksetToWriter(
        objects: List<SimObject>,
        writer: Writer,
        options: ColladaExportOptions = ColladaExportOptions(),
        meshResolver: (SimObject, Int) -> PrimMesh = { obj, detail -> PrimVolume.build(obj.params, detail) },
    ): ColladaExportSummary {
        require(objects.isNotEmpty()) { "Linkset contains no objects to export" }
        val nodes = objects.mapIndexed { idx, obj ->
            PrimExportNode.fromSimObject(
                obj = obj,
                mesh = meshResolver(obj, options.detail),
                name = "Prim_${obj.localId.takeIf { it != 0L } ?: idx}",
            )
        }
        return exportToWriter(nodes, writer, options)
    }

    /** Export arbitrary [PrimExportNode] assemblies to a COLLADA 1.4.1 byte array. */
    fun exportNodes(
        nodes: List<PrimExportNode>,
        options: ColladaExportOptions = ColladaExportOptions(),
    ): ColladaExportResult {
        val baos = ByteArrayOutputStream()
        val summary = OutputStreamWriter(baos, Charsets.UTF_8).use { writer ->
            exportToWriter(nodes, writer, options)
        }
        val bytes = baos.toByteArray()
        val finalSummary = if (options.validateOutput) {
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
     * peak memory bounded for large multi-prim linksets.
     */
    fun exportToFile(
        nodes: List<PrimExportNode>,
        outputFile: File,
        options: ColladaExportOptions = ColladaExportOptions(),
    ): ColladaExportSummary {
        outputFile.parentFile?.mkdirs()
        val summary = outputFile.bufferedWriter(Charsets.UTF_8).use { writer ->
            exportToWriter(nodes, writer, options)
        }
        return if (options.validateOutput) {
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
     */
    fun exportToWriter(
        nodes: List<PrimExportNode>,
        writer: Writer,
        options: ColladaExportOptions = ColladaExportOptions(),
    ): ColladaExportSummary {
        require(nodes.isNotEmpty()) { "At least one prim node is required for COLLADA export" }

        val warnings = ArrayList<String>()
        val worldTransforms = computeWorldTransforms(nodes)
        val rootIndex = findRootNodeIndex(nodes)

        // Prepare lightweight geometry/material plans per prim, enforcing the 8-face SL limit.
        val parts = ArrayList<PreparedGeometryPart>()
        var totalVertices = 0
        var totalTriangles = 0
        var totalFaces = 0

        for ((nodeIdx, node) in nodes.withIndex()) {
            val rawMesh = resolvePrimMesh(node, options.detail)
            val normalizedFaces = extractNormalizedFaces(rawMesh)
            if (normalizedFaces.isEmpty()) continue

            val (worldPos, worldRot) = worldTransforms[nodeIdx]
            val isRoot = nodeIdx == rootIndex
            val baseId = sanitizeXmlId(node.id.ifBlank { "prim_$nodeIdx" }) + "_$nodeIdx"

            val faceGroups: List<Pair<String, List<MeshFace>>> = when {
                normalizedFaces.size <= MAX_SL_MATERIAL_FACES -> {
                    listOf("" to normalizedFaces)
                }

                options.faceLimitPolicy == FaceLimitPolicy.FAIL -> {
                    throw FaceLimitExceededException(
                        primName = node.name,
                        faceCount = normalizedFaces.size,
                    )
                }

                options.faceLimitPolicy == FaceLimitPolicy.SPLIT_MESHES -> {
                    val chunks = normalizedFaces.chunked(MAX_SL_MATERIAL_FACES)
                    warnings += "Prim '${node.name}' had ${normalizedFaces.size} faces (>${MAX_SL_MATERIAL_FACES}); " +
                        "split into ${chunks.size} meshes."
                    chunks.mapIndexed { chunkIdx, chunk -> "_part$chunkIdx" to chunk }
                }

                else -> {
                    warnings += "Prim '${node.name}' had ${normalizedFaces.size} faces (>${MAX_SL_MATERIAL_FACES}); " +
                        "remapped excess faces into material slot ${MAX_SL_MATERIAL_FACES - 1}."
                    listOf("" to remapExcessFaces(normalizedFaces))
                }
            }

            for ((suffix, groupFaces) in faceGroups) {
                val geomId = "${baseId}$suffix-mesh"
                val geomName = if (suffix.isEmpty()) node.name else "${node.name}$suffix"
                val nodeId = "${baseId}$suffix-node"
                val preparedFaces = ArrayList<PreparedFace>(groupFaces.size)

                for ((slotIdx, face) in groupFaces.withIndex()) {
                    val appearance = node.textures?.face(face.faceIndex) ?: DEFAULT_APPEARANCE
                    val matId = "mat_${baseId}${suffix}_f$slotIdx"
                    val effId = "eff_${baseId}${suffix}_f$slotIdx"
                    val matName = "${geomName}_Face_${face.faceIndex}"
                    preparedFaces += PreparedFace(
                        faceIndex = face.faceIndex,
                        materialId = matId,
                        materialName = matName,
                        effectId = effId,
                        appearance = appearance,
                        positions = face.positions,
                        normals = face.normals,
                        uvs = face.uvs,
                        indices = face.indices,
                    )
                    totalVertices += face.vertexCount
                    totalTriangles += face.indices.size / 3
                    totalFaces++
                }

                parts += PreparedGeometryPart(
                    geometryId = geomId,
                    geometryName = geomName,
                    nodeId = nodeId,
                    nodeName = geomName,
                    sourceNodeIndex = nodeIdx,
                    faces = preparedFaces,
                    scale = node.scale,
                    worldPos = worldPos,
                    worldRot = worldRot,
                    isRoot = isRoot,
                )
            }
        }

        require(parts.isNotEmpty()) { "Exported prims contain no triangle geometry" }

        val out = if (writer is BufferedWriter) writer else BufferedWriter(writer, 16 * 1024)
        streamColladaDocument(out, parts, worldTransforms[rootIndex], nodes[rootIndex].name, options)
        out.flush()

        return ColladaExportSummary(
            geometryCount = parts.size,
            materialCount = totalFaces,
            faceCount = totalFaces,
            vertexCount = totalVertices,
            triangleCount = totalTriangles,
            warnings = warnings,
            validation = null,
        )
    }

    /**
     * Generate all 4 Second Life LOD `.dae` variants (`high_lod`, `medium_lod`, `low_lod`,
     * `lowest_lod`) using [MeshLod.PRIM_DETAIL_STEPS] and [MeshUploadEncoder.decimateSubmesh],
     * plus a watertight convex-hull physics `.dae` using [MeshUploadEncoder.computePhysicsConvexHull].
     */
    fun exportLodPackage(
        nodes: List<PrimExportNode>,
        options: ColladaExportOptions = ColladaExportOptions(),
    ): ColladaLodPackage {
        require(nodes.isNotEmpty()) { "At least one prim node is required for LOD package export" }

        // Tier 3 = high_lod (24), 2 = medium_lod (16), 1 = low_lod (10), 0 = lowest_lod (6).
        val highMeshes = nodes.map { resolvePrimMesh(it, MeshLod.primDetailForTier(3)) }
        val medMeshes = buildLowerLodMeshes(
            nodes = nodes,
            higherMeshes = highMeshes,
            detailTier = 2,
            targetRatio = 0.50f,
            gridCells = 24,
        )
        val lowMeshes = buildLowerLodMeshes(
            nodes = nodes,
            higherMeshes = medMeshes,
            detailTier = 1,
            targetRatio = 0.50f,
            gridCells = 12,
        )
        val lowestMeshes = buildLowerLodMeshes(
            nodes = nodes,
            higherMeshes = lowMeshes,
            detailTier = 0,
            targetRatio = 0.40f,
            gridCells = 6,
        )

        val highNodes = nodes.mapIndexed { i, n -> n.copy(mesh = highMeshes[i], params = null) }
        val medNodes = nodes.mapIndexed { i, n -> n.copy(mesh = medMeshes[i], params = null) }
        val lowNodes = nodes.mapIndexed { i, n -> n.copy(mesh = lowMeshes[i], params = null) }
        val lowestNodes = nodes.mapIndexed { i, n -> n.copy(mesh = lowestMeshes[i], params = null) }

        val highRes = exportNodes(highNodes, options.copy(detail = MeshLod.primDetailForTier(3)))
        val medRes = exportNodes(medNodes, options.copy(detail = MeshLod.primDetailForTier(2)))
        val lowRes = exportNodes(lowNodes, options.copy(detail = MeshLod.primDetailForTier(1)))
        val lowestRes = exportNodes(lowestNodes, options.copy(detail = MeshLod.primDetailForTier(0)))

        val physicsNodes = nodes.mapIndexed { i, n ->
            val hullMesh = buildPhysicsHullPrimMesh(highMeshes[i], n.name)
            n.copy(
                id = "${n.id}_phys",
                name = "${n.name}_physics",
                mesh = hullMesh,
                params = null,
                textures = null,
            )
        }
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
    ): ColladaLodPackage {
        require(objects.isNotEmpty()) { "Linkset contains no objects to export" }
        val nodes = objects.mapIndexed { idx, obj ->
            PrimExportNode.fromSimObject(
                obj = obj,
                mesh = null,
                name = "Prim_${obj.localId.takeIf { it != 0L } ?: idx}",
            )
        }
        return exportLodPackage(nodes, options)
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
            parsedPrimitiveCount = primitives.size,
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
        parts: List<PreparedGeometryPart>,
        rootWorldTransform: Pair<Vec3, Quat>,
        rootName: String,
        options: ColladaExportOptions,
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

        // <library_geometries>
        out.write("  <library_geometries>\n")
        for (part in parts) {
            writeGeometry(out, part)
        }
        out.write("  </library_geometries>\n")

        // <library_visual_scenes>
        out.write("  <library_visual_scenes>\n")
        out.write("    <visual_scene id=\"Scene\" name=\"Scene\">\n")
        writeVisualSceneNodes(out, parts, rootWorldTransform, rootName, options)
        out.write("    </visual_scene>\n")
        out.write("  </library_visual_scenes>\n")

        // <scene>
        out.write("  <scene>\n")
        out.write("    <instance_visual_scene url=\"#Scene\"/>\n")
        out.write("  </scene>\n")
        out.write("</COLLADA>\n")
    }

    private fun writeEffect(out: BufferedWriter, face: PreparedFace) {
        val app = face.appearance
        val r = app.color.getOrElse(0) { 1f }.coerceIn(0f, 1f)
        val g = app.color.getOrElse(1) { 1f }.coerceIn(0f, 1f)
        val b = app.color.getOrElse(2) { 1f }.coerceIn(0f, 1f)
        val a = app.color.getOrElse(3) { 1f }.coerceIn(0f, 1f)
        val emitFactor = if (app.fullbright) 1f else app.glow.coerceIn(0f, 1f)
        val er = (r * emitFactor).coerceIn(0f, 1f)
        val eg = (g * emitFactor).coerceIn(0f, 1f)
        val eb = (b * emitFactor).coerceIn(0f, 1f)
        val specStrength = when (app.shininess.coerceIn(0, 3)) {
            1 -> 0.25f
            2 -> 0.55f
            3 -> 0.85f
            else -> 0.05f
        }
        val shininessVal = when (app.shininess.coerceIn(0, 3)) {
            1 -> 32f
            2 -> 64f
            3 -> 128f
            else -> 0f
        }
        val effId = XmlSupport.escapeXml(face.effectId, escapeQuotes = true)
        out.write("    <effect id=\"$effId\">\n")
        out.write("      <profile_COMMON>\n")
        out.write("        <technique sid=\"common\">\n")
        out.write("          <phong>\n")
        out.write("            <emission><color sid=\"emission\">${fmt(er)} ${fmt(eg)} ${fmt(eb)} 1</color></emission>\n")
        out.write("            <diffuse><color sid=\"diffuse\">${fmt(r)} ${fmt(g)} ${fmt(b)} ${fmt(a)}</color></diffuse>\n")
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

    private fun writeGeometry(out: BufferedWriter, part: PreparedGeometryPart) {
        val geomId = XmlSupport.escapeXml(part.geometryId, escapeQuotes = true)
        val geomName = XmlSupport.escapeXml(part.geometryName, escapeQuotes = true)
        val totalVerts = part.faces.sumOf { it.positions.size / 3 }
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
        for (face in part.faces) {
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
        for (face in part.faces) {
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
        for (face in part.faces) {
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
        for (face in part.faces) {
            val triCount = face.indices.size / 3
            val matSymbol = XmlSupport.escapeXml(face.materialId, escapeQuotes = true)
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
        parts: List<PreparedGeometryPart>,
        rootWorldTransform: Pair<Vec3, Quat>,
        rootName: String,
        options: ColladaExportOptions,
    ) {
        val (rootWorldPos, rootWorldRot) = rootWorldTransform
        val rootInvRot = rootWorldRot.inverse()
        val useHierarchy = options.transformMode == TransformMode.LOCAL_HIERARCHY && parts.size > 1

        if (useHierarchy) {
            val framePos = if (options.centerLinksetAtRoot) Vec3.ZERO else rootWorldPos
            val frameRot = if (options.centerLinksetAtRoot) Quat.IDENTITY else rootWorldRot
            val frameName = XmlSupport.escapeXml("${rootName}_LinksetRoot", escapeQuotes = true)
            out.write("      <node id=\"linkset_root\" name=\"$frameName\" type=\"NODE\">\n")
            writeColladaMatrix(out, "        ", framePos, frameRot, Vec3(1f, 1f, 1f))
            for (part in parts) {
                val localPos = if (part.isRoot) Vec3.ZERO else rootInvRot.rotate(part.worldPos - rootWorldPos)
                val localRot = if (part.isRoot) Quat.IDENTITY else (rootInvRot * part.worldRot).normalized()
                writeGeometryNode(out, "        ", part, localPos, localRot, part.scale)
            }
            out.write("      </node>\n")
        } else {
            for (part in parts) {
                val pos = if (options.centerLinksetAtRoot) {
                    rootInvRot.rotate(part.worldPos - rootWorldPos)
                } else {
                    part.worldPos
                }
                val rot = if (options.centerLinksetAtRoot) {
                    (rootInvRot * part.worldRot).normalized()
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
        part: PreparedGeometryPart,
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

    private fun buildLowerLodMeshes(
        nodes: List<PrimExportNode>,
        higherMeshes: List<PrimMesh>,
        detailTier: Int,
        targetRatio: Float,
        gridCells: Int,
    ): List<PrimMesh> {
        val detail = MeshLod.primDetailForTier(detailTier)
        return nodes.mapIndexed { idx, node ->
            val higher = higherMeshes[idx]
            val higherTris = totalTriangles(higher)
            val candidate = if (node.params != null) {
                PrimVolume.build(node.params, detail = detail)
            } else {
                decimatePrimMesh(higher, targetRatio = targetRatio, gridCells = gridCells)
            }
            val candidateTris = totalTriangles(candidate)
            if (candidateTris < higherTris) {
                candidate
            } else if (higherTris > higher.faces.size * 2) {
                val decimated = decimatePrimMesh(higher, targetRatio = targetRatio, gridCells = gridCells)
                if (totalTriangles(decimated) <= higherTris) decimated else candidate
            } else {
                candidate
            }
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

    private fun findRootNodeIndex(nodes: List<PrimExportNode>): Int {
        val localIds = HashSet<Long>(nodes.size)
        for (n in nodes) {
            if (n.localId != 0L) {
                val _ = localIds.add(n.localId)
            }
        }
        val rootIdx = nodes.indexOfFirst { it.parentId == 0L || it.parentId !in localIds }
        return if (rootIdx >= 0) rootIdx else 0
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
