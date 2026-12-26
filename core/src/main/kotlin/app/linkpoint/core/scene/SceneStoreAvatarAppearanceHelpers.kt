package app.linkpoint.core.scene

import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * Pure merge helper for [SceneStore.applyAvatarAppearance] that computes the next
 * [AvatarAppearanceState] from the previous state and an incoming appearance update.
 */
internal fun mergeAvatarAppearanceState(
    avatarId: UUID,
    prev: AvatarAppearanceState?,
    parsedTe: TextureEntry?,
    textureEntryBytes: ByteArray,
    visualParams: ByteArray,
    appearanceVersion: Int,
    cofVersion: Int,
    hoverHeight: Vec3?,
    authoritative: Boolean,
    attachments: List<Pair<UUID, Int>>?,
    persistedVisualParams: ByteArray?,
    authoritativeBakeSequence: AtomicLong,
): AvatarAppearanceState {
    val nextRev = (prev?.revision ?: 0L) + 1L
    val prevAuthoritativeTextures = prev?.authoritativeTexturesReceived == true
    val prevAuthoritativeAppearance = prev?.authoritativeAppearanceReceived == true
    val keepPrevAuthoritative = !authoritative && prevAuthoritativeTextures
    val mergedTe = if (keepPrevAuthoritative) {
        prev.textures
    } else {
        AvatarAppearanceResolver.mergeTextureEntries(
            previous = prev?.textures,
            incoming = parsedTe,
            authoritative = authoritative,
        )
    }
    val nextPersistedParams = if (authoritative) {
        when {
            persistedVisualParams != null && persistedVisualParams.isNotEmpty() -> persistedVisualParams.copyOf()
            persistedVisualParams == null && visualParams.isNotEmpty() -> visualParams.copyOf()
            else -> prev?.persistedVisualParams ?: ByteArray(0)
        }
    } else {
        prev?.persistedVisualParams ?: ByteArray(0)
    }
    val hasServerParams = (prev?.serverVisualParamsReceived == true) ||
        (authoritative && ((persistedVisualParams?.isNotEmpty() == true) || visualParams.isNotEmpty()))
    val hasAuthTextures = prevAuthoritativeTextures || (authoritative && parsedTe != null)
    val hasAuthAppearance = prevAuthoritativeAppearance || authoritative
    val nextCofVersion = if (!authoritative && prevAuthoritativeAppearance) prev.cofVersion else cofVersion
    val authoritativeInputsChanged = authoritative && (
        prev == null || !prev.authoritativeAppearanceReceived ||
            appearanceVersion != prev.appearanceVersion || nextCofVersion != prev.cofVersion ||
            !nextPersistedParams.contentEquals(prev.persistedVisualParams) ||
            (textureEntryBytes.isNotEmpty() && !textureEntryBytes.contentEquals(prev.textureEntryBytes))
        )
    return (prev ?: AvatarAppearanceState(avatarId)).copy(
        textures = mergedTe,
        textureEntryBytes = if (textureEntryBytes.isNotEmpty() && !keepPrevAuthoritative) textureEntryBytes.copyOf() else (prev?.textureEntryBytes ?: ByteArray(0)),
        visualParams = if (visualParams.isNotEmpty()) visualParams.copyOf() else (prev?.visualParams ?: ByteArray(0)),
        persistedVisualParams = nextPersistedParams,
        appearanceVersion = appearanceVersion,
        cofVersion = nextCofVersion,
        hoverHeight = hoverHeight ?: (prev?.hoverHeight ?: Vec3.ZERO),
        attachments = attachments?.toList() ?: (prev?.attachments ?: emptyList()),
        revision = nextRev,
        serverVisualParamsReceived = hasServerParams,
        authoritativeTexturesReceived = hasAuthTextures,
        authoritativeAppearanceReceived = hasAuthAppearance,
        authoritativeBakeGeneration = if (authoritativeInputsChanged) {
            authoritativeBakeSequence.incrementAndGet()
        } else {
            prev?.authoritativeBakeGeneration ?: 0L
        },
    )
}
