package app.linkpoint.viewer.ui

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteFlags
import app.linkpoint.core.model.MuteListCodec
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import java.util.UUID

/** Particles-only mute bitmask (`MuteFlags.PARTICLES` cleared, all other channels allowed). */
internal const val PARTICLES_ONLY_MUTE_FLAGS: Long = MuteFlags.ALL and MuteFlags.PARTICLES.inv()

/**
 * Resolve the effective particle emitter owner UUID for [obj] / [liveObj].
 *
 * Returns `null` when the object does not emit particles or when the resolved owner is missing,
 * [MuteListCodec.NULL_UUID], or equal to [selfId]. For attached particle emitters, prefers the
 * wearing avatar's UUID so uncached child prim properties still identify the emitter owner.
 */
internal fun resolveParticleOwnerId(
    obj: SimObject,
    liveObj: SimObject,
    attachRoot: SimObject?,
    props: ObjectPropertiesInfo?,
    scene: SceneStore,
    selfId: UUID?,
): UUID? {
    if (liveObj.particles == null && obj.particles == null) return null
    val wearingAvatarId = attachRoot?.let { root ->
        scene.get(root.parentId)?.takeIf { it.isAvatar }?.fullId
    }
    val candidate = wearingAvatarId
        ?: props?.ownerId
        ?: liveObj.ownerId
        ?: obj.ownerId
        ?: if (attachRoot == null) scene.root(obj)?.ownerId else null
    return candidate?.takeUnless { it == MuteListCodec.NULL_UUID || (selfId != null && it == selfId) }
}

/**
 * True when [muteList] contains an active non-name-only entry for [ownerId] that blocks
 * [MuteFlags.PARTICLES].
 */
internal fun isParticleOwnerMuted(
    muteList: List<MuteEntry>,
    ownerId: UUID,
): Boolean = muteList
    .firstOrNull { it.type != MuteType.BY_NAME && it.id == ownerId }
    ?.blocksProperty(MuteFlags.PARTICLES) == true

/**
 * Toggle [MuteFlags.PARTICLES] for [ownerId] in [session], preserving any other mute channels.
 *
 * - When blocking: clears [MuteFlags.PARTICLES] on an existing entry, or creates a particles-only
 *   [MuteType.AGENT] entry using [PARTICLES_ONLY_MUTE_FLAGS] (keeping [MuteFlags.TEXT_CHAT] set so
 *   Linden residents remain blockable for particles without tripping the text-chat guard).
 * - When unblocking: removes the entry if only particles were muted, or restores the
 *   [MuteFlags.PARTICLES] allow-bit otherwise.
 *
 * @return `true` if particles from [ownerId] are now blocked, or `false` if now unblocked.
 */
internal fun toggleParticleOwnerMute(
    session: ViewerSession,
    ownerId: UUID,
    ownerName: String,
    muteList: List<MuteEntry> = session.muteList.value,
): Boolean {
    val existing = muteList.firstOrNull { it.type != MuteType.BY_NAME && it.id == ownerId }
    if (existing != null && existing.blocksProperty(MuteFlags.PARTICLES)) {
        val restoredFlags = (existing.flags or MuteFlags.PARTICLES) and 0xFFFFFFFFL
        if ((restoredFlags and MuteFlags.ALL) == MuteFlags.ALL) {
            session.unmuteEntry(existing)
        } else {
            session.muteEntity(
                id = existing.id,
                name = existing.name.ifBlank { ownerName },
                isObject = existing.type == MuteType.OBJECT,
                flags = restoredFlags,
                muteType = existing.type,
            )
        }
        return false
    }

    val nextFlags = if (existing != null) {
        (existing.flags and MuteFlags.PARTICLES.inv()) and 0xFFFFFFFFL
    } else {
        PARTICLES_ONLY_MUTE_FLAGS
    }
    val resolvedName = existing?.name?.ifBlank { ownerName } ?: ownerName
    val resolvedType = existing?.type ?: MuteType.AGENT
    session.muteEntity(
        id = ownerId,
        name = resolvedName,
        isObject = resolvedType == MuteType.OBJECT,
        flags = nextFlags,
        muteType = resolvedType,
    )
    return true
}
