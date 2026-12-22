package app.linkpoint.core.scene

import app.linkpoint.core.image.LocalTextureRegistry
import java.util.UUID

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
fun SceneStore.collectEntityTextureIds(target: SimObject): Set<UUID> {
    val out = LinkedHashSet<UUID>()

    fun addIfRefreshable(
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
        val _ = out.add(resolved)
    }

    fun collectTextureEntry(
        te: TextureEntry?,
        hasOwnerAvatar: Boolean,
        ownerState: AvatarAppearanceState?,
        ownerAvatarTextures: TextureEntry?,
    ) {
        if (te == null) return
        addIfRefreshable(te.default.textureId, hasOwnerAvatar, ownerState, ownerAvatarTextures)
        for (faceIdx in te.explicitFaces) {
            addIfRefreshable(te.face(faceIdx).textureId, hasOwnerAvatar, ownerState, ownerAvatarTextures)
        }
    }

    fun collectPrim(
        prim: SimObject,
        hasOwnerAvatar: Boolean,
        ownerState: AvatarAppearanceState?,
        ownerAvatarTextures: TextureEntry?,
    ) {
        collectTextureEntry(prim.textures, hasOwnerAvatar, ownerState, ownerAvatarTextures)
        prim.sculpt?.takeIf { it.kind == SculptKind.SCULPT }?.let { addIfRefreshable(it.assetId) }
        prim.lightImage?.let { addIfRefreshable(it.texture) }
        prim.particles?.let { addIfRefreshable(it.textureId) }
        for (mediaId in prim.mediaTextureIds) {
            addIfRefreshable(mediaId)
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
        return out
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
        return out
    }

    val linksetRoot = root(target) ?: target
    for (member in members(linksetRoot)) {
        collectPrim(member, hasOwnerAvatar = false, ownerState = null, ownerAvatarTextures = null)
    }
    return out
}
