package app.linkpoint.core.scene

import app.linkpoint.core.image.LocalTextureRegistry
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt

/** Appearance of one prim face, from the TextureEntry block. */
data class FaceAppearance(
    val textureId: UUID,
    /** RGBA, each 0..1. */
    val color: FloatArray,
    val repeatU: Float,
    val repeatV: Float,
    val glow: Float,
    val offsetU: Float = 0f,
    val offsetV: Float = 0f,
    val rotation: Float = 0f,
    /** The face is drawn without lighting. */
    val fullbright: Boolean = false,
    /** Legacy Blinn-Phong material hash (RenderMaterials capability), or [NULL_ID] if absent. */
    val materialId: UUID = NULL_ID,
    /** Procedural bumpiness preset (0..31, [TEM_BUMP_MASK] in material byte). */
    val bumpiness: Int = 0,
    /** Specular shininess level (0..3, [TEM_SHINY_MASK] shifted by [TEM_SHINY_SHIFT] in material byte). */
    val shininess: Int = 0,
    /** Texture mapping mode ([TEX_GEN_DEFAULT] = 0x00, [TEX_GEN_PLANAR] = 0x02, masked by [TEM_TEX_GEN_MASK]). */
    val texGen: Int = TEX_GEN_DEFAULT,
    /** Shared Media (Media on a Prim) flag ([TEM_MEDIA_MASK] in media byte). */
    val hasMedia: Boolean = false,
    /** Reserved/unknown bits in the media/texGen byte ([TEM_MEDIA_RESERVED_MASK], bits 3..7). */
    val mediaReservedFlags: Int = 0,
) {
    /** Encoded material flags byte matching Official Second Life `lltextureentry.h`. */
    val materialByte: Int
        get() = (bumpiness and TEM_BUMP_MASK) or
            (if (fullbright) (1 shl TEM_FULLBRIGHT_SHIFT) else 0) or
            ((shininess and TEM_SHINY_MASK) shl TEM_SHINY_SHIFT)

    /** Encoded media/texGen flags byte matching Official Second Life `lltextureentry.h`, preserving reserved bits. */
    val mediaFlagsByte: Int
        get() = (if (hasMedia) TEM_MEDIA_MASK else 0) or
            (texGen and TEM_TEX_GEN_MASK) or
            (mediaReservedFlags and TEM_MEDIA_RESERVED_MASK)

    override fun equals(other: Any?) = other is FaceAppearance &&
        textureId == other.textureId &&
        color.contentEquals(other.color) &&
        repeatU == other.repeatU &&
        repeatV == other.repeatV &&
        glow == other.glow &&
        offsetU == other.offsetU &&
        offsetV == other.offsetV &&
        rotation == other.rotation &&
        fullbright == other.fullbright &&
        materialId == other.materialId &&
        bumpiness == other.bumpiness &&
        shininess == other.shininess &&
        texGen == other.texGen &&
        hasMedia == other.hasMedia &&
        mediaReservedFlags == other.mediaReservedFlags

    override fun hashCode(): Int {
        var result = textureId.hashCode()
        result = 31 * result + color.contentHashCode()
        result = 31 * result + repeatU.hashCode()
        result = 31 * result + repeatV.hashCode()
        result = 31 * result + glow.hashCode()
        result = 31 * result + offsetU.hashCode()
        result = 31 * result + offsetV.hashCode()
        result = 31 * result + rotation.hashCode()
        result = 31 * result + fullbright.hashCode()
        result = 31 * result + materialId.hashCode()
        result = 31 * result + bumpiness
        result = 31 * result + shininess
        result = 31 * result + texGen
        result = 31 * result + hasMedia.hashCode()
        result = 31 * result + mediaReservedFlags
        return result
    }

    /** True when the face has a texture that must be fetched (not the null id and not the viewer's blank white texture). */
    val hasTexture: Boolean get() = textureId != NULL_ID && textureId != BLANK_ID

    companion object {
        val NULL_ID = UUID(0, 0)

        /** The grid's built-in plain white texture. */
        val BLANK_ID: UUID = UUID.fromString("5748decc-f629-461c-9a36-a35a221fe21f")

        // Official Second Life lltextureentry.h material byte masks & shifts
        const val TEM_BUMP_MASK: Int = 0x1F
        const val TEM_FULLBRIGHT_SHIFT: Int = 5
        const val TEM_SHINY_SHIFT: Int = 6
        const val TEM_SHINY_MASK: Int = 0x03

        // Official Second Life lltextureentry.h media/texGen byte masks & values
        const val TEM_MEDIA_MASK: Int = 0x01
        const val TEM_TEX_GEN_MASK: Int = 0x06
        const val TEX_GEN_DEFAULT: Int = 0x00
        const val TEX_GEN_PLANAR: Int = 0x02
        const val TEM_MEDIA_RESERVED_MASK: Int = 0xF8
    }
}

/** The per-face colours and texture ids of an object. Faces without an exception use [default]. */
class TextureEntry(val default: FaceAppearance, private val faces: Map<Int, FaceAppearance>) {
    fun face(i: Int): FaceAppearance = faces[i] ?: default
    val explicitFaces: Set<Int> get() = faces.keys

    fun withFace(faceIndex: Int, appearance: FaceAppearance): TextureEntry = if (faceIndex < 0) copyWithDefault(appearance) else TextureEntry(default, faces + (faceIndex to appearance))

    fun copyWithDefault(newDefault: FaceAppearance, clearExplicit: Boolean = false): TextureEntry = TextureEntry(newDefault, if (clearExplicit) emptyMap() else faces)

    override fun equals(other: Any?): Boolean = this === other ||
        (other is TextureEntry && default == other.default && faces == other.faces)

    override fun hashCode(): Int = 31 * default.hashCode() + faces.hashCode()

    /** Serialize to Second Life's compact bitfield-run TextureEntry wire encoding (inverse of [parse]). */
    fun serialize(): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        fun writeUuid(u: UUID) {
            for (s in 56 downTo 0 step 8) out.write(((u.mostSignificantBits ushr s) and 0xFF).toInt())
            for (s in 56 downTo 0 step 8) out.write(((u.leastSignificantBits ushr s) and 0xFF).toInt())
        }
        fun writeFloat(v: Float) {
            val bits = v.toBits()
            out.write(bits and 0xFF)
            out.write((bits ushr 8) and 0xFF)
            out.write((bits ushr 16) and 0xFF)
            out.write((bits ushr 24) and 0xFF)
        }
        fun roundOrZero(v: Float): Int = if (v.isNaN()) 0 else v.roundToInt()
        fun writeColor(c: FloatArray) {
            for (i in 0 until 4) {
                val inv = (255 - roundOrZero((c.getOrNull(i) ?: 1f).coerceIn(0f, 1f) * 255f)).coerceIn(0, 255)
                out.write(inv)
            }
        }
        fun writeS16(v: Int) {
            out.write(v and 0xFF)
            out.write((v ushr 8) and 0xFF)
        }
        fun writeU16(v: Int) = writeS16(v)
        fun writeBitfield(mask: Long) {
            if (mask == 0L) {
                out.write(0)
                return
            }
            val bytes = ArrayList<Int>()
            var rem = mask
            while (rem != 0L) {
                bytes += (rem and 0x7FL).toInt()
                rem = rem ushr 7
            }
            for (i in bytes.size - 1 downTo 0) {
                val b = bytes[i] or (if (i > 0) 0x80 else 0)
                out.write(b)
            }
        }
        fun <T> writeSection(
            defVal: T,
            faceGetter: (FaceAppearance) -> T,
            equalFn: (T, T) -> Boolean,
            writeFn: (T) -> Unit,
        ) {
            writeFn(defVal)
            val buckets = LinkedHashMap<Any, Pair<T, Long>>()
            for ((idx, fa) in faces) {
                if (idx !in 0..63) continue
                val v = faceGetter(fa)
                if (!equalFn(v, defVal)) {
                    val existing = buckets.entries.firstOrNull { equalFn(it.value.first, v) }
                    if (existing != null) {
                        buckets[existing.key] = existing.value.first to (existing.value.second or (1L shl idx))
                    } else {
                        buckets[idx] = v to (1L shl idx)
                    }
                }
            }
            for ((v, mask) in buckets.values) {
                writeBitfield(mask)
                writeFn(v)
            }
            out.write(0)
        }

        writeSection(default.textureId, { it.textureId }, { a, b -> a == b }, ::writeUuid)
        writeSection(default.color, { it.color }, { a, b -> a.contentEquals(b) }, ::writeColor)
        writeSection(default.repeatU, { it.repeatU }, { a, b -> a == b }, ::writeFloat)
        writeSection(default.repeatV, { it.repeatV }, { a, b -> a == b }, ::writeFloat)
        writeSection(default.offsetU, { it.offsetU }, { a, b -> abs(a - b) < 1e-4f }) { v ->
            writeS16(roundOrZero(v.coerceIn(-1f, 1f) * 32767f))
        }
        writeSection(default.offsetV, { it.offsetV }, { a, b -> abs(a - b) < 1e-4f }) { v ->
            writeS16(roundOrZero(v.coerceIn(-1f, 1f) * 32767f))
        }
        writeSection(default.rotation, { it.rotation }, { a, b -> abs(a - b) < 1e-4f }) { v ->
            val twoPi = (2.0 * PI).toFloat()
            val norm = ((v % twoPi) + twoPi) % twoPi
            writeU16(roundOrZero(norm / twoPi * 32768f).coerceIn(0, 65535))
        }
        writeSection(default.materialByte, { it.materialByte }, { a, b -> a == b }) { matByte ->
            out.write(matByte and 0xFF)
        }
        // Media & texGen flags section
        writeSection(default.mediaFlagsByte, { it.mediaFlagsByte }, { a, b -> a == b }) { mediaByte ->
            out.write(mediaByte and 0xFF)
        }
        // Glow section
        writeSection(default.glow, { it.glow }, { a, b -> abs(a - b) < 1f / 510f }) { g ->
            out.write(roundOrZero(g.coerceIn(0f, 1f) * 255f).coerceIn(0, 255))
        }
        // Trailing legacy Blinn-Phong materialId hash section (16 bytes per face); omitted when all faces are null.
        if (default.materialId != FaceAppearance.NULL_ID || faces.values.any { it.materialId != FaceAppearance.NULL_ID }) {
            writeSection(default.materialId, { it.materialId }, { a, b -> a == b }, ::writeUuid)
        }
        return out.toByteArray()
    }

    companion object {
        /** Returns null when the block is too short to hold a texture entry (some updates send none). */
        fun parse(data: ByteArray, start: Int = 0, length: Int = data.size - start): TextureEntry? {
            if (length < 16) return null
            val end = start + length
            var pos = start
            fun more() = pos < end

            // Each section: a default value, then (face bitfield, value) pairs until a zero bitfield.
            fun <T> section(size: Int, read: (Int) -> T): Pair<T, Map<Int, T>> {
                if (pos + size > end) throw IllegalArgumentException("Truncated texture entry")
                val default = read(pos)
                pos += size
                val map = HashMap<Int, T>()
                while (more()) {
                    var bits = 0L
                    var count = 0
                    var b: Int
                    do {
                        if (pos >= end) return default to map
                        b = data[pos++].toInt() and 0xFF
                        bits = (bits shl 7) or (b and 0x7F).toLong()
                        count += 7
                    } while (b and 0x80 != 0)
                    if (bits == 0L) break
                    if (pos + size > end) throw IllegalArgumentException("Truncated texture entry")
                    val v = read(pos)
                    pos += size
                    for (face in 0 until minOf(count, 64)) if (bits and (1L shl face) != 0L) map[face] = v
                }
                return default to map
            }

            fun uuidAt(p: Int): UUID {
                var msb = 0L
                var lsb = 0L
                for (i in 0 until 8) msb = (msb shl 8) or (data[p + i].toLong() and 0xFF)
                for (i in 8 until 16) lsb = (lsb shl 8) or (data[p + i].toLong() and 0xFF)
                return UUID(msb, lsb)
            }
            fun floatAt(p: Int) = Float.fromBits(
                (data[p].toInt() and 0xFF) or ((data[p + 1].toInt() and 0xFF) shl 8) or ((data[p + 2].toInt() and 0xFF) shl 16) or ((data[p + 3].toInt() and 0xFF) shl 24),
            )

            val textures = section(16, ::uuidAt)
            // Colours are stored inverted: 255 means 0.
            val colors = section(4) { p -> FloatArray(4) { i -> (255 - (data[p + i].toInt() and 0xFF)) / 255f } }
            val repU = section(4, ::floatAt)
            val repV = section(4, ::floatAt)
            fun s16(p: Int) = ((data[p].toInt() and 0xFF) or (data[p + 1].toInt() shl 8)).toShort().toInt()
            val offU = section(2) { p -> s16(p) / 32767f }
            val offV = section(2) { p -> s16(p) / 32767f }
            val rot = section(2) { p -> ((data[p].toInt() and 0xFF) or ((data[p + 1].toInt() and 0xFF) shl 8)) / 32768f * (2f * PI.toFloat()) }
            val mat = section(1) { p -> data[p].toInt() and 0xFF }
            val media = section(1) { p -> data[p].toInt() and 0xFF }
            val glow = if (more()) section(1) { p -> (data[p].toInt() and 0xFF) / 255f } else 0f to emptyMap()
            val materialIds = if (pos + 16 <= end) section(16, ::uuidAt) else FaceAppearance.NULL_ID to emptyMap()

            fun buildFace(
                textureId: UUID,
                color: FloatArray,
                repeatU: Float,
                repeatV: Float,
                glowVal: Float,
                offsetU: Float,
                offsetV: Float,
                rotation: Float,
                matByte: Int,
                mediaByte: Int,
                materialId: UUID,
            ): FaceAppearance = FaceAppearance(
                textureId = textureId,
                color = color,
                repeatU = repeatU,
                repeatV = repeatV,
                glow = glowVal,
                offsetU = offsetU,
                offsetV = offsetV,
                rotation = rotation,
                fullbright = (matByte and (1 shl FaceAppearance.TEM_FULLBRIGHT_SHIFT)) != 0,
                materialId = materialId,
                bumpiness = matByte and FaceAppearance.TEM_BUMP_MASK,
                shininess = (matByte ushr FaceAppearance.TEM_SHINY_SHIFT) and FaceAppearance.TEM_SHINY_MASK,
                texGen = mediaByte and FaceAppearance.TEM_TEX_GEN_MASK,
                hasMedia = (mediaByte and FaceAppearance.TEM_MEDIA_MASK) != 0,
                mediaReservedFlags = mediaByte and FaceAppearance.TEM_MEDIA_RESERVED_MASK,
            )

            val default = buildFace(
                textureId = textures.first,
                color = colors.first,
                repeatU = repU.first,
                repeatV = repV.first,
                glowVal = glow.first,
                offsetU = offU.first,
                offsetV = offV.first,
                rotation = rot.first,
                matByte = mat.first,
                mediaByte = media.first,
                materialId = materialIds.first,
            )
            val all = HashSet<Int>().apply {
                addAll(textures.second.keys)
                addAll(colors.second.keys)
                addAll(repU.second.keys)
                addAll(repV.second.keys)
                addAll(glow.second.keys)
                addAll(offU.second.keys)
                addAll(offV.second.keys)
                addAll(rot.second.keys)
                addAll(mat.second.keys)
                addAll(media.second.keys)
                addAll(materialIds.second.keys)
            }
            val faces = all.associateWith { f ->
                buildFace(
                    textureId = textures.second[f] ?: textures.first,
                    color = colors.second[f] ?: colors.first,
                    repeatU = repU.second[f] ?: repU.first,
                    repeatV = repV.second[f] ?: repV.first,
                    glowVal = glow.second[f] ?: glow.first,
                    offsetU = offU.second[f] ?: offU.first,
                    offsetV = offV.second[f] ?: offV.first,
                    rotation = rot.second[f] ?: rot.first,
                    matByte = mat.second[f] ?: mat.first,
                    mediaByte = media.second[f] ?: media.first,
                    materialId = materialIds.second[f] ?: materialIds.first,
                )
            }
            return TextureEntry(default, faces)
        }
    }
}

/**
 * Structured set of refreshable server asset UUIDs referenced by an entity (avatar + worn
 * attachments, attachment linkset, or world linkset) for targeted texture and material refresh.
 */
data class EntityRefreshResources(
    val textureIds: Set<UUID>,
    val gltfMaterialIds: Set<UUID>,
    val legacyMaterialIds: Set<UUID>,
) {
    /** True when no refreshable server textures or material assets were collected. */
    val isEmpty: Boolean
        get() = textureIds.isEmpty() && gltfMaterialIds.isEmpty() && legacyMaterialIds.isEmpty()
}

/**
 * Collect all unique, fetchable server texture UUIDs, glTF PBR material asset UUIDs, and
 * legacy Blinn-Phong material UUIDs referenced by [target]:
 * - For an avatar (`target.isAvatar`): collects the avatar's baked/appearance textures plus
 *   every worn attachment linkset (resolving Bakes on Mesh sentinels via [AvatarAppearanceResolver]).
 * - For an attachment prim: collects all members of its attachment linkset (resolving BoM
 *   sentinels against its owning avatar).
 * - For a world object: collects all members of its linkset (`root(target) ?: target`).
 *
 * Includes per-face PBR override textures (`overridesFor`), cached glTF material textures
 * (`GltfMaterial.textures`, `specularTextureId`, `specularColorTextureId`), and cached legacy
 * material maps (`LegacyMaterial.normMap`, `LegacyMaterial.specMap`). Every collected texture
 * UUID is routed through [AvatarAppearanceResolver.resolveFaceTexture] so PBR-only BoM sentinels
 * resolve to the owning avatar's baked textures.
 *
 * Skips `UUID(0, 0)`, [FaceAppearance.BLANK_ID], synthetic [LocalTextureRegistry] texture or
 * material UUIDs, invisible sentinels, and unresolved BoM sentinels.
 */
fun SceneStore.collectEntityRefreshResources(
    target: SimObject,
    peekGltfMaterial: (UUID) -> GltfMaterial? = { null },
    peekLegacyMaterial: (UUID) -> LegacyMaterial? = { null },
): EntityRefreshResources {
    val textureIds = LinkedHashSet<UUID>()
    val gltfMaterialIds = LinkedHashSet<UUID>()
    val legacyMaterialIds = LinkedHashSet<UUID>()

    fun addTextureIfRefreshable(
        id: UUID?,
        hasOwnerAvatar: Boolean = false,
        ownerState: AvatarAppearanceState? = null,
        ownerAvatarTextures: TextureEntry? = null,
    ) {
        if (id == null || id == FaceAppearance.NULL_ID || id == FaceAppearance.BLANK_ID) return
        if (LocalTextureRegistry.isLocalTextureId(id)) return
        val resolved = AvatarAppearanceResolver.resolveFaceTexture(
            id = id,
            hasOwnerAvatar = hasOwnerAvatar,
            state = ownerState,
            avatarObjectTextures = ownerAvatarTextures,
        ).textureId ?: return
        if (resolved == FaceAppearance.NULL_ID || resolved == FaceAppearance.BLANK_ID) return
        if (LocalTextureRegistry.isLocalTextureId(resolved)) return
        val _ = textureIds.add(resolved)
    }

    fun isSentinelMaterialId(id: UUID): Boolean = id == FaceAppearance.NULL_ID ||
        id == FaceAppearance.BLANK_ID ||
        AvatarTextureSlots.isInvisibleTexture(id) ||
        AvatarTextureSlots.isBomSentinel(id) ||
        id == AvatarTextureSlots.IMG_DEFAULT_AVATAR

    fun collectLegacyMaterial(
        materialId: UUID,
        hasOwnerAvatar: Boolean,
        ownerState: AvatarAppearanceState?,
        ownerAvatarTextures: TextureEntry?,
    ) {
        if (isSentinelMaterialId(materialId)) return
        if (LocalTextureRegistry.isLocalTextureId(materialId)) return
        if (!legacyMaterialIds.add(materialId)) return
        val legacy = peekLegacyMaterial(materialId) ?: return
        addTextureIfRefreshable(legacy.normMap, hasOwnerAvatar, ownerState, ownerAvatarTextures)
        addTextureIfRefreshable(legacy.specMap, hasOwnerAvatar, ownerState, ownerAvatarTextures)
    }

    fun collectTextureEntry(
        te: TextureEntry?,
        hasOwnerAvatar: Boolean,
        ownerState: AvatarAppearanceState?,
        ownerAvatarTextures: TextureEntry?,
    ) {
        if (te == null) return
        addTextureIfRefreshable(te.default.textureId, hasOwnerAvatar, ownerState, ownerAvatarTextures)
        collectLegacyMaterial(te.default.materialId, hasOwnerAvatar, ownerState, ownerAvatarTextures)
        for (faceIdx in te.explicitFaces) {
            val face = te.face(faceIdx)
            addTextureIfRefreshable(face.textureId, hasOwnerAvatar, ownerState, ownerAvatarTextures)
            collectLegacyMaterial(face.materialId, hasOwnerAvatar, ownerState, ownerAvatarTextures)
        }
    }

    fun collectPrim(
        prim: SimObject,
        hasOwnerAvatar: Boolean,
        ownerState: AvatarAppearanceState?,
        ownerAvatarTextures: TextureEntry?,
    ) {
        collectTextureEntry(prim.textures, hasOwnerAvatar, ownerState, ownerAvatarTextures)
        prim.sculpt?.takeIf { it.kind == SculptKind.SCULPT }?.let { addTextureIfRefreshable(it.assetId) }
        prim.lightImage?.let { addTextureIfRefreshable(it.texture) }
        prim.particles?.let { addTextureIfRefreshable(it.textureId) }
        for (mediaId in prim.mediaTextureIds) {
            addTextureIfRefreshable(mediaId)
        }
        overridesFor(prim.localId)?.values?.forEach { override ->
            for (texId in override.textures) {
                addTextureIfRefreshable(texId, hasOwnerAvatar, ownerState, ownerAvatarTextures)
            }
        }
        for (materialId in prim.materialIds) {
            if (isSentinelMaterialId(materialId)) continue
            if (LocalTextureRegistry.isLocalTextureId(materialId)) continue
            if (!gltfMaterialIds.add(materialId)) continue
            val gltf = peekGltfMaterial(materialId) ?: continue
            for (texId in gltf.textures.values) {
                addTextureIfRefreshable(texId, hasOwnerAvatar, ownerState, ownerAvatarTextures)
            }
            addTextureIfRefreshable(gltf.specularTextureId, hasOwnerAvatar, ownerState, ownerAvatarTextures)
            addTextureIfRefreshable(gltf.specularColorTextureId, hasOwnerAvatar, ownerState, ownerAvatarTextures)
        }
    }

    if (target.isAvatar) {
        val avatarState = avatarAppearance(target.fullId)
        collectTextureEntry(avatarState?.textures, hasOwnerAvatar = true, ownerState = avatarState, ownerAvatarTextures = target.textures)
        collectTextureEntry(target.textures, hasOwnerAvatar = true, ownerState = avatarState, ownerAvatarTextures = target.textures)
        val attachmentRoots = childrenByParent[target.localId]
        if (attachmentRoots != null) {
            val attachments = ArrayList<SimObject>(16)
            for (rid in attachmentRoots) {
                val attRoot = objects[rid] ?: continue
                collectLinksetSubtree(attRoot, attachments)
            }
            for (att in attachments) {
                collectPrim(att, hasOwnerAvatar = true, ownerState = avatarState, ownerAvatarTextures = target.textures)
            }
        }
        return EntityRefreshResources(
            textureIds = textureIds,
            gltfMaterialIds = gltfMaterialIds,
            legacyMaterialIds = legacyMaterialIds,
        )
    }

    val attachRoot = attachmentRoot(target)
    if (attachRoot != null) {
        val ownerAvatar = objects[attachRoot.parentId]?.takeIf { it.isAvatar }
        val ownerState = ownerAvatar?.fullId?.let { avatarAppearance(it) }
        for (member in members(attachRoot)) {
            collectPrim(
                prim = member,
                hasOwnerAvatar = ownerAvatar != null,
                ownerState = ownerState,
                ownerAvatarTextures = ownerAvatar?.textures,
            )
        }
        return EntityRefreshResources(
            textureIds = textureIds,
            gltfMaterialIds = gltfMaterialIds,
            legacyMaterialIds = legacyMaterialIds,
        )
    }

    val linksetRoot = root(target) ?: target
    for (member in members(linksetRoot)) {
        collectPrim(member, hasOwnerAvatar = false, ownerState = null, ownerAvatarTextures = null)
    }
    return EntityRefreshResources(
        textureIds = textureIds,
        gltfMaterialIds = gltfMaterialIds,
        legacyMaterialIds = legacyMaterialIds,
    )
}

/**
 * Collect all unique, fetchable server texture UUIDs referenced by [target]:
 * - For an avatar (`target.isAvatar`): collects the avatar's baked/appearance textures plus
 *   every worn attachment linkset (resolving Bakes on Mesh sentinels via [AvatarAppearanceResolver]).
 * - For an attachment prim: collects all members of its attachment linkset (resolving BoM
 *   sentinels against its owning avatar).
 * - For a world object: collects all members of its linkset (`root(target) ?: target`).
 *
 * Skips `UUID(0, 0)`, [FaceAppearance.BLANK_ID], synthetic [LocalTextureRegistry] UUIDs,
 * invisible sentinels, and unresolved BoM sentinels.
 */
fun SceneStore.collectEntityTextureIds(target: SimObject): Set<UUID> = collectEntityRefreshResources(target).textureIds
