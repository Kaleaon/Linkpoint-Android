package app.linkpoint.core.scene

import app.linkpoint.core.net.Received
import java.util.concurrent.ConcurrentHashMap

/**
 * The objects of the current region as the simulator described them. Pure state: it neither
 * draws nor talks to the network. [version] changes whenever the set or any object changes.
 */
class SceneStore {
    private val objects = ConcurrentHashMap<Long, SimObject>()
    @Volatile var version: Long = 0; private set

    val size: Int get() = objects.size
    fun get(localId: Long): SimObject? = objects[localId]
    fun snapshot(): List<SimObject> = objects.values.toList()
    /** Iterate live scene objects without allocating a snapshot list copy. */
    fun forEachObject(action: (SimObject) -> Unit) {
        for (obj in objects.values) action(obj)
    }
    /** Objects that currently have a sound, without copying the whole scene (called several times a second). */
    fun withSound(): List<SimObject> = objects.values.filter { it.sound != null }
    /** The object with this full id (e.g. our own avatar), without copying the whole scene. */
    fun findByFullId(id: java.util.UUID): SimObject? = objects.values.firstOrNull { it.fullId == id }

    /** Update an object's [SimObject.ownerId] once learned via `ObjectPropertiesFamily`. */
    fun applyObjectOwner(fullId: java.util.UUID, ownerId: java.util.UUID) {
        val existing = findByFullId(fullId) ?: return
        if (existing.ownerId == ownerId) return
        objects.computeIfPresent(existing.localId) { _, obj -> obj.copy(ownerId = ownerId) }
        version++
    }

    /** Apply an optimistic local edit (shape, texture entry, flags, transform) to [localId] and bump [version]. */
    fun updateObjectLocal(localId: Long, transform: (SimObject) -> SimObject) {
        if (objects.computeIfPresent(localId) { _, obj -> transform(obj) } != null) {
            version++
        }
    }

    fun clear() { objects.clear(); overrides.clear(); pendingMedia.clear(); avatarStates.clear(); version++ }
    internal fun putForTest(obj: SimObject) { objects[obj.localId] = obj; version++ }

    /**
     * Per-avatar appearance and animation state, keyed by avatar full UUID.
     * Kept separate from [objects] because `AvatarAppearance` / `AvatarAnimation`
     * can arrive before or after the avatar's `ObjectUpdate`.
     */
    private val avatarStates = ConcurrentHashMap<java.util.UUID, AvatarAppearanceState>()

    /** The latest appearance and animation state for [avatarId], or null when none has arrived. */
    fun avatarAppearance(avatarId: java.util.UUID?): AvatarAppearanceState? =
        if (avatarId == null) null else avatarStates[avatarId]

    /** Apply one `AvatarAppearance` (Low 158) update and bump [version]. */
    fun applyAvatarAppearance(
        avatarId: java.util.UUID,
        textureEntryBytes: ByteArray,
        visualParams: ByteArray,
        appearanceVersion: Int,
        cofVersion: Int,
        hoverHeight: Vec3,
    ) {
        val parsedTe = runCatching { TextureEntry.parse(textureEntryBytes) }.getOrNull()
        avatarStates.compute(avatarId) { _, prev ->
            val nextRev = (prev?.revision ?: 0L) + 1L
            val mergedTe = AvatarAppearanceResolver.mergeTextureEntries(
                previous = prev?.textures,
                incoming = parsedTe,
                authoritative = true,
            )
            (prev ?: AvatarAppearanceState(avatarId)).copy(
                textures = mergedTe,
                visualParams = if (visualParams.isNotEmpty()) visualParams.copyOf() else (prev?.visualParams ?: ByteArray(0)),
                appearanceVersion = appearanceVersion,
                cofVersion = cofVersion,
                hoverHeight = hoverHeight,
                revision = nextRev,
            )
        }
        version++
    }

    /** Apply one `AvatarAnimation` (High 20) update and bump [version] when the active set changes. */
    fun applyAvatarAnimation(avatarId: java.util.UUID, animations: List<java.util.UUID>) {
        var changed = false
        avatarStates.compute(avatarId) { _, prev ->
            if (prev != null && prev.animations == animations) {
                prev
            } else {
                changed = true
                (prev ?: AvatarAppearanceState(avatarId)).copy(
                    animations = animations.toList(),
                    revision = (prev?.revision ?: 0L) + 1L,
                )
            }
        }
        if (changed) version++
    }

    /**
     * Per-face media (ObjectMedia cap response) for objects not yet known —
     * applied when the Full update arrives, like the material overrides.
     * Keyed by full id; the pending entry is applied only when its version
     * string matches the version the Full update carries, and dropped
     * otherwise (a newer fetch will come for a newer version).
     */
    private val pendingMedia = ConcurrentHashMap<java.util.UUID, PendingMedia>()

    data class PendingMedia(val entries: List<MediaEntry?>, val version: String)

    /**
     * Apply one ObjectMedia cap response (design §6, Phase 5): the object's
     * per-face media texture ids are rebuilt from [entries] — faces with media
     * keep their viewer-local id, faces gaining media get a fresh one, faces
     * with no media get the null id — and the object's media version is set to
     * [version]. Bumps [version] so the renderer re-syncs the affected faces.
     * When the object is not yet known the response is cached in [pendingMedia]
     * and applied when its Full update arrives.
     */
    fun applyObjectMedia(fullId: java.util.UUID, entries: List<MediaEntry?>, version: String) {
        val obj = findByFullId(fullId)
        if (obj == null) { pendingMedia[fullId] = PendingMedia(entries, version); return }
        applyMediaTo(obj, entries, version)
    }

    private fun applyMediaTo(obj: SimObject, entries: List<MediaEntry?>, versionString: String) {
        objects.computeIfPresent(obj.localId) { _, o ->
            o.copy(
                mediaTextureIds = ObjectMedia.mediaTextureIdsFor(entries, o.mediaTextureIds),
                mediaEntries = entries,
                mediaVersion = versionString,
            )
        }
        version++
    }

    /**
     * Per-face PBR material overrides, keyed by object local id (design §6, step 3a).
     * Cached even when the object itself is not yet known — the official viewer's
     * LLGLTFOverrideCacheEntry behaviour (applyOverrideMessage caches the entry
     * before the object is found).
     */
    private val overrides = ConcurrentHashMap<Long, Map<Int, MaterialOverride>>()

    /** The per-face overrides for one object, or null when none have arrived. */
    fun overridesFor(localId: Long): Map<Int, MaterialOverride>? = overrides[localId]

    /**
     * Apply one 0x4175 override payload (LLGLTFMaterialList::applyOverrideMessage):
     * the object's face map is replaced wholesale — faces listed get their override,
     * faces not listed have any existing override nulled. Bumps [version] so the
     * renderer re-syncs and rebuilds the affected instances.
     */
    fun applyOverride(payload: OverridePayload) {
        overrides[payload.localId.toLong()] = payload.faces.toMap()
        version++
    }

    /** Apply a raw simulator message. Returns local ids the viewer should request in full. */
    fun process(rx: Received): List<Long> {
        if (rx.id !in ObjectDecoder.MESSAGE_IDS) return emptyList()
        val need = ArrayList<Long>()
        for (c in ObjectDecoder.decode(rx.id, rx.body)) {
            when (c) {
                is ObjectChange.Full -> {
                    objects[c.obj.localId] = c.obj
                    if (c.obj.isAvatar && c.obj.fullId != null && c.obj.textures != null) {
                        val id = c.obj.fullId
                        val te = c.obj.textures
                        avatarStates.compute(id) { _, prev ->
                            val merged = AvatarAppearanceResolver.mergeTextureEntries(
                                previous = prev?.textures,
                                incoming = te,
                                authoritative = false,
                            )
                            (prev ?: AvatarAppearanceState(id)).copy(textures = merged, revision = (prev?.revision ?: 0L) + 1L)
                        }
                    }
                    // A cap response that arrived before the object did: apply it
                    // only when its version matches the one the Full update carries.
                    pendingMedia.remove(c.obj.fullId)?.let { pending ->
                        if (pending.version == c.obj.mediaVersion) applyMediaTo(c.obj, pending.entries, pending.version)
                    }
                }
                is ObjectChange.Motion -> objects.computeIfPresent(c.localId) { _, o ->
                    val mergedObjTe = if (o.isAvatar && c.textures != null) {
                        AvatarAppearanceResolver.mergeTextureEntries(o.textures, c.textures, authoritative = false)
                    } else {
                        c.textures ?: o.textures
                    }
                    val updated = o.copy(position = c.position, rotation = c.rotation, textures = mergedObjTe)
                    if (updated.isAvatar && updated.fullId != null && c.textures != null) {
                        val id = updated.fullId
                        avatarStates.compute(id) { _, prev ->
                            val merged = AvatarAppearanceResolver.mergeTextureEntries(
                                previous = prev?.textures,
                                incoming = c.textures,
                                authoritative = false,
                            )
                            (prev ?: AvatarAppearanceState(id)).copy(textures = merged, revision = (prev?.revision ?: 0L) + 1L)
                        }
                    }
                    updated
                } ?: need.add(c.localId) // motion for an object we never heard of: ask for it
                is ObjectChange.Killed -> {
                    val removed = objects.remove(c.localId)
                    if (removed != null && removed.isAvatar && removed.fullId != null) {
                        avatarStates.remove(removed.fullId)
                    }
                }
                is ObjectChange.NeedsFull -> need.addAll(c.localIds.filter { !objects.containsKey(it) })
            }
        }
        version++
        return need
    }

    /** Region-space position and rotation of an object, composing a linkset's parents. Null if a parent is unknown. */
    fun worldTransform(o: SimObject): Pair<Vec3, Quat>? {
        var pos = o.position
        var rot = o.rotation
        var cur = o
        var depth = 0
        while (cur.parentId != 0L) {
            val p = objects[cur.parentId] ?: return null
            pos = p.position + p.rotation.rotate(pos)
            rot = p.rotation * rot
            cur = p
            if (++depth > 8) return null
        }
        return pos to rot
    }

    /** Every object in [root]'s linkset: the root itself plus all descendants, root first. */
    fun members(root: SimObject): List<SimObject> {
        val out = ArrayList<SimObject>()
        out += root
        var frontier = listOf(root.localId)
        var depth = 0
        while (frontier.isNotEmpty() && depth++ <= 8) {
            val next = ArrayList<Long>()
            for (o in objects.values) if (o.parentId in frontier) { out += o; next += o.localId }
            frontier = next
        }
        return out
    }

    /**
     * [o]'s position and rotation in [root]'s local frame, composing the parent
     * chain from [o] up to and including [root]'s own transform — the HUD-space
     * placement [HudLayout] works in (Lumiya's DrawableHUD accumulates the same
     * chain from an identity stack). Null when the chain is broken or [o] is
     * not under [root].
     */
    fun relativeTransform(o: SimObject, root: SimObject): Pair<Vec3, Quat>? {
        var pos = o.position
        var rot = o.rotation
        var cur = o
        var depth = 0
        while (cur.localId != root.localId) {
            val p = objects[cur.parentId] ?: return null
            pos = p.position + p.rotation.rotate(pos)
            rot = p.rotation * rot
            cur = p
            if (++depth > 8) return null
        }
        return pos to rot
    }

    /** The root of the linkset an object belongs to (itself if unlinked), or null if the chain is broken. */
    fun root(o: SimObject): SimObject? {
        var cur = o
        var depth = 0
        while (cur.parentId != 0L) { cur = objects[cur.parentId] ?: return null; if (++depth > 8) return null }
        return cur
    }

    /**
     * If [o] is attached to an avatar (either the attachment root itself or a child prim of
     * an attachment linkset), returns the attachment root (the direct child of the avatar that
     * carries [SimObject.attachmentPoint]). Returns null for avatars themselves and world objects.
     */
    fun attachmentRoot(o: SimObject): SimObject? {
        if (o.parentId == 0L) return null
        var cur = o
        var depth = 0
        while (cur.parentId != 0L) {
            val parent = objects[cur.parentId] ?: return null
            if (parent.isAvatar) return cur
            cur = parent
            if (++depth > 8) return null
        }
        return null
    }
}
