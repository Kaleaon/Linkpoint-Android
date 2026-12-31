package app.linkpoint.core

import app.linkpoint.core.appearance.BakedTextureLayer
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.TextureEntry
import java.io.IOException
import java.util.UUID

internal class LegacyBakeSupersededException : IOException("Legacy appearance bake superseded; retry with current appearance inputs.")

/**
 * Returns true only when [appearance] contains populated persisted visual params so
 * legacy `AgentSetAppearance` never transmits `VisualParams.defaultParams()` or
 * `IMG_DEFAULT_AVATAR` for a cleared or hover-only scene entry.
 */
internal fun isSelfAppearancePopulatedForLegacySync(appearance: AvatarAppearanceState?): Boolean = appearance != null && appearance.persistedVisualParams.isNotEmpty()

/**
 * Resolves Stage 4 legacy bake outputs into `resolvedBaked`, updating [lastBakedTextures],
 * [lastBakeCacheHashes], and [failedLayers] in deterministic [hashes] order.
 */
internal fun resolveLegacyBakedLayers(
    hashes: List<Pair<Int, UUID>>,
    preResolvedByIndex: Map<Int, UUID>,
    bakedOutcomesByIndex: Map<Int, LegacyBakeLayerOutcome>,
    existingTe: TextureEntry?,
    lastBakedTextures: MutableMap<Int, UUID>,
    lastBakeCacheHashes: MutableMap<Int, UUID>,
    failedLayers: MutableList<BakedTextureLayer>,
    onBakedRgbaCommitted: ((uploadedId: UUID, bakedRgba: BakedRgbaBuffer, replacedId: UUID?) -> Unit)? = null,
    onBakedSlotReplaced: ((replacedId: UUID?) -> Unit)? = null,
): LinkedHashMap<Int, UUID> {
    val resolvedBaked = LinkedHashMap<Int, UUID>()

    fun preservePriorBaked(layer: BakedTextureLayer) {
        val priorValidId = existingTe
            ?.takeIf { layer.textureEntrySlot in it.explicitFaces }
            ?.face(layer.textureEntrySlot)
            ?.textureId
            ?.takeIf { it != Messages.NULL_UUID && !AvatarTextureSlots.isUnsetTexture(it) }
            ?: lastBakedTextures[layer.bakeIndex]
                ?.takeIf { it != Messages.NULL_UUID && !AvatarTextureSlots.isUnsetTexture(it) }
        if (priorValidId != null) {
            resolvedBaked[layer.bakeIndex] = priorValidId
        }
    }

    for ((bakeIdx, hashId) in hashes) {
        val layer = BakedTextureLayer.fromBakeIndex(bakeIdx) ?: continue
        val preResolved = preResolvedByIndex[bakeIdx]
        if (preResolved != null) {
            val prevId = lastBakedTextures.put(bakeIdx, preResolved)
            resolvedBaked[bakeIdx] = preResolved
            lastBakeCacheHashes[bakeIdx] = hashId
            if (prevId != null && prevId != preResolved) {
                onBakedSlotReplaced?.invoke(prevId)
            }
            continue
        }
        val outcome = bakedOutcomesByIndex[bakeIdx] ?: continue
        if (outcome.emptyBom) {
            val prevId = lastBakedTextures.put(bakeIdx, AvatarTextureSlots.IMG_INVISIBLE)
            resolvedBaked[bakeIdx] = AvatarTextureSlots.IMG_INVISIBLE
            lastBakeCacheHashes[bakeIdx] = hashId
            if (prevId != null && prevId != AvatarTextureSlots.IMG_INVISIBLE) {
                onBakedSlotReplaced?.invoke(prevId)
            }
        } else if (outcome.clearToDefault) {
            val prevId = lastBakedTextures.remove(bakeIdx)
            val _ = lastBakeCacheHashes.remove(bakeIdx)
            if (prevId != null) {
                onBakedSlotReplaced?.invoke(prevId)
            }
        } else if (outcome.uploadedId != null) {
            val prevId = lastBakedTextures.put(bakeIdx, outcome.uploadedId)
            resolvedBaked[bakeIdx] = outcome.uploadedId
            lastBakeCacheHashes[bakeIdx] = hashId
            val bakedRgba = outcome.bakedRgba
            if (bakedRgba != null) {
                onBakedRgbaCommitted?.invoke(outcome.uploadedId, bakedRgba, prevId)
            } else if (prevId != null && prevId != outcome.uploadedId) {
                onBakedSlotReplaced?.invoke(prevId)
            }
        } else {
            failedLayers += layer
            preservePriorBaked(layer)
        }
    }
    return resolvedBaked
}
