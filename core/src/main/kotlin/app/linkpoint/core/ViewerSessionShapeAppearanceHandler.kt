package app.linkpoint.core

import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.PresenceConfig
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.tools.PresenceTransitionReason
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

internal class ViewerSessionShapeAppearanceHandler(
    private val session: ViewerSession,
) {
    private val wearableAssetUploadHandler = ViewerSessionWearableAssetUploadHandler(session)
    private val accountPreferencesHandler = ViewerSessionAccountPreferencesHandler(session)
    private val experiencePermissionHandler = ViewerSessionExperiencePermissionHandler(session)
    private val tryOnRemediationHandler = ViewerSessionTryOnRemediationHandler(session, wearableAssetUploadHandler)

    fun captureTryOnSnapshot(
        complexityReport: app.linkpoint.core.scene.AvatarComplexityReport? = null,
    ): TryOnOutfitSnapshot = tryOnRemediationHandler.captureTryOnSnapshot(complexityReport)
    fun computeTryOnDiff(
        baseline: TryOnOutfitSnapshot,
        complexityReport: app.linkpoint.core.scene.AvatarComplexityReport? = null,
    ): TryOnOutfitDiff = tryOnRemediationHandler.computeTryOnDiff(baseline, complexityReport)
    suspend fun validateTryOnAttachmentRestoreResult(
        itemId: UUID,
        pointId: Int = 0,
    ): OutfitActionResult = tryOnRemediationHandler.validateTryOnAttachmentRestoreResult(itemId, pointId)
    suspend fun restoreTryOnAttachmentItemResult(
        itemId: UUID,
        pointId: Int = 0,
    ): OutfitActionResult = tryOnRemediationHandler.restoreTryOnAttachmentItemResult(itemId, pointId)
    suspend fun restoreTryOnWearableItemResult(
        itemId: UUID,
        slot: WearableType,
    ): OutfitActionResult = tryOnRemediationHandler.restoreTryOnWearableItemResult(itemId, slot)
    suspend fun restoreTryOnWearableSlotOrderResult(
        snapshot: TryOnOutfitSnapshot,
        slot: WearableType,
    ): OutfitActionResult = tryOnRemediationHandler.restoreTryOnWearableSlotOrderResult(snapshot, slot)
    fun checkCrowdDietDetachRlva(
        itemId: UUID?,
        localId: Long? = null,
        pointId: Int = 0,
    ): String? = tryOnRemediationHandler.checkCrowdDietDetachRlva(itemId, localId, pointId)
    suspend fun shedAttachmentsForCrowdDietResult(
        targets: List<CrowdDietDetachTarget>,
    ): CrowdDietDetachBatchResult = tryOnRemediationHandler.shedAttachmentsForCrowdDietResult(targets)
    suspend fun revertToTryOnSnapshotResult(
        snapshot: TryOnOutfitSnapshot,
        onlyRestoreAttachmentIds: Set<UUID>? = null,
    ): TryOnRevertResult = tryOnRemediationHandler.revertToTryOnSnapshotResult(snapshot, onlyRestoreAttachmentIds)
    suspend fun removeOutfitFolderResult(folderId: UUID): OutfitActionResult = tryOnRemediationHandler.removeOutfitFolderResult(folderId)
    suspend fun prefetchUnresolvedCurrentOutfitLinksAsync(): Int = tryOnRemediationHandler.prefetchUnresolvedCurrentOutfitLinksAsync()
    suspend fun remediateCurrentOutfitForHypergridAsync(
        targetGridHost: String,
    ): HypergridSuitcaseRemediationResult = tryOnRemediationHandler.remediateCurrentOutfitForHypergridAsync(targetGridHost)
    fun clearLocalHoverHeightOverride() = wearableAssetUploadHandler.clearLocalHoverHeightOverride()
    fun activeAvatarHoverZ(
        appearance: app.linkpoint.core.scene.AvatarAppearanceState? = session.scene.avatarAppearance(session.selfId),
    ): Float = wearableAssetUploadHandler.activeAvatarHoverZ(appearance)
    fun selfAvatarBoundingSize(visualParams: ByteArray? = null): app.linkpoint.core.scene.Vec3 = wearableAssetUploadHandler.selfAvatarBoundingSize(visualParams)
    fun setDirtyAppearanceLayers(layers: Set<Pair<WearableType, UUID?>>) = wearableAssetUploadHandler.setDirtyAppearanceLayers(layers)
    fun setAppearanceEditingDirty(dirty: Boolean) = wearableAssetUploadHandler.setAppearanceEditingDirty(dirty)
    fun clearDirtyAppearanceSlots(
        slots: Set<WearableType>,
        itemIds: Set<UUID> = emptySet(),
    ) = wearableAssetUploadHandler.clearDirtyAppearanceSlots(slots, itemIds)
    fun resetAppearanceEditingDirty() = wearableAssetUploadHandler.resetAppearanceEditingDirty()
    fun <T> commitWearableMutation(
        invalidationPolicy: WornWearablesStore.DirtyAppearanceInvalidationPolicy,
        transform: (
            current: Map<WearableType, List<WornWearable>>,
            syncedFromServer: Boolean,
        ) -> WornWearablesStore.MutationDecision<T>,
    ): T = wearableAssetUploadHandler.commitWearableMutation(invalidationPolicy, transform)
    fun commitWearableUpdateAndTransmit(
        invalidationPolicy: WornWearablesStore.DirtyAppearanceInvalidationPolicy,
        transform: (current: Map<WearableType, List<WornWearable>>) -> Map<WearableType, List<WornWearable>>,
    ): Map<WearableType, List<WornWearable>> = wearableAssetUploadHandler.commitWearableUpdateAndTransmit(invalidationPolicy, transform)
    fun resolveSelfPreviewVisualParams(
        avatarId: UUID,
        incoming: ByteArray,
    ): ByteArray = wearableAssetUploadHandler.resolveSelfPreviewVisualParams(avatarId, incoming)
    fun findLoadedWornItem(
        wearableType: WearableType,
        itemId: UUID? = null,
        state: InventoryState = session._inventory.value,
    ): InventoryItem? = wearableAssetUploadHandler.findLoadedWornItem(wearableType, itemId, state)
    fun wornShapeInventoryItem(state: InventoryState = session._inventory.value): InventoryItem? = wearableAssetUploadHandler.wornShapeInventoryItem(state)
    fun canModifyWornShape(state: InventoryState = session._inventory.value): Boolean = wearableAssetUploadHandler.canModifyWornShape(state)
    fun resolveWearableTargetFolderId(
        isBodyPart: Boolean,
        targetFolderId: UUID? = null,
    ): UUID = wearableAssetUploadHandler.resolveWearableTargetFolderId(isBodyPart, targetFolderId)
    suspend fun cacheWearableAssetBytes(
        wearableType: WearableType?,
        assetId: UUID,
        payload: ByteArray,
        expectedDirGeneration: Long? = null,
    ) = wearableAssetUploadHandler.cacheWearableAssetBytes(wearableType, assetId, payload, expectedDirGeneration)
    suspend fun persistWearableCopyViaUdp(
        wearableType: WearableType?,
        wearableTypeCode: Int,
        isBodyPart: Boolean,
        wearable: LLWearable,
        name: String,
        description: String,
        targetFolderId: UUID? = null,
        nextOwnerMask: Long? = null,
        groupMask: Long? = null,
        everyoneMask: Long? = null,
    ): Triple<InventoryItem, UUID, LLWearable> = wearableAssetUploadHandler.persistWearableCopyViaUdp(wearableType, wearableTypeCode, isBodyPart, wearable, name, description, targetFolderId, nextOwnerMask, groupMask, everyoneMask)
    suspend fun saveAndSyncShape(
        visualParams: ByteArray,
        saveAsNew: Boolean = false,
        newShapeName: String? = null,
    ): Boolean = wearableAssetUploadHandler.saveAndSyncShape(visualParams, saveAsNew, newShapeName)
    fun syncAvatarAppearance(visualParams: ByteArray) = wearableAssetUploadHandler.syncAvatarAppearance(visualParams)
    fun canModifyWornShape(): Boolean = wearableAssetUploadHandler.canModifyWornShape()
    suspend fun fetchWornShapeAsset(): LLWearable? = wearableAssetUploadHandler.fetchWornShapeAsset()
    suspend fun uploadWearableAsset(
        item: InventoryItem,
        payload: ByteArray,
    ): Pair<UUID, Boolean> = wearableAssetUploadHandler.uploadWearableAsset(item, payload)
    fun applyLocalVisualParams(visualParams: ByteArray) = wearableAssetUploadHandler.applyLocalVisualParams(visualParams)
    suspend fun saveWornShapeAs(
        name: String,
        visualParams: ByteArray,
        description: String = "",
    ): ShapeSaveResult = wearableAssetUploadHandler.saveWornShapeAs(name, visualParams, description)
    suspend fun fetchWearableAsset(assetId: UUID, wearableType: WearableType): LLWearable = wearableAssetUploadHandler.fetchWearableAsset(assetId, wearableType)
    suspend fun fetchWornWearable(wearableType: WearableType, itemId: UUID? = null): LLWearable? = wearableAssetUploadHandler.fetchWornWearable(wearableType, itemId)
    fun canModifyWearable(wearableType: WearableType, itemId: UUID? = null): Boolean = wearableAssetUploadHandler.canModifyWearable(wearableType, itemId)
    fun canSaveWearableInPlace(wearableType: WearableType, itemId: UUID? = null): Boolean = wearableAssetUploadHandler.canSaveWearableInPlace(wearableType, itemId)
    suspend fun saveWearableInPlace(
        wearableType: WearableType,
        wearable: LLWearable,
        visualParams: ByteArray? = null,
        itemId: UUID? = null,
    ): UUID = wearableAssetUploadHandler.saveWearableInPlace(wearableType, wearable, visualParams, itemId)
    suspend fun saveWearableAsCopy(
        wearableType: WearableType,
        wearable: LLWearable,
        newName: String,
        visualParams: ByteArray? = null,
        targetFolderId: UUID? = null,
        nextOwnerMask: Int = 581632,
        itemId: UUID? = null,
    ): WornWearable = wearableAssetUploadHandler.saveWearableAsCopy(wearableType, wearable, newName, visualParams, targetFolderId, nextOwnerMask, itemId)
    fun setLocalHoverHeight(zMeters: Float, syncToGrid: Boolean = true) = accountPreferencesHandler.setLocalHoverHeight(zMeters, syncToGrid)
    fun updateAgentLanguage(language: String, isPublic: Boolean) = accountPreferencesHandler.updateAgentLanguage(language, isPublic)
    suspend fun updateAccountMaturity(target: MaturityRating): Result<MaturityRating> = accountPreferencesHandler.updateAccountMaturity(target)
    fun sendAnimations(updates: List<Pair<UUID, Boolean>>) = accountPreferencesHandler.sendAnimations(updates)
    fun playSoundInWorld(soundId: UUID, gain: Float = 1.0f): Boolean = accountPreferencesHandler.playSoundInWorld(soundId, gain)
    fun setPresence(status: PresenceStatus) = accountPreferencesHandler.setPresence(status)
    fun setPresenceFromOsDnd(status: PresenceStatus) = accountPreferencesHandler.setPresenceFromOsDnd(status)
    fun updatePresenceConfig(config: PresenceConfig) = accountPreferencesHandler.updatePresenceConfig(config)
    fun evaluateBackgroundAutoAwayIfConnected() = accountPreferencesHandler.evaluateBackgroundAutoAwayIfConnected()
    fun recordUserActivity() = accountPreferencesHandler.recordUserActivity()
    fun checkPresenceInactivityNow(): Boolean = accountPreferencesHandler.checkPresenceInactivityNow()
    fun applyPresenceStatusTransition(
        status: PresenceStatus,
        reason: PresenceTransitionReason = PresenceTransitionReason.MANUAL,
    ) = accountPreferencesHandler.applyPresenceStatusTransition(status, reason)
    fun syncPresenceInactivityMonitor(resetActivityClock: Boolean = false) = accountPreferencesHandler.syncPresenceInactivityMonitor(resetActivityClock)
    fun maybeSendPresenceAutoReply(
        m: Incoming.InstantMessage,
        isMuted: Boolean,
        addLocalEcho: Boolean,
    ) = accountPreferencesHandler.maybeSendPresenceAutoReply(m, isMuted, addLocalEcho)
    fun replayPresenceAnimationsIfNeeded() = accountPreferencesHandler.replayPresenceAnimationsIfNeeded()
    fun answerScriptPermission(prompt: ScriptPermissionPrompt, grant: Boolean) = experiencePermissionHandler.answerScriptPermission(prompt, grant)
    fun ignoreScriptPermission(prompt: ScriptPermissionPrompt) = experiencePermissionHandler.ignoreScriptPermission(prompt)
    suspend fun answerExperiencePermission(
        prompt: ExperiencePermissionPrompt,
        decision: ExperiencePermissionDecision,
    ): Result<Unit> = experiencePermissionHandler.answerExperiencePermission(prompt, decision)
    suspend fun refreshAgentExperiences(force: Boolean = false): Result<Unit> = experiencePermissionHandler.refreshAgentExperiences(force)
    suspend fun updateAgentExperience(
        experienceId: UUID,
        action: AgentExperienceAction,
    ): Result<Unit> = experiencePermissionHandler.updateAgentExperience(experienceId, action)
    fun onExperiencePermissionRequest(rawPrompt: ExperiencePermissionPrompt) = experiencePermissionHandler.onExperiencePermissionRequest(rawPrompt)
    suspend fun requestExperienceSummary(experienceId: UUID): ExperienceSummary? = experiencePermissionHandler.requestExperienceSummary(experienceId)
    suspend fun fetchUncachedExperienceSummaries(experienceIds: Collection<UUID>) = experiencePermissionHandler.fetchUncachedExperienceSummaries(experienceIds)
    fun publishExperienceSummariesSnapshot() = experiencePermissionHandler.publishExperienceSummariesSnapshot()
    suspend fun refreshRegionExperiences(force: Boolean = false): Result<Unit> = experiencePermissionHandler.refreshRegionExperiences(force)
    suspend fun updateRegionExperiences(
        keyIds: List<UUID>,
        allowedIds: List<UUID>,
        blockedIds: List<UUID>,
    ): Result<Unit> = experiencePermissionHandler.updateRegionExperiences(keyIds, allowedIds, blockedIds)
    suspend fun findExperiencesByName(
        query: String,
        page: Int = 1,
        pageSize: Int = 20,
    ): Result<List<ExperienceSummary>> = experiencePermissionHandler.findExperiencesByName(query, page, pageSize)
    fun releaseScriptControls() = experiencePermissionHandler.releaseScriptControls()
    fun clearScriptControlState() = experiencePermissionHandler.clearScriptControlState()
    fun clearFollowCamState() = experiencePermissionHandler.clearFollowCamState()
    fun retainFollowCamObjects(keepIds: Set<UUID>) = experiencePermissionHandler.retainFollowCamObjects(keepIds)
    fun clearFollowCamObjects(killedIds: Set<UUID>) = experiencePermissionHandler.clearFollowCamObjects(killedIds)
    fun collectSurvivingRegionObjectIds(includeSeatedLinkset: Boolean): Set<UUID> = experiencePermissionHandler.collectSurvivingRegionObjectIds(includeSeatedLinkset)
    fun pruneDepartedRegionScriptPrompts(survivingObjectIds: Set<UUID>) = experiencePermissionHandler.pruneDepartedRegionScriptPrompts(survivingObjectIds)
}
