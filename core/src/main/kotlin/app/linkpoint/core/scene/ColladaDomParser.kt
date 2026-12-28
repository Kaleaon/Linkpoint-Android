package app.linkpoint.core.scene

import app.linkpoint.core.util.XmlSupport
import org.w3c.dom.Document
import org.w3c.dom.Element
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Shared XXE-hardened Collada (`.dae`) DOM parser for [ColladaToGltfConverter] and [MeshUploadEncoder].
 *
 * Decodes `<asset>`, `<library_geometries>` (`<source>`, `<vertices>` `POSITION`/`NORMAL`/`TEXCOORD`,
 * `<triangles>`, and `<polylist>` with fan-triangulation and corner deduplication), and
 * `<library_visual_scenes>` / `<library_nodes>` hierarchies once so both pipelines stay in lockstep.
 */
internal object ColladaDomParser {

    internal const val MAX_SCENE_GRAPH_DEPTH = 64
    internal const val MAX_SCENE_GRAPH_VISITS = 4_096
    internal const val MAX_EMITTED_PRIMITIVES = MeshUploadEncoder.MAX_MODEL_SUBMESHES
    internal const val MAX_TOTAL_VERTICES = MeshUploadEncoder.MAX_MODEL_TOTAL_VERTICES

    internal class SceneGraphBudget(
        private val maxVisits: Int = MAX_SCENE_GRAPH_VISITS,
        private val maxPrimitives: Int = MAX_EMITTED_PRIMITIVES,
        private val maxTotalVertices: Int = MAX_TOTAL_VERTICES,
    ) {
        var visits: Int = 0
            private set
        var emittedPrimitives: Int = 0
            private set
        var totalVertices: Int = 0
            private set
        private var totalIndices: Int = 0

        fun recordNodeVisit(format: String) {
            visits++
            if (visits > maxVisits) {
                throw IllegalArgumentException(
                    "$format scene graph exceeds maximum node visit limit ($maxVisits)",
                )
            }
        }

        fun recordPrimitiveEmission(vertexCount: Int, format: String, indexCount: Int = 0) {
            emittedPrimitives++
            if (emittedPrimitives > maxPrimitives) {
                throw IllegalArgumentException(
                    "$format model exceeds maximum submesh limit ($maxPrimitives)",
                )
            }
            recordVertices(vertexCount, format)
            recordIndices(indexCount, format)
        }

        fun recordVertices(vertexCount: Int, format: String) {
            val safeVertexCount = vertexCount.coerceAtLeast(0)
            if (safeVertexCount > maxTotalVertices - totalVertices) {
                throw IllegalArgumentException(
                    "$format model exceeds maximum total vertex limit ($maxTotalVertices)",
                )
            }
            totalVertices += safeVertexCount
        }

        fun recordIndices(indexCount: Int, format: String) {
            require(indexCount in 0..(MeshUploadEncoder.MAX_MODEL_TOTAL_INDICES - totalIndices)) {
                "$format model exceeds maximum total index limit (${MeshUploadEncoder.MAX_MODEL_TOTAL_INDICES})"
            }
            totalIndices += indexCount
        }
    }

    internal data class AssetMetadata(
        val upAxis: String = "Y_UP",
        val unitMeterScale: Float = 1f,
        val authoringTool: String = "Unknown",
    )

    internal data class ColladaSkinData(
        val jointNames: List<String>,
        val bindShapeMatrix: FloatArray,
        val inverseBindMatrices: List<FloatArray>,
    )

    internal data class ParsedPrimitive(
        val name: String,
        val materialSymbol: String,
        val positions: FloatArray,
        val normals: FloatArray?,
        val uvs: FloatArray,
        val indices: IntArray,
        val sourceVertexIndices: IntArray? = null,
        val skinJoints: IntArray? = null,
        val skinWeights: FloatArray? = null,
        val skin: ColladaSkinData? = null,
    )

    internal data class ColladaImageInfo(
        val id: String,
        val name: String,
        val initFrom: String,
    )

    internal data class ParsedMaterialTable(
        val materials: List<ColladaMaterialInfo>,
        val materialIndexById: Map<String, Int>,
        val symbolToMaterialIndex: Map<String, Int>,
        val images: List<ColladaImageInfo> = emptyList(),
    ) {
        fun resolveMaterialIndex(symbol: String): Int? = materialIndexById[symbol] ?: symbolToMaterialIndex[symbol]

        fun resolveMaterial(symbol: String): ColladaMaterialInfo? = resolveMaterialIndex(symbol)?.let { materials.getOrNull(it) }
    }

    /**
     * Parse `<library_images>`, `<library_effects>`, `<library_materials>`, and `<instance_material>`
     * bindings from [doc] so both [ColladaToGltfConverter] and [MeshUploadEncoder.parseCollada]
     * resolve identical material names, RGBA diffuse colors, and texture indices.
     */
    internal fun parseMaterials(doc: Document): ParsedMaterialTable {
        val imageIndexById = LinkedHashMap<String, Int>()
        val images = ArrayList<ColladaImageInfo>()
        val imageNodes = doc.getElementsByTagName("image")
        for (i in 0 until imageNodes.length) {
            val imgEl = imageNodes.item(i) as? Element ?: continue
            val imgId = imgEl.getAttribute("id").ifBlank { continue }
            if (imgId !in imageIndexById) {
                val imgName = imgEl.getAttribute("name").ifBlank { imgId }
                val initFromEl = XmlSupport.firstChildByTag(imgEl, "init_from")
                val refEl = XmlSupport.firstChildByTag(initFromEl, "ref")
                val initFrom = (refEl?.textContent ?: initFromEl?.textContent)?.trim().orEmpty()
                imageIndexById[imgId] = images.size
                images += ColladaImageInfo(
                    id = imgId,
                    name = imgName,
                    initFrom = initFrom,
                )
            }
        }

        val effectsById = parseEffects(doc.getElementsByTagName("effect"), imageIndexById)
        val materials = ArrayList<ColladaMaterialInfo>()
        val materialIndexById = LinkedHashMap<String, Int>()
        val matNodes = doc.getElementsByTagName("material")
        for (i in 0 until matNodes.length) {
            val matEl = matNodes.item(i) as? Element ?: continue
            val matId = matEl.getAttribute("id").ifBlank { continue }
            val matName = matEl.getAttribute("name").ifBlank { matId }
            val instEffect = XmlSupport.firstChildByTag(matEl, "instance_effect")
            val effectId = instEffect?.getAttribute("url")?.removePrefix("#").orEmpty()
            val effectInfo = effectsById[effectId]
            val info = ColladaMaterialInfo(
                id = matId,
                name = matName,
                baseColorFactor = effectInfo?.baseColorFactor?.copyOf() ?: floatArrayOf(1f, 1f, 1f, 1f),
                metallicFactor = effectInfo?.metallicFactor ?: 0f,
                roughnessFactor = effectInfo?.roughnessFactor ?: 0.85f,
                emissiveFactor = effectInfo?.emissiveFactor?.copyOf() ?: floatArrayOf(0f, 0f, 0f),
                textureIndex = effectInfo?.textureIndex ?: -1,
            )
            materialIndexById[matId] = materials.size
            if (matName.isNotBlank() && matName !in materialIndexById) {
                materialIndexById[matName] = materials.size
            }
            materials += info
        }

        val symbolToMaterialIdx = HashMap<String, Int>()
        val instMats = doc.getElementsByTagName("instance_material")
        for (i in 0 until instMats.length) {
            val im = instMats.item(i) as? Element ?: continue
            val symbol = im.getAttribute("symbol")
            val target = im.getAttribute("target").removePrefix("#")
            val idx = materialIndexById[target]
            if (symbol.isNotBlank() && idx != null) {
                symbolToMaterialIdx[symbol] = idx
            }
        }

        return ParsedMaterialTable(
            materials = materials,
            materialIndexById = materialIndexById,
            symbolToMaterialIndex = symbolToMaterialIdx,
            images = images,
        )
    }

    private fun parseEffects(
        effectNodes: org.w3c.dom.NodeList,
        imageIndexById: Map<String, Int>,
    ): Map<String, ColladaMaterialInfo> {
        val out = HashMap<String, ColladaMaterialInfo>()
        for (i in 0 until effectNodes.length) {
            val eff = effectNodes.item(i) as? Element ?: continue
            val id = eff.getAttribute("id").ifBlank { continue }
            val profile = XmlSupport.firstChildByTag(eff, "profile_COMMON") ?: continue

            val surfaceToImage = HashMap<String, String>()
            val samplerToSurface = HashMap<String, String>()
            for (newParam in XmlSupport.childElementsByTag(profile, "newparam")) {
                val sid = newParam.getAttribute("sid").trim()
                if (sid.isBlank()) continue
                val surface = XmlSupport.firstChildByTag(newParam, "surface")
                val initFrom = XmlSupport.firstChildByTag(surface, "init_from")?.textContent?.trim().orEmpty()
                if (initFrom.isNotBlank()) {
                    surfaceToImage[sid] = initFrom
                }
                val sampler = XmlSupport.firstChildByTag(newParam, "sampler2D")
                val source = XmlSupport.firstChildByTag(sampler, "source")?.textContent?.trim().orEmpty()
                if (source.isNotBlank()) {
                    samplerToSurface[sid] = source
                }
            }

            val tech = XmlSupport.firstChildByTag(profile, "technique") ?: continue
            val shader = XmlSupport.firstChildByTag(tech, "phong")
                ?: XmlSupport.firstChildByTag(tech, "blinn")
                ?: XmlSupport.firstChildByTag(tech, "lambert")
                ?: XmlSupport.firstChildByTag(tech, "constant")
                ?: continue
            val diffuseEl = XmlSupport.firstChildByTag(shader, "diffuse")
            val diffuseColor = XmlSupport.firstChildByTag(diffuseEl, "color")
                ?.textContent?.let(::parseFloatList)
            val extraDiffuseTint = if (diffuseColor == null) {
                XmlSupport.childElementsByTag(profile, "extra").firstNotNullOfOrNull { extraEl ->
                    XmlSupport.childElementsByTag(extraEl, "technique")
                        .firstOrNull { it.getAttribute("profile").equals("LINKPOINT", ignoreCase = true) }
                        ?.let { techEl ->
                            XmlSupport.firstChildByTag(XmlSupport.firstChildByTag(techEl, "diffuse_tint"), "color")
                                ?.textContent?.let(::parseFloatList)
                        }
                }
            } else {
                null
            }
            val resolvedDiffuse = diffuseColor ?: extraDiffuseTint
            val texRef = XmlSupport.firstChildByTag(diffuseEl, "texture")
                ?.getAttribute("texture")?.trim().orEmpty()
            val textureIndex = if (texRef.isNotBlank()) {
                val surfaceSid = samplerToSurface[texRef] ?: texRef
                val imageId = surfaceToImage[surfaceSid] ?: surfaceSid
                imageIndexById[imageId] ?: -1
            } else {
                -1
            }
            val emissionColor = XmlSupport.firstChildByTag(XmlSupport.firstChildByTag(shader, "emission"), "color")
                ?.textContent?.let(::parseFloatList)
            val shininess = XmlSupport.firstChildByTag(XmlSupport.firstChildByTag(shader, "shininess"), "float")
                ?.textContent?.trim()?.toFloatOrNull()
            val transparentEl = XmlSupport.firstChildByTag(shader, "transparent")
            val transparencyFloat = XmlSupport.firstChildByTag(XmlSupport.firstChildByTag(shader, "transparency"), "float")
                ?.textContent?.trim()?.toFloatOrNull()?.takeIf { it.isFinite() }
            val transparentOpacity = computeColladaOpacity(transparentEl, transparencyFloat)
            val diffuseAlpha = if (resolvedDiffuse != null && resolvedDiffuse.size >= 4) {
                resolvedDiffuse[3].coerceIn(0f, 1f)
            } else {
                1f
            }
            val effectiveAlpha = if (transparentOpacity != null) {
                if (transparentOpacity < 1f) transparentOpacity else minOf(diffuseAlpha, transparentOpacity)
            } else {
                diffuseAlpha
            }
            val baseColor = if (resolvedDiffuse != null && resolvedDiffuse.size >= 3) {
                floatArrayOf(
                    resolvedDiffuse[0].coerceIn(0f, 1f),
                    resolvedDiffuse[1].coerceIn(0f, 1f),
                    resolvedDiffuse[2].coerceIn(0f, 1f),
                    effectiveAlpha,
                )
            } else {
                floatArrayOf(1f, 1f, 1f, effectiveAlpha)
            }
            val emissive = if (emissionColor != null && emissionColor.size >= 3) {
                floatArrayOf(
                    emissionColor[0].coerceIn(0f, 1f),
                    emissionColor[1].coerceIn(0f, 1f),
                    emissionColor[2].coerceIn(0f, 1f),
                )
            } else {
                floatArrayOf(0f, 0f, 0f)
            }
            // Convert Collada Phong/Blinn shininess (0..128) to approximate PBR roughness (1..0.15)
            val roughness = if (shininess != null && shininess >= 0f) {
                (1f - (shininess.coerceIn(0f, 128f) / 128f) * 0.85f).coerceIn(0.15f, 1f)
            } else {
                0.85f
            }
            out[id] = ColladaMaterialInfo(
                id = id,
                name = id,
                baseColorFactor = baseColor,
                metallicFactor = 0f,
                roughnessFactor = roughness,
                emissiveFactor = emissive,
                textureIndex = textureIndex,
            )
        }
        return out
    }

    private fun computeColladaOpacity(transparentEl: Element?, transparencyFloat: Float?): Float? {
        if (transparentEl == null && transparencyFloat == null) return null
        val transparency = transparencyFloat?.coerceIn(0f, 1f) ?: 1f
        val opaqueMode = transparentEl?.getAttribute("opaque")?.trim()?.uppercase()?.ifBlank { "A_ONE" } ?: "A_ONE"
        val tColor = XmlSupport.firstChildByTag(transparentEl, "color")?.textContent?.let(::parseFloatList)
        return when (opaqueMode) {
            "RGB_ZERO" -> {
                val r = tColor?.getOrElse(0) { 0f }?.coerceIn(0f, 1f) ?: 0f
                val g = tColor?.getOrElse(1) { 0f }?.coerceIn(0f, 1f) ?: 0f
                val b = tColor?.getOrElse(2) { 0f }?.coerceIn(0f, 1f) ?: 0f
                val luminance = (0.212671f * r + 0.715160f * g + 0.072169f * b).coerceIn(0f, 1f)
                (1f - luminance * transparency).coerceIn(0f, 1f)
            }

            "RGB_ONE" -> {
                val r = tColor?.getOrElse(0) { 1f }?.coerceIn(0f, 1f) ?: 1f
                val g = tColor?.getOrElse(1) { 1f }?.coerceIn(0f, 1f) ?: 1f
                val b = tColor?.getOrElse(2) { 1f }?.coerceIn(0f, 1f) ?: 1f
                val luminance = (0.212671f * r + 0.715160f * g + 0.072169f * b).coerceIn(0f, 1f)
                (luminance * transparency).coerceIn(0f, 1f)
            }

            "A_ZERO" -> {
                val alpha = if (tColor != null && tColor.size >= 4) tColor[3].coerceIn(0f, 1f) else 0f
                (1f - alpha * transparency).coerceIn(0f, 1f)
            }

            else -> {
                // Default COLLADA A_ONE mode: effective opacity = transparent.a * transparency
                val alpha = if (tColor != null && tColor.size >= 4) tColor[3].coerceIn(0f, 1f) else 1f
                (alpha * transparency).coerceIn(0f, 1f)
            }
        }
    }

    internal fun parseDocument(xmlBytes: ByteArray, wrapErrors: Boolean = true): Document {
        if (!wrapErrors) {
            return XmlSupport.parseDocument(xmlBytes)
        }
        return try {
            XmlSupport.parseDocument(xmlBytes)
        } catch (e: Exception) {
            throw IllegalArgumentException("Invalid Collada (.dae) XML: ${e.message ?: "parse error"}", e)
        }
    }

    internal fun parseAssetMetadata(doc: Document): AssetMetadata {
        val assetEl = doc.getElementsByTagName("asset").item(0) as? Element
        val upAxis = XmlSupport.firstChildByTag(assetEl, "up_axis")?.textContent?.trim()?.uppercase().orEmpty()
            .ifBlank { "Y_UP" }
        val unitMeter = XmlSupport.firstChildByTag(assetEl, "unit")?.getAttribute("meter")?.toFloatOrNull()
            ?.takeIf { it.isFinite() && it > 0f } ?: 1f
        val contributorEl = XmlSupport.firstChildByTag(assetEl, "contributor")
        val authoringTool = XmlSupport.firstChildByTag(contributorEl, "authoring_tool")?.textContent?.trim().orEmpty()
            .ifBlank { "Unknown" }
        return AssetMetadata(
            upAxis = upAxis,
            unitMeterScale = unitMeter,
            authoringTool = authoringTool,
        )
    }

    internal fun parseGeometries(doc: Document): List<ParsedPrimitive> = parseGeometriesIndexed(doc).allPrimitives

    /**
     * Traverse the active `<scene>/<instance_visual_scene>` in `<library_visual_scenes>` (including
     * nested `<node>` and `<instance_node>` references), compose node transforms in document order,
     * resolve per-instance `<bind_material>` symbols, and bake world transforms into positions and
     * normals (flipping triangle winding on negative-determinant transforms).
     *
     * Falls back cleanly to raw `<library_geometries>` with identity transforms when no visual scene
     * or geometry instances exist.
     */
    internal fun parseScenePrimitives(doc: Document): List<ParsedPrimitive> {
        val indexed = parseGeometriesIndexed(doc)
        if (indexed.allPrimitives.isEmpty()) return emptyList()
        val controllers = parseControllers(doc)

        val activeVisualScene = findActiveVisualScene(doc)
        if (activeVisualScene == null) {
            val fallback = attachFallbackControllers(indexed, controllers)
            validateRawPrimitivesBudget(fallback)
            return fallback
        }
        val nodesById = indexNodesById(doc)
        val out = ArrayList<ParsedPrimitive>()
        val activePath = HashSet<String>()
        val budget = SceneGraphBudget()
        val rootIdentity = identityMat4()

        for (nodeEl in XmlSupport.childElementsByTag(activeVisualScene, "node")) {
            traverseColladaNode(
                nodeEl = nodeEl,
                parentWorld = rootIdentity,
                geometriesById = indexed.byId,
                controllersById = controllers,
                nodesById = nodesById,
                activePath = activePath,
                budget = budget,
                depth = 0,
                out = out,
            )
        }

        if (out.isNotEmpty()) return out
        val fallback = attachFallbackControllers(indexed, controllers)
        validateRawPrimitivesBudget(fallback)
        return fallback
    }

    private fun validateRawPrimitivesBudget(primitives: List<ParsedPrimitive>) {
        val budget = SceneGraphBudget()
        for (prim in primitives) {
            budget.recordPrimitiveEmission(prim.positions.size / 3, "Collada", prim.indices.size)
        }
    }

    private data class IndexedGeometries(
        val byId: Map<String, List<ParsedPrimitive>>,
        val allPrimitives: List<ParsedPrimitive>,
    )

    private fun findActiveVisualScene(doc: Document): Element? {
        val visualScenes = doc.getElementsByTagName("visual_scene")
        if (visualScenes.length == 0) return null

        val scenesById = LinkedHashMap<String, Element>(visualScenes.length)
        var firstScene: Element? = null
        for (i in 0 until visualScenes.length) {
            val vs = visualScenes.item(i) as? Element ?: continue
            if (firstScene == null) firstScene = vs
            val id = vs.getAttribute("id")
            if (id.isNotBlank()) scenesById[id] = vs
        }

        val sceneEl = doc.getElementsByTagName("scene").item(0) as? Element
        val instVs = XmlSupport.firstChildByTag(sceneEl, "instance_visual_scene")
        val targetId = instVs?.getAttribute("url")?.removePrefix("#").orEmpty()
        return if (targetId.isNotBlank()) {
            scenesById[targetId] ?: firstScene
        } else {
            firstScene
        }
    }

    private fun indexNodesById(doc: Document): Map<String, Element> {
        val nodes = doc.getElementsByTagName("node")
        val out = HashMap<String, Element>(nodes.length)
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as? Element ?: continue
            val id = el.getAttribute("id")
            if (id.isNotBlank() && id !in out) {
                out[id] = el
            }
        }
        return out
    }

    private fun composeNodeLocalMatrix(nodeEl: Element): FloatArray {
        var local = identityMat4()
        val degToRad = (PI / 180.0).toFloat()
        for (child in XmlSupport.childElements(nodeEl)) {
            when (child.tagName) {
                "matrix" -> {
                    val vals = parseFloatList(child.textContent.orEmpty())
                    if (vals.size >= 16 && (0 until 16).all { vals[it].isFinite() }) {
                        local = multiplyMat4(local, mat4FromRowMajor(vals))
                    }
                }

                "translate" -> {
                    val vals = parseFloatList(child.textContent.orEmpty())
                    if (vals.size >= 3 && vals[0].isFinite() && vals[1].isFinite() && vals[2].isFinite()) {
                        local = multiplyMat4(local, translationMat4(vals[0], vals[1], vals[2]))
                    }
                }

                "rotate" -> {
                    val vals = parseFloatList(child.textContent.orEmpty())
                    if (vals.size >= 4 && (0 until 4).all { vals[it].isFinite() }) {
                        val rot = rotationAxisAngleMat4(vals[0], vals[1], vals[2], vals[3] * degToRad)
                        local = multiplyMat4(local, rot)
                    }
                }

                "scale" -> {
                    val vals = parseFloatList(child.textContent.orEmpty())
                    if (vals.size >= 3 && vals[0].isFinite() && vals[1].isFinite() && vals[2].isFinite()) {
                        local = multiplyMat4(local, scaleMat4(vals[0], vals[1], vals[2]))
                    }
                }
            }
        }
        return local
    }

    private fun parseBindMaterialMap(instanceGeomEl: Element): Map<String, String> {
        val bindMat = XmlSupport.firstChildByTag(instanceGeomEl, "bind_material") ?: return emptyMap()
        val tech = XmlSupport.firstChildByTag(bindMat, "technique_common") ?: return emptyMap()
        val instMats = XmlSupport.childElementsByTag(tech, "instance_material")
        if (instMats.isEmpty()) return emptyMap()
        val map = HashMap<String, String>(instMats.size)
        for (im in instMats) {
            val symbol = im.getAttribute("symbol")
            val target = im.getAttribute("target").removePrefix("#")
            if (symbol.isNotBlank() && target.isNotBlank()) {
                map[symbol] = target
            }
        }
        return map
    }

    private data class ParsedColladaController(
        val id: String,
        val geometryId: String,
        val skin: ColladaSkinData,
        val vertexJoints: IntArray,
        val vertexWeights: FloatArray,
        val sourceVertexCount: Int,
    )

    private fun attachFallbackControllers(
        indexed: IndexedGeometries,
        controllers: Map<String, ParsedColladaController>,
    ): List<ParsedPrimitive> {
        if (controllers.isEmpty()) return indexed.allPrimitives
        val byGeometryId = HashMap<String, ParsedColladaController>(controllers.size)
        for (ctrl in controllers.values) {
            val _ = byGeometryId.putIfAbsent(ctrl.geometryId, ctrl)
        }
        val out = ArrayList<ParsedPrimitive>(indexed.allPrimitives.size)
        for ((geomId, geomPrims) in indexed.byId) {
            val ctrl = byGeometryId[geomId]
            for (prim in geomPrims) {
                val _ = out.add(if (ctrl != null) applyControllerSkin(prim, ctrl) else prim)
            }
        }
        return if (out.isNotEmpty()) out else indexed.allPrimitives
    }

    private fun applyControllerSkin(
        prim: ParsedPrimitive,
        ctrl: ParsedColladaController,
    ): ParsedPrimitive {
        val srcIndices = prim.sourceVertexIndices ?: return prim
        val vertCount = prim.positions.size / 3
        if (vertCount <= 0 || srcIndices.size != vertCount) return prim
        val outJoints = IntArray(vertCount * 4)
        val outWeights = FloatArray(vertCount * 4)
        var anyWeight = false
        for (v in 0 until vertCount) {
            val srcIdx = srcIndices[v]
            if (srcIdx in 0 until ctrl.sourceVertexCount) {
                for (k in 0 until 4) {
                    val j = ctrl.vertexJoints[srcIdx * 4 + k]
                    val w = ctrl.vertexWeights[srcIdx * 4 + k]
                    outJoints[v * 4 + k] = j
                    outWeights[v * 4 + k] = w
                    if (w > 0f) anyWeight = true
                }
            }
        }
        if (!anyWeight) return prim
        return prim.copy(
            skinJoints = outJoints,
            skinWeights = outWeights,
            skin = ctrl.skin,
        )
    }

    private fun parseControllers(doc: Document): Map<String, ParsedColladaController> {
        val controllers = doc.getElementsByTagName("controller")
        if (controllers.length == 0) return emptyMap()
        val out = LinkedHashMap<String, ParsedColladaController>(controllers.length)
        for (i in 0 until controllers.length) {
            val ctrlEl = controllers.item(i) as? Element ?: continue
            val ctrlId = ctrlEl.getAttribute("id")
            if (ctrlId.isBlank()) continue
            val skinEl = XmlSupport.firstChildByTag(ctrlEl, "skin") ?: continue
            val geomId = skinEl.getAttribute("source").removePrefix("#")
            if (geomId.isBlank()) continue

            val bindShapeText = XmlSupport.firstChildByTag(skinEl, "bind_shape_matrix")?.textContent.orEmpty()
            val bindShapeFloats = parseFloatList(bindShapeText)
            val bindShape = if (bindShapeFloats.size >= 16 && (0 until 16).all { bindShapeFloats[it].isFinite() }) {
                mat4FromRowMajor(bindShapeFloats)
            } else {
                identityMat4()
            }

            val nameSources = HashMap<String, List<String>>()
            val floatSources = HashMap<String, FloatArray>()
            for (src in XmlSupport.childElementsByTag(skinEl, "source")) {
                val srcId = src.getAttribute("id")
                if (srcId.isBlank()) continue
                val nameArrayEl = XmlSupport.firstChildByTag(src, "Name_array")
                    ?: XmlSupport.firstChildByTag(src, "IDREF_array")
                if (nameArrayEl != null) {
                    val names = nameArrayEl.textContent.orEmpty().trim().split(Regex("\\s+")).filter { it.isNotBlank() }
                    if (names.isNotEmpty()) {
                        nameSources[srcId] = names
                    }
                }
                val floatArrayEl = XmlSupport.firstChildByTag(src, "float_array")
                if (floatArrayEl != null) {
                    val floats = parseFloatList(floatArrayEl.textContent.orEmpty())
                    if (floats.isNotEmpty()) {
                        floatSources[srcId] = floats
                    }
                }
            }

            val jointsEl = XmlSupport.firstChildByTag(skinEl, "joints") ?: continue
            var jointSrcId: String? = null
            var invBindSrcId: String? = null
            for (inp in XmlSupport.childElementsByTag(jointsEl, "input")) {
                val ref = inp.getAttribute("source").removePrefix("#")
                when (inp.getAttribute("semantic")) {
                    "JOINT" -> jointSrcId = ref
                    "INV_BIND_MATRIX" -> invBindSrcId = ref
                }
            }
            val jointNames = jointSrcId?.let { nameSources[it] } ?: continue
            if (jointNames.isEmpty()) continue
            val invBindFloats = invBindSrcId?.let { floatSources[it] }
            val inverseBinds = List(jointNames.size) { jIdx ->
                if (invBindFloats != null && (jIdx + 1) * 16 <= invBindFloats.size) {
                    val slice = FloatArray(16) { k -> invBindFloats[jIdx * 16 + k] }
                    if (slice.all { it.isFinite() }) mat4FromRowMajor(slice) else identityMat4()
                } else {
                    identityMat4()
                }
            }

            val vwEl = XmlSupport.firstChildByTag(skinEl, "vertex_weights") ?: continue
            var jointOffset = -1
            var weightOffset = -1
            var weightSrcId: String? = null
            var maxOffset = 0
            for (inp in XmlSupport.childElementsByTag(vwEl, "input")) {
                val off = inp.getAttribute("offset").toIntOrNull() ?: 0
                maxOffset = max(maxOffset, off)
                val ref = inp.getAttribute("source").removePrefix("#")
                when (inp.getAttribute("semantic")) {
                    "JOINT" -> jointOffset = off

                    "WEIGHT" -> {
                        weightOffset = off
                        weightSrcId = ref
                    }
                }
            }
            if (jointOffset < 0 || weightOffset < 0) continue
            val weightsArr = weightSrcId?.let { floatSources[it] } ?: continue
            val vcount = parseIntList(XmlSupport.firstChildByTag(vwEl, "vcount")?.textContent.orEmpty())
            val vData = parseIntList(XmlSupport.firstChildByTag(vwEl, "v")?.textContent.orEmpty())
            if (vcount.isEmpty() || vData.isEmpty()) continue

            val stride = maxOffset + 1
            val vertCount = vcount.size
            val outJoints = IntArray(vertCount * 4)
            val outWeights = FloatArray(vertCount * 4)
            var cursor = 0
            val tmpJoints = IntArray(4)
            val tmpWeights = FloatArray(4)

            for (v in 0 until vertCount) {
                val count = vcount[v].coerceAtLeast(0)
                var kept = 0
                for (k in 0 until count) {
                    val base = (cursor + k) * stride
                    if (base + maxOffset >= vData.size) break
                    val jIdx = vData[base + jointOffset]
                    val wIdx = vData[base + weightOffset]
                    if (jIdx !in jointNames.indices || wIdx !in weightsArr.indices) continue
                    val w = weightsArr[wIdx]
                    if (!w.isFinite() || w <= 0f) continue
                    if (kept < 4) {
                        tmpJoints[kept] = jIdx
                        tmpWeights[kept] = w
                        kept++
                    } else {
                        var minSlot = 0
                        for (s in 1 until 4) {
                            if (tmpWeights[s] < tmpWeights[minSlot]) minSlot = s
                        }
                        if (w > tmpWeights[minSlot]) {
                            tmpJoints[minSlot] = jIdx
                            tmpWeights[minSlot] = w
                        }
                    }
                }
                cursor += count
                var sum = 0f
                for (s in 0 until kept) sum += tmpWeights[s]
                if (sum > 1e-6f) {
                    for (s in 0 until kept) {
                        outJoints[v * 4 + s] = tmpJoints[s]
                        outWeights[v * 4 + s] = tmpWeights[s] / sum
                    }
                }
            }

            out[ctrlId] = ParsedColladaController(
                id = ctrlId,
                geometryId = geomId,
                skin = ColladaSkinData(
                    jointNames = jointNames,
                    bindShapeMatrix = bindShape,
                    inverseBindMatrices = inverseBinds,
                ),
                vertexJoints = outJoints,
                vertexWeights = outWeights,
                sourceVertexCount = vertCount,
            )
        }
        return out
    }

    private fun traverseColladaNode(
        nodeEl: Element,
        parentWorld: FloatArray,
        geometriesById: Map<String, List<ParsedPrimitive>>,
        controllersById: Map<String, ParsedColladaController>,
        nodesById: Map<String, Element>,
        activePath: MutableSet<String>,
        budget: SceneGraphBudget,
        depth: Int,
        out: MutableList<ParsedPrimitive>,
    ) {
        if (depth > MAX_SCENE_GRAPH_DEPTH) return
        val nodeId = nodeEl.getAttribute("id")
        if (nodeId.isNotBlank() && !activePath.add(nodeId)) return
        try {
            budget.recordNodeVisit("Collada")
            val localMat = composeNodeLocalMatrix(nodeEl)
            val worldMat = when {
                isIdentityMat4(parentWorld) -> localMat
                isIdentityMat4(localMat) -> parentWorld
                else -> multiplyMat4(parentWorld, localMat)
            }
            val isIdentity = isIdentityMat4(worldMat)
            val negDet = !isIdentity && mat4Determinant3x3(worldMat) < 0f

            for (child in XmlSupport.childElements(nodeEl)) {
                when (child.tagName) {
                    "instance_geometry" -> {
                        val geomId = child.getAttribute("url").removePrefix("#")
                        val geomPrims = geometriesById[geomId] ?: continue
                        val bindMap = parseBindMaterialMap(child)
                        for (prim in geomPrims) {
                            budget.recordPrimitiveEmission(prim.positions.size / 3, "Collada", prim.indices.size)
                            val resolvedSymbol = bindMap[prim.materialSymbol] ?: prim.materialSymbol
                            val bakedPositions = if (isIdentity) {
                                prim.positions.copyOf()
                            } else {
                                transformPositions(prim.positions, worldMat)
                            }
                            val bakedIndices = if (negDet) {
                                flipTriangleWinding(prim.indices)
                            } else {
                                prim.indices.copyOf()
                            }
                            val bakedNormals = prim.normals?.let { norms ->
                                if (isIdentity) {
                                    norms.copyOf()
                                } else {
                                    transformNormals(norms, worldMat)
                                }
                            }
                            val _ = out.add(
                                ParsedPrimitive(
                                    name = prim.name,
                                    materialSymbol = resolvedSymbol,
                                    positions = bakedPositions,
                                    normals = bakedNormals,
                                    uvs = prim.uvs.copyOf(),
                                    indices = bakedIndices,
                                    sourceVertexIndices = prim.sourceVertexIndices?.copyOf(),
                                ),
                            )
                        }
                    }

                    "instance_controller" -> {
                        val ctrlId = child.getAttribute("url").removePrefix("#")
                        val ctrl = controllersById[ctrlId] ?: continue
                        val geomPrims = geometriesById[ctrl.geometryId] ?: continue
                        val bindMap = parseBindMaterialMap(child)
                        for (prim in geomPrims) {
                            budget.recordPrimitiveEmission(prim.positions.size / 3, "Collada")
                            val resolvedSymbol = bindMap[prim.materialSymbol] ?: prim.materialSymbol
                            val skinned = applyControllerSkin(prim, ctrl)
                            // Rigged vertices stay in bind space; the controller's bind_shape_matrix
                            // handles skin-to-skeleton alignment per Collada / LLMesh spec.
                            val _ = out.add(
                                skinned.copy(
                                    materialSymbol = resolvedSymbol,
                                    positions = skinned.positions.copyOf(),
                                    normals = skinned.normals?.copyOf(),
                                    uvs = skinned.uvs.copyOf(),
                                    indices = skinned.indices.copyOf(),
                                ),
                            )
                        }
                    }

                    "node" -> {
                        traverseColladaNode(
                            nodeEl = child,
                            parentWorld = worldMat,
                            geometriesById = geometriesById,
                            controllersById = controllersById,
                            nodesById = nodesById,
                            activePath = activePath,
                            budget = budget,
                            depth = depth + 1,
                            out = out,
                        )
                    }

                    "instance_node" -> {
                        val refId = child.getAttribute("url").removePrefix("#")
                        val targetNode = nodesById[refId] ?: continue
                        traverseColladaNode(
                            nodeEl = targetNode,
                            parentWorld = worldMat,
                            geometriesById = geometriesById,
                            controllersById = controllersById,
                            nodesById = nodesById,
                            activePath = activePath,
                            budget = budget,
                            depth = depth + 1,
                            out = out,
                        )
                    }
                }
            }
        } finally {
            if (nodeId.isNotBlank()) {
                val _ = activePath.remove(nodeId)
            }
        }
    }

    private fun parseGeometriesIndexed(doc: Document): IndexedGeometries {
        val rawBudget = SceneGraphBudget()
        val primitives = ArrayList<ParsedPrimitive>()
        val byId = LinkedHashMap<String, List<ParsedPrimitive>>()
        val geometries = doc.getElementsByTagName("geometry")
        for (gIdx in 0 until geometries.length) {
            val geomEl = geometries.item(gIdx) as? Element ?: continue
            val geomId = geomEl.getAttribute("id")
            val geomName = geomEl.getAttribute("name").ifBlank {
                geomId.ifBlank { "Geometry #$gIdx" }
            }
            val meshEl = XmlSupport.firstChildByTag(geomEl, "mesh") ?: continue
            val geomPrimitives = ArrayList<ParsedPrimitive>()

            val floatArrays = HashMap<String, Pair<FloatArray, Int>>() // sourceId -> (floats, stride)
            for (src in XmlSupport.childElementsByTag(meshEl, "source")) {
                val srcId = src.getAttribute("id")
                val fa = XmlSupport.firstChildByTag(src, "float_array")?.textContent.orEmpty()
                val floats = parseFloatList(fa)
                val accessor = XmlSupport.firstChildByTag(
                    XmlSupport.firstChildByTag(src, "technique_common"),
                    "accessor",
                )
                val stride = accessor?.getAttribute("stride")?.toIntOrNull() ?: 3
                if (srcId.isNotBlank() && floats.isNotEmpty()) {
                    floatArrays[srcId] = floats to stride
                }
            }

            // Map <vertices id="..."> -> underlying POSITION / NORMAL / TEXCOORD source ids
            val vertexPosMap = HashMap<String, String>()
            val vertexNormMap = HashMap<String, String>()
            val vertexUvMap = HashMap<String, String>()
            for (vertsEl in XmlSupport.childElementsByTag(meshEl, "vertices")) {
                val vid = vertsEl.getAttribute("id")
                if (vid.isBlank()) continue
                for (inp in XmlSupport.childElementsByTag(vertsEl, "input")) {
                    val ref = inp.getAttribute("source").removePrefix("#")
                    if (ref.isBlank()) continue
                    when (inp.getAttribute("semantic")) {
                        "POSITION" -> vertexPosMap[vid] = ref
                        "NORMAL" -> vertexNormMap[vid] = ref
                        "TEXCOORD" -> if (vid !in vertexUvMap) vertexUvMap[vid] = ref
                    }
                }
            }

            val primGroups = XmlSupport.childElementsByTag(meshEl, "triangles") +
                XmlSupport.childElementsByTag(meshEl, "polylist")
            for ((pIdx, pg) in primGroups.withIndex()) {
                val inputs = XmlSupport.childElementsByTag(pg, "input")
                if (inputs.isEmpty()) continue
                var maxOffset = 0
                var posSrcId: String? = null
                var posOffset = -1
                var normSrcId: String? = null
                var normOffset = -1
                var uvSrcId: String? = null
                var uvOffset = -1
                var uvFromPrimitive = false
                for (inp in inputs) {
                    val sem = inp.getAttribute("semantic")
                    val off = inp.getAttribute("offset").toIntOrNull() ?: 0
                    maxOffset = max(maxOffset, off)
                    val rawSrc = inp.getAttribute("source").removePrefix("#")
                    when (sem) {
                        "VERTEX" -> {
                            posSrcId = vertexPosMap[rawSrc] ?: rawSrc
                            posOffset = off
                            if (normSrcId == null && rawSrc in vertexNormMap) {
                                normSrcId = vertexNormMap[rawSrc]
                                normOffset = off
                            }
                            if (uvSrcId == null && rawSrc in vertexUvMap) {
                                uvSrcId = vertexUvMap[rawSrc]
                                uvOffset = off
                            }
                        }

                        "POSITION" -> {
                            posSrcId = rawSrc
                            posOffset = off
                        }

                        "NORMAL" -> {
                            normSrcId = rawSrc
                            normOffset = off
                        }

                        "TEXCOORD" -> if (!uvFromPrimitive) {
                            uvSrcId = rawSrc
                            uvOffset = off
                            uvFromPrimitive = true
                        }
                    }
                }
                val posData = posSrcId?.let { floatArrays[it] } ?: continue
                val normData = normSrcId?.let { floatArrays[it] }
                val uvData = uvSrcId?.let { floatArrays[it] }
                val stride = maxOffset + 1

                val pText = XmlSupport.firstChildByTag(pg, "p")?.textContent.orEmpty()
                val rawIndices = parseIntList(pText)
                if (rawIndices.size < stride * 3) continue

                val vcountList = if (pg.tagName == "polylist") {
                    parseIntList(XmlSupport.firstChildByTag(pg, "vcount")?.textContent.orEmpty())
                } else {
                    IntArray(0)
                }

                // Expand and fan-triangulate polylist / triangles into indexed vertices
                val cornerCount = rawIndices.size / stride
                val triCorners = ArrayList<Int>(minOf(cornerCount, 4_096))
                if (vcountList.isEmpty()) {
                    val indexCount = cornerCount - (cornerCount % 3)
                    rawBudget.recordIndices(indexCount, "Collada source")
                    for (c in 0 until indexCount) triCorners += c
                } else {
                    var cursor = 0
                    for (vc in vcountList) {
                        if (vc < 0 || vc > cornerCount - cursor) break
                        val fanIndexCount = (vc.toLong() - 2L).coerceAtLeast(0L) * 3L
                        require(fanIndexCount <= MeshUploadEncoder.MAX_MODEL_TOTAL_INDICES) {
                            "Collada source polygon exceeds maximum total index limit"
                        }
                        rawBudget.recordIndices(fanIndexCount.toInt(), "Collada source")
                        for (k in 1 until vc - 1) {
                            triCorners += cursor
                            triCorners += cursor + k
                            triCorners += cursor + k + 1
                        }
                        cursor += vc
                    }
                }
                if (triCorners.size < 3) continue
                rawBudget.recordPrimitiveEmission(0, "Collada source")

                val vertKeyMap = LinkedHashMap<String, Int>()
                val outPos = ArrayList<Float>()
                val outNorm = ArrayList<Float>()
                val outUv = ArrayList<Float>()
                val outSrcVerts = ArrayList<Int>()
                val outIdx = IntArray(triCorners.size)

                for ((i, corner) in triCorners.withIndex()) {
                    val base = corner * stride
                    val pi = rawIndices[base + posOffset]
                    val ni = if (normOffset >= 0) rawIndices[base + normOffset] else -1
                    val ui = if (uvOffset >= 0) rawIndices[base + uvOffset] else -1
                    val key = "$pi/$ni/$ui"
                    val mapped = vertKeyMap.getOrPut(key) {
                        rawBudget.recordVertices(1, "Collada source")
                        val idx = vertKeyMap.size
                        outSrcVerts += pi
                        val pStride = posData.second
                        outPos += posData.first.getOrElse(pi * pStride) { 0f }
                        outPos += posData.first.getOrElse(pi * pStride + 1) { 0f }
                        outPos += posData.first.getOrElse(pi * pStride + 2) { 0f }

                        if (normData != null && ni >= 0) {
                            val nStride = normData.second
                            outNorm += normData.first.getOrElse(ni * nStride) { 0f }
                            outNorm += normData.first.getOrElse(ni * nStride + 1) { 0f }
                            outNorm += normData.first.getOrElse(ni * nStride + 2) { 1f }
                        }
                        if (uvData != null && ui >= 0) {
                            val uStride = uvData.second
                            outUv += uvData.first.getOrElse(ui * uStride) { 0f }
                            outUv += uvData.first.getOrElse(ui * uStride + 1) { 0f }
                        }
                        idx
                    }
                    outIdx[i] = mapped
                }

                val posArr = outPos.toFloatArray()
                val normArr = if (outNorm.size == posArr.size) outNorm.toFloatArray() else null
                val uvArr = if (outUv.size == (posArr.size / 3) * 2) {
                    outUv.toFloatArray()
                } else {
                    FloatArray((posArr.size / 3) * 2)
                }

                val prim = ParsedPrimitive(
                    name = "$geomName #$pIdx",
                    materialSymbol = pg.getAttribute("material"),
                    positions = posArr,
                    normals = normArr,
                    uvs = uvArr,
                    indices = outIdx,
                    sourceVertexIndices = outSrcVerts.toIntArray(),
                )
                primitives += prim
                geomPrimitives += prim
            }
            if (geomId.isNotBlank() && geomPrimitives.isNotEmpty()) {
                byId[geomId] = geomPrimitives
            }
        }
        return IndexedGeometries(byId = byId, allPrimitives = primitives)
    }

    internal fun parseFloatList(raw: String): FloatArray {
        if (raw.isBlank()) return FloatArray(0)
        val list = ArrayList<Float>()
        for (tok in raw.trim().split(Regex("\\s+"))) {
            tok.toFloatOrNull()?.let { list += it }
        }
        return list.toFloatArray()
    }

    internal fun parseIntList(raw: String): IntArray {
        if (raw.isBlank()) return IntArray(0)
        val list = ArrayList<Int>()
        for (tok in raw.trim().split(Regex("\\s+"))) {
            tok.toIntOrNull()?.let { list += it }
        }
        return list.toIntArray()
    }

    internal fun normalizeVec3Array(
        n: FloatArray,
        fallbackX: Float = 0f,
        fallbackY: Float = 1f,
        fallbackZ: Float = 0f,
    ): FloatArray {
        var i = 0
        while (i + 2 < n.size) {
            val l = sqrt(n[i] * n[i] + n[i + 1] * n[i + 1] + n[i + 2] * n[i + 2])
            if (l > 1e-12f) {
                n[i] /= l
                n[i + 1] /= l
                n[i + 2] /= l
            } else {
                n[i] = fallbackX
                n[i + 1] = fallbackY
                n[i + 2] = fallbackZ
            }
            i += 3
        }
        return n
    }

    internal fun computeNormals(
        p: FloatArray,
        idx: IntArray,
        fallbackX: Float = 0f,
        fallbackY: Float = 1f,
        fallbackZ: Float = 0f,
    ): FloatArray {
        val n = FloatArray(p.size)
        var i = 0
        while (i + 2 < idx.size) {
            val a = idx[i] * 3
            val b = idx[i + 1] * 3
            val c = idx[i + 2] * 3
            if (a + 2 < p.size && b + 2 < p.size && c + 2 < p.size) {
                val ux = p[b] - p[a]
                val uy = p[b + 1] - p[a + 1]
                val uz = p[b + 2] - p[a + 2]
                val vx = p[c] - p[a]
                val vy = p[c + 1] - p[a + 1]
                val vz = p[c + 2] - p[a + 2]
                val nx = uy * vz - uz * vy
                val ny = uz * vx - ux * vz
                val nz = ux * vy - uy * vx
                for (q in intArrayOf(a, b, c)) {
                    n[q] += nx
                    n[q + 1] += ny
                    n[q + 2] += nz
                }
            }
            i += 3
        }
        return normalizeVec3Array(n, fallbackX, fallbackY, fallbackZ)
    }
}
