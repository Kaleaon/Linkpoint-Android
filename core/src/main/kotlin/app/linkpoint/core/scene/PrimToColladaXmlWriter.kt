package app.linkpoint.core.scene

import app.linkpoint.core.diagnostics.MeshAssetDiagnostics
import app.linkpoint.core.diagnostics.MeshFaceMetadataReport
import app.linkpoint.core.util.XmlSupport
import java.io.BufferedWriter

internal fun streamColladaDocument(
    out: BufferedWriter,
    nodes: List<PrimToColladaExporter.PrimExportNode>,
    parts: List<PrimToColladaExporter.PreparedGeometryPartMeta>,
    worldTransforms: List<Pair<Vec3, Quat>>,
    resolvedImages: List<Pair<String, String>>,
    options: PrimToColladaExporter.ColladaExportOptions,
    meshProvider: (Int, PrimToColladaExporter.PrimExportNode, Int) -> PrimMesh,
    onPrimMeshResolved: ((Int, PrimMesh, List<MeshFace>) -> Unit)?,
    inlineFaceReports: MutableList<MeshFaceMetadataReport>?,
    onGeometryStats: (verts: Int, tris: Int) -> Unit,
) {
    out.write("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
    out.write("<COLLADA xmlns=\"${PrimToColladaExporter.COLLADA_NAMESPACE}\" version=\"${PrimToColladaExporter.COLLADA_VERSION}\">\n")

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
            writeColladaEffect(out, face)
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
        val (_, worldRot) = worldTransforms[nodeIdx]
        val rawMesh = meshProvider(nodeIdx, node, options.detail)
        val normalizedFaces = extractNormalizedFaces(rawMesh)
        val unprojectedFaces = PrimGeometryNormalizer.prepareUnprojectedUnitSpaceFaces(
            faces = normalizedFaces,
            scale = node.scale,
            flexible = node.flexible,
            worldRot = worldRot,
        )
        onPrimMeshResolved?.invoke(nodeIdx, rawMesh, unprojectedFaces)
        val planarFaces = PlanarUvProjector.applyIfNeeded(unprojectedFaces, node.scale, node.textures)
        val legacyTransformedFaces = applyColladaFaceAppearanceUvTransforms(planarFaces, node.textures)
        val transformedFaces = applyColladaPbrBaseColorUvTransforms(legacyTransformedFaces, node.pbrFaces)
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
    writeVisualSceneNodes(out, nodes, parts, options)
    out.write("    </visual_scene>\n")
    out.write("  </library_visual_scenes>\n")

    // <scene>
    out.write("  <scene>\n")
    out.write("    <instance_visual_scene url=\"#Scene\"/>\n")
    out.write("  </scene>\n")
    out.write("</COLLADA>\n")
}

internal fun writeGeometry(
    out: BufferedWriter,
    part: PrimToColladaExporter.PreparedGeometryPartMeta,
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

internal fun writeVisualSceneNodes(
    out: BufferedWriter,
    nodes: List<PrimToColladaExporter.PrimExportNode>,
    parts: List<PrimToColladaExporter.PreparedGeometryPartMeta>,
    options: PrimToColladaExporter.ColladaExportOptions,
) {
    val primaryRootFrame = parts.first().rootFrame
    val primaryRootKey = primaryRootFrame.key
    val primaryRootPos = primaryRootFrame.worldPos
    val primaryRootRot = primaryRootFrame.worldRot
    val primaryInvRot = primaryRootRot.inverse()

    if (options.transformMode == PrimToColladaExporter.TransformMode.LOCAL_HIERARCHY) {
        val partsByRoot = LinkedHashMap<ResolvedRootKey, ArrayList<PrimToColladaExporter.PreparedGeometryPartMeta>>()
        for (part in parts) {
            val group = partsByRoot.getOrPut(part.rootFrame.key) { ArrayList() }
            val _ = group.add(part)
        }
        val linksetGroupCount = partsByRoot.entries.count { (rootKey, groupParts) ->
            groupParts.size > 1 || rootKey is ResolvedRootKey.OmittedAncestor
        }
        for ((groupRootKey, groupParts) in partsByRoot) {
            val shouldWrapInRootFrame = groupParts.size > 1 || groupRootKey is ResolvedRootKey.OmittedAncestor
            if (shouldWrapInRootFrame) {
                val groupRootFrame = groupParts.first().rootFrame
                val groupRootPos = groupRootFrame.worldPos
                val groupRootRot = groupRootFrame.worldRot
                val groupRootInvRot = groupRootRot.inverse()
                val framePos = if (options.centerLinksetAtRoot) {
                    if (groupRootKey == primaryRootKey) {
                        Vec3.ZERO
                    } else {
                        primaryInvRot.rotate(groupRootPos - primaryRootPos)
                    }
                } else {
                    groupRootPos
                }
                val frameRot = if (options.centerLinksetAtRoot) {
                    if (groupRootKey == primaryRootKey) {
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
                    when (groupRootKey) {
                        is ResolvedRootKey.ExportedNode -> {
                            val groupRootIdx = groupRootKey.nodeIndex
                            val rootNode = nodes[groupRootIdx]
                            val baseRootId = sanitizeXmlId(rootNode.id.ifBlank { "prim_$groupRootIdx" })
                            "linkset_root_${baseRootId}_$groupRootIdx"
                        }

                        is ResolvedRootKey.OmittedAncestor -> {
                            "linkset_root_${sanitizeXmlId("ancestor_${groupRootKey.localId}")}"
                        }
                    }
                }
                val rawFrameName = when (groupRootKey) {
                    is ResolvedRootKey.ExportedNode -> "${nodes[groupRootKey.nodeIndex].name}_LinksetRoot"
                    is ResolvedRootKey.OmittedAncestor -> "LinksetRoot"
                }
                val frameId = XmlSupport.escapeXml(rawFrameId, escapeQuotes = true)
                val frameName = XmlSupport.escapeXml(rawFrameName, escapeQuotes = true)
                out.write("      <node id=\"$frameId\" name=\"$frameName\" type=\"NODE\">\n")
                writeColladaMatrix(out, "        ", framePos, frameRot, Vec3(1f, 1f, 1f))
                for (part in groupParts) {
                    val isGroupRoot = groupRootKey is ResolvedRootKey.ExportedNode &&
                        part.sourceNodeIndex == groupRootKey.nodeIndex
                    val localPos = if (isGroupRoot) Vec3.ZERO else groupRootInvRot.rotate(part.worldPos - groupRootPos)
                    val localRot = if (isGroupRoot) Quat.IDENTITY else (groupRootInvRot * part.worldRot).normalized()
                    writeGeometryNode(out, "        ", part, localPos, localRot, part.scale)
                }
                out.write("      </node>\n")
            } else {
                val part = groupParts[0]
                val isPrimaryRoot = primaryRootKey is ResolvedRootKey.ExportedNode &&
                    part.sourceNodeIndex == primaryRootKey.nodeIndex
                val pos = if (options.centerLinksetAtRoot) {
                    if (isPrimaryRoot) {
                        Vec3.ZERO
                    } else {
                        primaryInvRot.rotate(part.worldPos - primaryRootPos)
                    }
                } else {
                    part.worldPos
                }
                val rot = if (options.centerLinksetAtRoot) {
                    if (isPrimaryRoot) {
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

internal fun writeGeometryNode(
    out: BufferedWriter,
    indent: String,
    part: PrimToColladaExporter.PreparedGeometryPartMeta,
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

/** Write row-major 4x4 COLLADA `<matrix sid="transform">` for `T(pos) * R(rot) * S(|scale|)`. */
internal fun writeColladaMatrix(
    out: BufferedWriter,
    indent: String,
    position: Vec3,
    rotation: Quat,
    scale: Vec3,
) {
    val q = rotation.normalized()
    // Negative-scale mirroring is baked into unit-space geometry via PrimGeometryNormalizer,
    // so the emitted transform matrix always uses absolute scale magnitudes (positive determinant).
    // composePositiveScaleTrsMatrix writes column-major; transpose to COLLADA row-major order.
    val col = PrimGeometryNormalizer.composePositiveScaleTrsMatrix(position, q, scale)
    out.write("$indent<matrix sid=\"transform\">")
    for (row in 0 until 4) {
        for (c in 0 until 4) {
            if (row > 0 || c > 0) out.write(' '.code)
            out.write(fmt(col[c * 4 + row]))
        }
    }
    out.write("</matrix>\n")
}
