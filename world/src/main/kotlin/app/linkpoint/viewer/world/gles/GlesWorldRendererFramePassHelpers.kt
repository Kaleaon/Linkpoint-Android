package app.linkpoint.viewer.world.gles

import app.linkpoint.viewer.world.shared.RegionObjectKey

internal fun GlesWorldRenderer.collectOwnedRiggedAttachments(
    avatarLocalId: Long,
    outKeys: MutableCollection<RegionObjectKey>,
) {
    for (candidateId in dynamicDrawnIndex.animatedDrawnIds) {
        val candidate = drawn[candidateId] ?: continue
        if (candidate.isRiggedAttachment && candidate.ownerAvatarLocalId == avatarLocalId) {
            val _ = outKeys.add(RegionObjectKey(0L, candidateId))
        }
    }
}

internal fun GlesWorldRenderer.syncSplitMaterialPackGenerations() {
    val currentSplitSpecularReadyGeneration = splitSpecularPackCache.readyGeneration
    if (currentSplitSpecularReadyGeneration != lastSplitSpecularReadyGeneration) {
        lastSplitSpecularReadyGeneration = currentSplitSpecularReadyGeneration
        retainedDrawCache.invalidate()
    }
    val currentSplitTransThickReadyGen = splitTransmissionThicknessPackCache.readyGeneration
    if (currentSplitTransThickReadyGen != lastSplitTransmissionThicknessReadyGeneration) {
        lastSplitTransmissionThicknessReadyGeneration = currentSplitTransThickReadyGen
        retainedDrawCache.invalidate()
    }
    val currentSplitClearcoatReadyGeneration = splitClearcoatPackCache.readyGeneration
    if (currentSplitClearcoatReadyGeneration != lastSplitClearcoatReadyGeneration) {
        lastSplitClearcoatReadyGeneration = currentSplitClearcoatReadyGeneration
        retainedDrawCache.invalidate()
    }
    val currentSplitSheenReadyGeneration = splitSheenPackCache.readyGeneration
    if (currentSplitSheenReadyGeneration != lastSplitSheenReadyGeneration) {
        lastSplitSheenReadyGeneration = currentSplitSheenReadyGeneration
        retainedDrawCache.invalidate()
    }
    val currentDiffuseTransmissionReadyGeneration = diffuseTransmissionPackCache.readyGeneration
    if (currentDiffuseTransmissionReadyGeneration != lastDiffuseTransmissionReadyGeneration) {
        lastDiffuseTransmissionReadyGeneration = currentDiffuseTransmissionReadyGeneration
        retainedDrawCache.invalidate()
    }
}
