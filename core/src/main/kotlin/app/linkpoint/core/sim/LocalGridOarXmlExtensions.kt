package app.linkpoint.core.sim

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.LlsdDate
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LegacyMaterialCodec
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectMedia
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WIRE_OVERRIDE_TEXTURE_SLOTS
import app.linkpoint.core.util.XmlSupport
import org.w3c.dom.Element
import java.util.UUID
import kotlin.io.encoding.Base64

internal const val OAR_DYNATTRS_NAMESPACE = "Linkpoint"
internal const val OAR_DYNATTRS_MATERIAL_OVERRIDES_KEY = "FaceMaterialOverrides"
internal const val OAR_DYNATTRS_LEGACY_MATERIALS_KEY = "FaceLegacyMaterials"

private val ZERO_UUID = UUID(0L, 0L)
private const val LLSD_XML_PROLOG = """<?xml version="1.0" encoding="UTF-8"?>"""

internal data class NormalizedLinksetGroup(
    val root: LocalScenePrim,
    val children: List<LocalScenePrim>,
)

internal data class NormalizedOarScene(
    val groups: List<NormalizedLinksetGroup>,
    val flattenedPrimCount: Int,
    val brokenCycleCount: Int,
)

/**
 * Normalizes an arbitrary scene prim graph into valid single-level OpenSim `<SceneObjectGroup>`s:
 * - Breaks every parent reference cycle (including self-parenting) by promoting the lowest
 *   `localId` prim in the cycle to a root (`parentId = 0L`).
 * - Flattens any descendant at parent depth >= 2 under its ancestor root with composed offset
 *   and rotation so no prim is ever skipped.
 */
internal fun normalizeLinksetsForOar(prims: List<LocalScenePrim>): NormalizedOarScene {
    if (prims.isEmpty()) {
        return NormalizedOarScene(emptyList(), flattenedPrimCount = 0, brokenCycleCount = 0)
    }

    val primById = LinkedHashMap<Long, LocalScenePrim>(prims.size)
    val duplicateIdRoots = ArrayList<LocalScenePrim>()
    for (prim in prims) {
        if (prim.localId !in primById) {
            primById[prim.localId] = prim
        } else {
            duplicateIdRoots += prim
        }
    }

    val effectiveParent = LinkedHashMap<Long, Long>(primById.size)
    for (prim in primById.values) {
        val parent = prim.parentId
        effectiveParent[prim.localId] = if (parent != 0L && parent in primById) parent else 0L
    }

    // Detect and deterministically break every cycle by promoting the lowest localId in the cycle to a root.
    var brokenCycleCount = 0
    val resolvedIds = HashSet<Long>(primById.size)
    for (startId in primById.keys) {
        if (startId in resolvedIds) continue
        val path = ArrayList<Long>()
        val pathIndex = HashMap<Long, Int>()
        var curr = startId
        while (curr != 0L && curr !in resolvedIds) {
            val existingIdx = pathIndex[curr]
            if (existingIdx != null) {
                var minCycleId = path[existingIdx]
                for (i in existingIdx + 1 until path.size) {
                    if (path[i] < minCycleId) minCycleId = path[i]
                }
                effectiveParent[minCycleId] = 0L
                brokenCycleCount++
                break
            }
            pathIndex[curr] = path.size
            path += curr
            curr = effectiveParent[curr] ?: 0L
        }
        resolvedIds.addAll(path)
    }

    // Group prims under their ancestor roots and flatten any descendant at depth >= 2.
    val roots = ArrayList<LocalScenePrim>()
    val childrenByRoot = LinkedHashMap<Long, MutableList<LocalScenePrim>>()
    var flattenedPrimCount = 0

    for (prim in primById.values) {
        val parentId = effectiveParent[prim.localId] ?: 0L
        if (parentId == 0L) {
            val normalizedRoot = if (prim.parentId != 0L) prim.copy(parentId = 0L, linkOrder = 0) else prim
            roots += normalizedRoot
            continue
        }

        val grandParentId = effectiveParent[parentId] ?: 0L
        if (grandParentId == 0L) {
            // Direct child (depth 1): keep local offset and rotation unchanged.
            childrenByRoot.getOrPut(parentId) { ArrayList() }.add(prim)
        } else {
            // Depth >= 2: compose offset and rotation up to the ancestor root.
            var pos = Vec3(prim.x, prim.y, prim.z)
            var rot = prim.rotation.normalized()
            var ancestorId = parentId
            while (true) {
                val nextAncestor = effectiveParent[ancestorId] ?: 0L
                if (nextAncestor == 0L) {
                    break
                }
                val ancestor = primById.getValue(ancestorId)
                val ancestorRot = ancestor.rotation.normalized()
                pos = Vec3(ancestor.x, ancestor.y, ancestor.z) + ancestorRot.rotate(pos)
                rot = (ancestorRot * rot).normalized()
                ancestorId = nextAncestor
            }
            val flattened = prim.copy(
                parentId = ancestorId,
                x = pos.x,
                y = pos.y,
                z = pos.z,
                rotation = rot,
            )
            childrenByRoot.getOrPut(ancestorId) { ArrayList() }.add(flattened)
            flattenedPrimCount++
        }
    }

    val groups = ArrayList<NormalizedLinksetGroup>(roots.size + duplicateIdRoots.size)
    for (root in roots) {
        val children = childrenByRoot[root.localId]
            ?.sortedWith(compareBy<LocalScenePrim> { it.linkOrder }.thenBy { it.localId })
            .orEmpty()
        groups += NormalizedLinksetGroup(root = root, children = children)
    }
    for (dupRoot in duplicateIdRoots) {
        val normalized = if (dupRoot.parentId != 0L) dupRoot.copy(parentId = 0L, linkOrder = 0) else dupRoot
        groups += NormalizedLinksetGroup(root = normalized, children = emptyList())
    }

    return NormalizedOarScene(
        groups = groups,
        flattenedPrimCount = flattenedPrimCount,
        brokenCycleCount = brokenCycleCount,
    )
}

internal fun appendPhysicsXml(sb: StringBuilder, physicsData: ObjectPhysicsData?) {
    if (physicsData == null) return
    val clamped = physicsData.clamped()
    sb.append("<PhysicsShapeType>").append(clamped.physicsShapeType).append("</PhysicsShapeType>")
    sb.append("<Density>").append(clamped.density).append("</Density>")
    sb.append("<Friction>").append(clamped.friction).append("</Friction>")
    sb.append("<Restitution>").append(clamped.restitution).append("</Restitution>")
    sb.append("<GravityMultiplier>").append(clamped.gravityMultiplier).append("</GravityMultiplier>")
}

internal fun parsePhysicsXml(partEl: Element): ObjectPhysicsData? {
    val shapeEl = XmlSupport.firstChildByTag(partEl, "PhysicsShapeType")
    val densityEl = XmlSupport.firstChildByTag(partEl, "Density")
    val frictionEl = XmlSupport.firstChildByTag(partEl, "Friction")
    val restitutionEl = XmlSupport.firstChildByTag(partEl, "Restitution")
    val gravityEl = XmlSupport.firstChildByTag(partEl, "GravityMultiplier")
        ?: XmlSupport.firstChildByTag(partEl, "GravityModifier")
    if (shapeEl == null && densityEl == null && frictionEl == null && restitutionEl == null && gravityEl == null) {
        return null
    }
    val shapeType = shapeEl?.textContent?.trim()?.toIntOrNull() ?: ObjectPhysicsData.PHYSICS_SHAPE_PRIM
    val density = densityEl?.textContent?.trim()?.toFloatOrNull()?.takeIf { it.isFinite() }
        ?: ObjectPhysicsData.DEFAULT_DENSITY
    val friction = frictionEl?.textContent?.trim()?.toFloatOrNull()?.takeIf { it.isFinite() }
        ?: ObjectPhysicsData.DEFAULT_FRICTION
    val restitution = restitutionEl?.textContent?.trim()?.toFloatOrNull()?.takeIf { it.isFinite() }
        ?: ObjectPhysicsData.DEFAULT_RESTITUTION
    val gravity = gravityEl?.textContent?.trim()?.toFloatOrNull()?.takeIf { it.isFinite() }
        ?: ObjectPhysicsData.DEFAULT_GRAVITY_MULTIPLIER
    return ObjectPhysicsData(
        physicsShapeType = shapeType,
        density = density,
        friction = friction,
        restitution = restitution,
        gravityMultiplier = gravity,
    ).clamped()
}

internal fun appendInspectInfoXml(sb: StringBuilder, inspectInfo: ObjectInspectInfo?) {
    if (inspectInfo == null) return
    sb.append("<CreatorID><Guid>").append(inspectInfo.creatorId ?: ZERO_UUID).append("</Guid></CreatorID>")
    sb.append("<OwnerID><Guid>").append(inspectInfo.ownerId ?: ZERO_UUID).append("</Guid></OwnerID>")
    sb.append("<GroupID><Guid>").append(inspectInfo.groupId ?: ZERO_UUID).append("</Guid></GroupID>")
    sb.append("<LastOwnerID><Guid>").append(inspectInfo.lastOwnerId ?: ZERO_UUID).append("</Guid></LastOwnerID>")
    sb.append("<BaseMask>").append(inspectInfo.baseMask).append("</BaseMask>")
    sb.append("<OwnerMask>").append(inspectInfo.ownerMask).append("</OwnerMask>")
    sb.append("<GroupMask>").append(inspectInfo.groupMask).append("</GroupMask>")
    sb.append("<EveryoneMask>").append(inspectInfo.everyoneMask).append("</EveryoneMask>")
    sb.append("<NextOwnerMask>").append(inspectInfo.nextOwnerMask).append("</NextOwnerMask>")
    sb.append("<ObjectSaleType>").append(inspectInfo.saleType).append("</ObjectSaleType>")
    sb.append("<SalePrice>").append(inspectInfo.salePrice).append("</SalePrice>")
    sb.append("<Description>").append(escapeXmlValue(inspectInfo.description)).append("</Description>")
    sb.append("<TouchName>").append(escapeXmlValue(inspectInfo.touchName)).append("</TouchName>")
    sb.append("<SitName>").append(escapeXmlValue(inspectInfo.sitName)).append("</SitName>")
    sb.append("<CreationDate>").append(inspectInfo.creationDate).append("</CreationDate>")
}

internal fun parseInspectInfoXml(partEl: Element, fullId: UUID, name: String): ObjectInspectInfo? {
    val hasAny = INSPECT_XML_TAGS.any { XmlSupport.firstChildByTag(partEl, it) != null }
    if (!hasAny) return null
    val saleType = (
        parseChildInt(partEl, "ObjectSaleType")
            ?: parseChildInt(partEl, "SaleType")
            ?: 0
        ).coerceAtLeast(0)
    val salePrice = (parseChildInt(partEl, "SalePrice") ?: 0).coerceAtLeast(0)
    return ObjectInspectInfo(
        objectId = fullId,
        creatorId = parseNonZeroGuid(partEl, "CreatorID"),
        ownerId = parseNonZeroGuid(partEl, "OwnerID"),
        groupId = parseNonZeroGuid(partEl, "GroupID"),
        lastOwnerId = parseNonZeroGuid(partEl, "LastOwnerID"),
        baseMask = parseChildLong(partEl, "BaseMask") ?: 0L,
        ownerMask = parseChildLong(partEl, "OwnerMask") ?: 0L,
        groupMask = parseChildLong(partEl, "GroupMask") ?: 0L,
        everyoneMask = parseChildLong(partEl, "EveryoneMask") ?: 0L,
        nextOwnerMask = parseChildLong(partEl, "NextOwnerMask") ?: 0L,
        saleType = saleType,
        salePrice = salePrice,
        name = name,
        description = parseChildText(partEl, "Description").orEmpty(),
        touchName = parseChildText(partEl, "TouchName").orEmpty(),
        sitName = parseChildText(partEl, "SitName").orEmpty(),
        creationDate = parseChildLong(partEl, "CreationDate") ?: 0L,
    )
}

internal fun appendTaskInventoryXml(sb: StringBuilder, taskInventory: List<TaskInventoryItem>) {
    if (taskInventory.isEmpty()) return
    sb.append("<TaskInventory>")
    for (item in taskInventory) {
        sb.append("<TaskInventoryItem>")
        sb.append("<AssetID><Guid>").append(item.assetId ?: ZERO_UUID).append("</Guid></AssetID>")
        sb.append("<BasePermissions>").append(item.baseMask).append("</BasePermissions>")
        sb.append("<CreationDate>").append(item.creationDate).append("</CreationDate>")
        sb.append("<CreatorID><Guid>").append(item.creatorId ?: ZERO_UUID).append("</Guid></CreatorID>")
        sb.append("<Description>").append(escapeXmlValue(item.description)).append("</Description>")
        sb.append("<EveryonePermissions>").append(item.everyoneMask).append("</EveryonePermissions>")
        sb.append("<Flags>").append(item.flags).append("</Flags>")
        sb.append("<GroupID><Guid>").append(item.groupId ?: ZERO_UUID).append("</Guid></GroupID>")
        sb.append("<GroupPermissions>").append(item.groupMask).append("</GroupPermissions>")
        sb.append("<InvType>").append(item.invType).append("</InvType>")
        sb.append("<ItemID><Guid>").append(item.itemId).append("</Guid></ItemID>")
        sb.append("<OldItemID><Guid>").append(item.itemId).append("</Guid></OldItemID>")
        sb.append("<LastOwnerID><Guid>").append(item.lastOwnerId ?: ZERO_UUID).append("</Guid></LastOwnerID>")
        sb.append("<Name>").append(escapeXmlValue(item.name)).append("</Name>")
        sb.append("<NextPermissions>").append(item.nextOwnerMask).append("</NextPermissions>")
        sb.append("<OwnerID><Guid>").append(item.ownerId ?: ZERO_UUID).append("</Guid></OwnerID>")
        sb.append("<CurrentPermissions>").append(item.ownerMask).append("</CurrentPermissions>")
        sb.append("<ParentID><Guid>").append(item.parentId).append("</Guid></ParentID>")
        sb.append("<ParentPartID><Guid>").append(item.parentId).append("</Guid></ParentPartID>")
        sb.append("<PermsGranter><Guid>").append(ZERO_UUID).append("</Guid></PermsGranter>")
        sb.append("<PermsMask>0</PermsMask>")
        sb.append("<Type>").append(item.assetType).append("</Type>")
        sb.append("<OwnerChanged>false</OwnerChanged>")
        sb.append("<SaleType>").append(item.saleType).append("</SaleType>")
        sb.append("<SalePrice>").append(item.salePrice).append("</SalePrice>")
        sb.append("<GroupOwned>").append(item.groupOwned).append("</GroupOwned>")
        sb.append("</TaskInventoryItem>")
    }
    sb.append("</TaskInventory>")
}

internal fun parseTaskInventoryXml(partEl: Element, defaultParentId: UUID): List<TaskInventoryItem> {
    val invEl = XmlSupport.firstChildByTag(partEl, "TaskInventory") ?: return emptyList()
    val items = ArrayList<TaskInventoryItem>()
    for (itemEl in XmlSupport.childElements(invEl)) {
        if (itemEl.tagName != "TaskInventoryItem") continue
        val itemId = parseNonZeroGuid(itemEl, "ItemID") ?: UUID.randomUUID()
        val parentId = parseNonZeroGuid(itemEl, "ParentID")
            ?: parseNonZeroGuid(itemEl, "ParentPartID")
            ?: defaultParentId
        val assetId = parseNonZeroGuid(itemEl, "AssetID")
        val name = parseChildText(itemEl, "Name").orEmpty()
        val description = parseChildText(itemEl, "Description").orEmpty()
        val assetType = parseChildInt(itemEl, "Type") ?: 0
        val invType = parseChildInt(itemEl, "InvType") ?: 0
        val flags = parseChildLong(itemEl, "Flags") ?: 0L
        val ownerMask = parseChildLong(itemEl, "CurrentPermissions") ?: 0L
        val nextOwnerMask = parseChildLong(itemEl, "NextPermissions") ?: 0L
        val ownerId = parseNonZeroGuid(itemEl, "OwnerID")
        val baseMask = parseChildLong(itemEl, "BasePermissions") ?: 0L
        val groupMask = parseChildLong(itemEl, "GroupPermissions") ?: 0L
        val everyoneMask = parseChildLong(itemEl, "EveryonePermissions") ?: 0L
        val groupId = parseNonZeroGuid(itemEl, "GroupID")
        val creatorId = parseNonZeroGuid(itemEl, "CreatorID")
        val lastOwnerId = parseNonZeroGuid(itemEl, "LastOwnerID")
        val saleType = (parseChildInt(itemEl, "SaleType") ?: 0).coerceAtLeast(0)
        val salePrice = (parseChildInt(itemEl, "SalePrice") ?: 0).coerceAtLeast(0)
        val creationDate = parseChildInt(itemEl, "CreationDate") ?: 0
        val groupOwned = parseChildText(itemEl, "GroupOwned")?.trim().equals("true", ignoreCase = true)
        items += TaskInventoryItem(
            itemId = itemId,
            parentId = parentId,
            assetId = assetId,
            name = name,
            description = description,
            assetType = assetType,
            invType = invType,
            flags = flags,
            ownerMask = ownerMask,
            nextOwnerMask = nextOwnerMask,
            ownerId = ownerId,
            baseMask = baseMask,
            groupMask = groupMask,
            everyoneMask = everyoneMask,
            groupId = groupId,
            creatorId = creatorId,
            lastOwnerId = lastOwnerId,
            saleType = saleType,
            salePrice = salePrice,
            creationDate = creationDate,
            groupOwned = groupOwned,
        )
    }
    return items
}

internal fun appendMediaXml(sb: StringBuilder, mediaEntries: List<MediaEntry?>) {
    if (mediaEntries.isEmpty()) return
    val llsdPayload = mediaEntries.map { it?.let(ObjectMedia::serializeEntry) }
    val llsdXml = Llsd.toXml(llsdPayload).removePrefix(LLSD_XML_PROLOG)
    sb.append("<Media>").append(escapeXmlValue(llsdXml)).append("</Media>")
}

internal fun parseMediaXml(shapeEl: Element?, partEl: Element): List<MediaEntry?> {
    val mediaEl = XmlSupport.firstChildByTag(shapeEl, "Media")
        ?: XmlSupport.firstChildByTag(partEl, "Media")
        ?: return emptyList()
    val inlineLlsdEl = XmlSupport.firstChildByTag(mediaEl, "llsd")
    val parsed: Any? = if (inlineLlsdEl != null) {
        parseLlsdRootElement(inlineLlsdEl)
    } else {
        val raw = mediaEl.textContent?.trim().orEmpty()
        if (raw.isEmpty()) return emptyList()
        runCatching { Llsd.parseXml(raw) }.getOrNull()
    }
    val list = parsed.asLlsdList() ?: return emptyList()
    return list.map { item -> item.asLlsdMap()?.let(ObjectMedia::parseEntry) }
}

internal fun appendDynAttrsXml(
    sb: StringBuilder,
    faceMaterialOverrides: Map<Int, MaterialOverride>,
    faceLegacyMaterials: Map<Int, LegacyMaterial>,
) {
    if (faceMaterialOverrides.isEmpty() && faceLegacyMaterials.isEmpty()) return
    val linkpointStore = LinkedHashMap<String, Any?>()
    if (faceMaterialOverrides.isNotEmpty()) {
        val overridesMap = LinkedHashMap<String, Any?>(faceMaterialOverrides.size)
        for ((faceIdx, override) in faceMaterialOverrides.entries.sortedBy { it.key }) {
            overridesMap[faceIdx.toString()] = encodeMaterialOverrideMap(override)
        }
        linkpointStore[OAR_DYNATTRS_MATERIAL_OVERRIDES_KEY] = overridesMap
    }
    if (faceLegacyMaterials.isNotEmpty()) {
        val legacyMap = LinkedHashMap<String, Any?>(faceLegacyMaterials.size)
        for ((faceIdx, legacy) in faceLegacyMaterials.entries.sortedBy { it.key }) {
            legacyMap[faceIdx.toString()] = LegacyMaterialCodec.encodeMaterialMap(legacy)
        }
        linkpointStore[OAR_DYNATTRS_LEGACY_MATERIALS_KEY] = legacyMap
    }
    val dynAttrsRoot = mapOf(OAR_DYNATTRS_NAMESPACE to linkpointStore)
    val llsdBody = Llsd.toXml(dynAttrsRoot).removePrefix(LLSD_XML_PROLOG)
    sb.append("<DynAttrs>").append(llsdBody).append("</DynAttrs>")
}

internal fun parseDynAttrsXml(partEl: Element): Pair<Map<Int, MaterialOverride>, Map<Int, LegacyMaterial>> {
    val dynAttrsEl = XmlSupport.firstChildByTag(partEl, "DynAttrs") ?: return emptyMap<Int, MaterialOverride>() to emptyMap()
    val llsdEl = XmlSupport.firstChildByTag(dynAttrsEl, "llsd")
    val parsed: Any? = if (llsdEl != null) {
        parseLlsdRootElement(llsdEl)
    } else {
        val raw = dynAttrsEl.textContent?.trim().orEmpty()
        if (raw.isEmpty()) null else runCatching { Llsd.parseXml(raw) }.getOrNull()
    }
    val rootMap = parsed.asLlsdMap() ?: return emptyMap<Int, MaterialOverride>() to emptyMap()
    val linkpointStore = rootMap[OAR_DYNATTRS_NAMESPACE].asLlsdMap()
        ?: return emptyMap<Int, MaterialOverride>() to emptyMap()

    val overrides = LinkedHashMap<Int, MaterialOverride>()
    linkpointStore[OAR_DYNATTRS_MATERIAL_OVERRIDES_KEY].asLlsdMap()?.let { rawOverrides ->
        for ((faceKey, entryVal) in rawOverrides) {
            val faceIdx = faceKey.toIntOrNull()?.takeIf { it >= 0 } ?: continue
            val entryMap = entryVal.asLlsdMap() ?: continue
            runCatching { MaterialOverride.parse(entryMap) }.getOrNull()?.let { overrides[faceIdx] = it }
        }
    }

    val legacyMaterials = LinkedHashMap<Int, LegacyMaterial>()
    linkpointStore[OAR_DYNATTRS_LEGACY_MATERIALS_KEY].asLlsdMap()?.let { rawLegacy ->
        for ((faceKey, entryVal) in rawLegacy) {
            val faceIdx = faceKey.toIntOrNull()?.takeIf { it >= 0 } ?: continue
            val entryMap = entryVal.asLlsdMap() ?: continue
            runCatching { LegacyMaterialCodec.decodeMaterialMap(entryMap) }.getOrNull()?.let { legacyMaterials[faceIdx] = it }
        }
    }

    return overrides to legacyMaterials
}

internal fun encodeMaterialOverrideMap(override: MaterialOverride): Map<String, Any?> {
    val map = LinkedHashMap<String, Any?>()
    override.baseColor?.takeIf { it.size >= 4 }?.let { bc ->
        map["bc"] = listOf(bc[0].toDouble(), bc[1].toDouble(), bc[2].toDouble(), bc[3].toDouble())
    }
    override.emissive?.takeIf { it.size >= 3 }?.let { ec ->
        map["ec"] = listOf(ec[0].toDouble(), ec[1].toDouble(), ec[2].toDouble())
    }
    override.metallicFactor?.takeIf { it.isFinite() }?.let { map["mf"] = it.toDouble() }
    override.roughnessFactor?.takeIf { it.isFinite() }?.let { map["rf"] = it.toDouble() }
    override.alphaMode?.let { mode ->
        map["am"] = when (mode) {
            AlphaMode.OPAQUE -> 0
            AlphaMode.BLEND -> 1
            AlphaMode.MASK -> 2
        }
    }
    override.alphaCutoff?.takeIf { it.isFinite() }?.let { map["ac"] = it.toDouble() }
    override.doubleSided?.let { map["ds"] = it }
    if (override.textures.isNotEmpty()) {
        map["tex"] = override.textures
    }
    if (override.transforms.isNotEmpty()) {
        val ti = WIRE_OVERRIDE_TEXTURE_SLOTS.map { slot ->
            val xform = override.transforms[slot]
            if (xform == null || xform.isEmpty) {
                null
            } else {
                val entry = LinkedHashMap<String, Any?>()
                if (xform.offsetU != null || xform.offsetV != null) {
                    entry["o"] = listOf(xform.offsetU?.toDouble(), xform.offsetV?.toDouble())
                }
                if (xform.scaleU != null || xform.scaleV != null) {
                    entry["s"] = listOf(xform.scaleU?.toDouble(), xform.scaleV?.toDouble())
                }
                xform.rotation?.takeIf { it.isFinite() }?.let { entry["r"] = it.toDouble() }
                entry
            }
        }
        map["ti"] = ti
    }
    override.ior?.takeIf { it.isFinite() }?.let { map["ior"] = it.toDouble() }
    override.specularFactor?.takeIf { it.isFinite() }?.let { map["sf"] = it.toDouble() }
    override.specularColorFactor?.takeIf { it.size >= 3 }?.let { sc ->
        map["sc"] = listOf(sc[0].toDouble(), sc[1].toDouble(), sc[2].toDouble())
    }
    return map
}

private fun parseLlsdRootElement(llsdEl: Element): Any? {
    val firstValueEl = XmlSupport.childElements(llsdEl).firstOrNull() ?: return null
    return parseLlsdValueElement(firstValueEl)
}

private fun parseLlsdValueElement(el: Element): Any? = when (el.tagName) {
    "undef" -> null

    "boolean" -> {
        val t = el.textContent.trim()
        t == "1" || t.equals("true", ignoreCase = true)
    }

    "integer" -> el.textContent.trim().toIntOrNull() ?: 0

    "real" -> el.textContent.trim().toDoubleOrNull()?.takeIf { it.isFinite() } ?: 0.0

    "string", "uri" -> el.textContent

    "uuid" -> el.textContent.trim().let(OpenSimTarArchive::parseUuidOrNull) ?: ZERO_UUID

    "date" -> LlsdDate(el.textContent.trim())

    "binary" -> {
        val cleaned = el.textContent.filterNot { it.isWhitespace() }
        if (cleaned.isEmpty()) ByteArray(0) else runCatching { Base64.Default.decode(cleaned) }.getOrDefault(ByteArray(0))
    }

    "array" -> XmlSupport.childElements(el).map(::parseLlsdValueElement)

    "map" -> {
        val out = LinkedHashMap<String, Any?>()
        val children = XmlSupport.childElements(el)
        var i = 0
        while (i < children.size) {
            val child = children[i]
            if (child.tagName == "key" && i + 1 < children.size) {
                out[child.textContent] = parseLlsdValueElement(children[i + 1])
                i += 2
            } else {
                i++
            }
        }
        out
    }

    else -> null
}

private val INSPECT_XML_TAGS = listOf(
    "CreatorID",
    "OwnerID",
    "GroupID",
    "LastOwnerID",
    "BaseMask",
    "OwnerMask",
    "GroupMask",
    "EveryoneMask",
    "NextOwnerMask",
    "ObjectSaleType",
    "SaleType",
    "SalePrice",
    "Description",
    "TouchName",
    "SitName",
    "CreationDate",
)

private fun parseChildText(parent: Element?, tag: String): String? = XmlSupport.firstChildByTag(parent, tag)?.textContent

private fun parseChildInt(parent: Element?, tag: String): Int? = parseChildText(parent, tag)?.trim()?.toIntOrNull()

private fun parseChildLong(parent: Element?, tag: String): Long? = parseChildText(parent, tag)?.trim()?.toLongOrNull()

private fun parseNonZeroGuid(parent: Element?, tag: String): UUID? {
    val wrapper = XmlSupport.firstChildByTag(parent, tag) ?: return null
    val guidText = parseChildText(wrapper, "Guid") ?: wrapper.textContent
    return guidText?.let(OpenSimTarArchive::parseUuidOrNull)?.takeUnless { it == ZERO_UUID }
}

private fun escapeXmlValue(value: String): String = XmlSupport.escapeXml(value, escapeQuotes = true)
