package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.AT_GESTURE
import app.linkpoint.core.ViewerSession.Companion.AT_LINK
import app.linkpoint.core.ViewerSession.Companion.AT_LINK_FOLDER
import app.linkpoint.core.ViewerSession.Companion.LEGACY_CACHE_WAIT_MS
import app.linkpoint.core.ViewerSession.Companion.LIBRARY_OUTFIT_COPY_CONCURRENCY
import app.linkpoint.core.ViewerSession.Companion.MAX_UDP_ASSET_BYTES
import app.linkpoint.core.ViewerSession.Companion.MAX_UDP_ASSET_PACKETS
import app.linkpoint.core.ViewerSession.Companion.MAX_UDP_IMAGE_BYTES
import app.linkpoint.core.ViewerSession.Companion.MAX_UDP_IMAGE_PACKETS
import app.linkpoint.core.ViewerSession.Companion.MAX_WORN_WEARABLES
import app.linkpoint.core.ViewerSession.Companion.ZERO_ALPHA_MASK_IMAGE
import app.linkpoint.core.ViewerSession.Companion.chunkObjectDetachIds
import app.linkpoint.core.appearance.AvatarLayerCompositor
import app.linkpoint.core.appearance.BakedTextureLayer
import app.linkpoint.core.appearance.LegacyBakeHasher
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.inventory.AisClient
import app.linkpoint.core.inventory.AisHttpException
import app.linkpoint.core.inventory.AisLinkRequest
import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.inventory.PartialBatchCreateLinksException
import app.linkpoint.core.inventory.PartialBatchDeleteException
import app.linkpoint.core.inventory.PartialBatchUpdateItemPropertiesException
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.VisualParams
import kotlinx.coroutines.*
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.put
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

internal class ViewerSessionOutfitAppearanceHandler(
    private val session: ViewerSession,
) {
    private class LegacyBakeSupersededException : java.io.IOException("Legacy appearance bake superseded; retry with current appearance inputs.")

    /** Rename an inventory/outfit folder and return a typed [OutfitActionResult] without throwing when disconnected. */
    suspend fun renameInventoryFolderResult(folderId: UUID, newName: String): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            outfitMutationBusyResult()?.let { return it }
            return withOutfitMutationLock(folderId = folderId) {
                if (!isConnectedForOutfitAction()) {
                    _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                    return@withOutfitMutationLock OutfitActionResult.NotConnected
                }
                try {
                    renameInventoryFolderAsync(folderId, newName)
                    OutfitActionResult.Success(detail = "Renamed folder")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = e.message?.takeIf { it.isNotBlank() } ?: "Could not rename folder"
                    _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.RENAME_FOLDER, e.message?.takeIf { it.isNotBlank() })))
                    OutfitActionResult.Failed(msg)
                }
            }
        }
    }

    /** Purge and delete an inventory/outfit folder and return a typed [OutfitActionResult] without throwing when disconnected. */
    suspend fun deleteInventoryFolderResult(folderId: UUID): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            outfitMutationBusyResult()?.let { return it }
            return withOutfitMutationLock(folderId = folderId) {
                if (!isConnectedForOutfitAction()) {
                    _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                    return@withOutfitMutationLock OutfitActionResult.NotConnected
                }
                try {
                    purgeInventoryFolderInternal(folderId, WornItemBlockedAction.DELETE)
                    removeInventoryFolderAsync(folderId)
                    OutfitActionResult.Success(detail = "Deleted folder")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: InventoryGuardException) {
                    val msg = e.message?.takeIf { it.isNotBlank() } ?: "Could not delete folder"
                    OutfitActionResult.Failed(msg)
                } catch (e: Exception) {
                    val msg = e.message?.takeIf { it.isNotBlank() } ?: "Could not delete folder"
                    _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.DELETE_FOLDER, e.message?.takeIf { it.isNotBlank() })))
                    OutfitActionResult.Failed(msg)
                }
            }
        }
    }

    /**
     * Remove a single item link from a saved outfit folder while holding [outfitMutationMutex],
     * serializing the deletion with outfit wears, renames, and folder deletions without blocking
     * concurrent bulk non-outfit deletes in [removeInventoryItemAsync].
     */
    suspend fun removeOutfitItemLinkResult(
        itemId: UUID,
        folderId: UUID? = null,
    ): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            outfitMutationBusyResult()?.let { return it }
            val source = _inventory.value.findItem(itemId)
            return withOutfitMutationLock(folderId = folderId ?: source?.parentId) {
                if (!isConnectedForOutfitAction()) {
                    _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                    return@withOutfitMutationLock OutfitActionResult.NotConnected
                }
                try {
                    removeInventoryItemAsync(itemId)
                    OutfitActionResult.Success(itemCount = 1)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = e.message?.takeIf { it.isNotBlank() } ?: "Could not remove item from outfit"
                    _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.REMOVE_OUTFIT_ITEM, e.message?.takeIf { it.isNotBlank() })))
                    OutfitActionResult.Failed(msg)
                }
            }
        }
    }

    /** Resolve an `AT_LINK` (`assetType == 24`) inventory entry to its underlying target item (or synthesize an unwrapped target when not yet loaded). */
    fun resolveLinkedItem(item: InventoryItem, inv: InventoryState = session._inventory.value): InventoryItem {
        with(session) {
            if (item.assetType != AT_LINK) return item
            val resolved = inv.resolveItem(item)
            if (resolved.assetType != AT_LINK) return resolved
            val targetId = inv.linkTargetId(item)
            if (targetId == resolved.id && resolved.assetId == null) return resolved
            val worn = allWornWearables().firstOrNull { it.itemId == targetId }
            val inferredAssetType = when {
                worn != null -> if (worn.wearableType.isBodyPart) 13 else 5

                resolved.invType == 18 -> {
                    val code = resolved.flags and 0xFF
                    if (code in 1..16) {
                        if (WearableType.fromCode(code)?.isBodyPart == true) 13 else 5
                    } else {
                        AT_LINK
                    }
                }

                else -> inv.effectiveAssetType(resolved)
            }
            return resolved.copy(
                id = targetId,
                assetType = inferredAssetType,
                assetId = worn?.assetId,
                flags = worn?.wearableType?.code ?: resolved.flags,
            )
        }
    }

    /** Resolve the wearable slot for [item] (unwrapping links and consulting live [wornWearables]). */
    fun resolveWearableSlot(item: InventoryItem, state: InventoryState = session._inventory.value): WearableType? {
        with(session) {
            val targetId = state.linkTargetId(item)
            allWornWearables().firstOrNull { it.itemId == item.id || it.itemId == targetId }?.wearableType?.let { return it }
            return state.resolveWearableType(item)
        }
    }

    /** True when [item] (or its link target) represents a clothing wearable or body part. */
    fun isWearableItem(item: InventoryItem, state: InventoryState = session._inventory.value): Boolean {
        with(session) {
            val eff = state.effectiveAssetType(item)
            if (eff == 5 || eff == 13) return true
            val targetId = state.linkTargetId(item)
            return allWornWearables().any { it.itemId == item.id || it.itemId == targetId }
        }
    }

    /** True when [item] (or its link target) occupies a mandatory base body-part slot (`SHAPE`, `SKIN`, `HAIR`, `EYES`). */
    fun isBodyPartItem(item: InventoryItem, state: InventoryState = session._inventory.value): Boolean {
        with(session) {
            val targetId = state.linkTargetId(item)
            allWornWearables().firstOrNull { it.itemId == item.id || it.itemId == targetId }?.let { worn ->
                return worn.wearableType.isBodyPart
            }
            val eff = state.effectiveAssetType(item)
            return eff == 13 || state.resolveWearableType(item)?.isBodyPart == true
        }
    }

    /** Request the simulator's authoritative worn wearables list (`AgentWearablesRequest`, Low 381). */
    fun requestAgentWearables() {
        with(session) {
            requireConnected()
            circuit!!.send(Messages.agentWearablesRequest(agentId, sessionId))
        }
    }

    private fun buildAppearanceTextureEntry(): TextureEntry {
        with(session) {
            var te = scene.avatarAppearance(selfId)?.textures ?: TextureEntry(
                FaceAppearance(AvatarTextureSlots.IMG_DEFAULT_AVATAR, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                emptyMap(),
            )
            for ((bakeIdx, cachedTexId) in lastBakedTextures) {
                val slot = AvatarTextureSlots.bakedIndexToSlot(bakeIdx) ?: continue
                if (cachedTexId == Messages.NULL_UUID ||
                    AvatarTextureSlots.isUnsetTexture(cachedTexId) ||
                    LocalTextureRegistry.isLocalTextureId(cachedTexId)
                ) {
                    continue
                }
                val currentTexId = if (slot in te.explicitFaces) te.face(slot).textureId else null
                if (currentTexId != cachedTexId) {
                    te = te.withFace(slot, FaceAppearance(cachedTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f))
                }
            }
            return LocalTextureRegistry.sanitizeAvatarTextureEntry(te)
        }
    }

    fun sendAgentSetAppearance(visualParams: ByteArray? = null) {
        with(session) {
            val c = circuit ?: return
            val appearance = scene.avatarAppearance(selfId)
            val existingParams = appearance?.persistedVisualParams
            val params = when {
                visualParams != null && visualParams.isNotEmpty() -> visualParams
                existingParams != null && existingParams.isNotEmpty() -> existingParams
                else -> VisualParams.defaultParams()
            }
            val size = selfAvatarBoundingSize(params)
            val existingTe = appearance?.textures
            val hasSyntheticExistingTe = existingTe != null && LocalTextureRegistry.containsSyntheticUuid(existingTe)
            val hasNewCachedBake = lastBakedTextures.any { (bakeIdx, cachedTexId) ->
                val slot = AvatarTextureSlots.bakedIndexToSlot(bakeIdx) ?: return@any false
                cachedTexId != Messages.NULL_UUID &&
                    !AvatarTextureSlots.isUnsetTexture(cachedTexId) &&
                    !LocalTextureRegistry.isLocalTextureId(cachedTexId) &&
                    (existingTe == null || slot !in existingTe.explicitFaces || existingTe.face(slot).textureId != cachedTexId)
            }
            val teBytes = if (!hasSyntheticExistingTe && !hasNewCachedBake && appearance?.textureEntryBytes?.isNotEmpty() == true) {
                appearance.textureEntryBytes
            } else {
                buildAppearanceTextureEntry().serialize()
            }
            val wearableData = lastBakeCacheHashes.entries
                .sortedBy { it.key }
                .filterNot { (_, cacheId) -> LocalTextureRegistry.isLocalTextureId(cacheId) }
                .map { (bakedIndex, cacheId) -> bakedIndex to cacheId }
            val serial = appearanceSerial.getAndIncrement()
            c.send(
                Messages.agentSetAppearance(
                    agentId = agentId,
                    sessionId = sessionId,
                    serialNum = serial,
                    size = size,
                    visualParams = params,
                    textureEntry = teBytes,
                    wearableData = wearableData,
                    hoverZ = activeAvatarHoverZ(appearance),
                ),
            )
        }
    }

    /** Clear any completed or failed appearance sync status back to [AppearanceSyncState.Idle]. */
    fun clearAppearanceSyncStatus() {
        with(session) {
            if (!_appearanceSyncState.value.isActive) {
                _appearanceSyncState.value = AppearanceSyncState.Idle
            }
        }
    }

    /**
     * Execute an appearance save workflow in this session's coroutine scope so UI navigation or
     * sheet dismissal does not cancel in-flight grid uploads or bakes, while session disconnect
     * or a superseding save still cancels it cleanly and resets any orphaned active sync state.
     */
    fun launchAppearanceSave(
        context: kotlin.coroutines.CoroutineContext = kotlin.coroutines.EmptyCoroutineContext,
        block: suspend () -> Unit,
    ): Job {
        with(session) {
            val job = scope.launch(context, start = CoroutineStart.LAZY) {
                val selfJob = coroutineContext[Job]
                try {
                    block()
                } finally {
                    val clearedSelf = uiAppearanceSaveJob.compareAndSet(selfJob, null)
                    if (clearedSelf || uiAppearanceSaveJob.get() == null) {
                        updateAppearanceSaveActive()
                        if (appearanceSaveJob.get() == null && appearanceBakeJob.get() == null && _appearanceSyncState.value.isActive) {
                            _appearanceSyncState.value = AppearanceSyncState.Idle
                        }
                    }
                }
            }
            val prev = uiAppearanceSaveJob.getAndSet(job)
            updateAppearanceSaveActive()
            appearanceBakeCoordinator.cancelPendingBackgroundBake()
            prev?.cancel()
            val _ = job.start()
            return job
        }
    }

    /**
     * Run a session-owned appearance save (shape, in-place wearable, or wearable copy) in
     * [scope], serialized by [appearanceSaveMutex] and tracked in [appearanceSaveJob].
     * Cancelling the caller's coroutine only cancels `await()`; the session-scoped upload and bake
     * finish in [scope], while session disconnect or a superseding save cancels it and resets
     * [_appearanceSyncState] back to [AppearanceSyncState.Idle] unless replaced.
     */
    suspend fun <T> runSessionAppearanceSave(
        block: suspend (markTerminalState: () -> Unit) -> T,
    ): T {
        with(session) {
            val deferred = scope.async(start = CoroutineStart.LAZY) {
                val selfJob = coroutineContext[Job]
                var terminalStateEmitted = false
                val markTerminalState = { terminalStateEmitted = true }
                try {
                    appearanceSaveMutex.withLock {
                        currentCoroutineContext().ensureActive()
                        appearanceBakeCoordinator.cancelPendingBackgroundBake()
                        // The coordinator cancels its queued job, not a legacy bake that has
                        // already handed off to appearanceBakeJob. Wait for that separate job
                        // to stop before publishing the explicit save's terminal state. The
                        // legacy pipeline uses legacyBakeMutex, not appearanceSaveMutex.
                        appearanceBakeJob.getAndSet(null)?.let { previousBake ->
                            previousBake.cancel()
                            previousBake.join()
                        }
                        currentCoroutineContext().ensureActive()
                        block(markTerminalState)
                    }
                } finally {
                    val clearedSelf = appearanceSaveJob.compareAndSet(selfJob, null)
                    updateAppearanceSaveActive()
                    if (!terminalStateEmitted && (clearedSelf || appearanceSaveJob.get() == null)) {
                        val activeBake = appearanceBakeJob.get()
                        if ((activeBake == null || activeBake == selfJob) && _appearanceSyncState.value.isActive) {
                            _appearanceSyncState.value = AppearanceSyncState.Idle
                        }
                    }
                }
            }
            val prev = appearanceSaveJob.getAndSet(deferred)
            updateAppearanceSaveActive()
            appearanceBakeCoordinator.cancelPendingBackgroundBake()
            prev?.cancel()
            val _ = deferred.start()
            return deferred.await()
        }
    }

    fun publishActiveCapabilities(
        profile: GridCapabilityProfile,
        inlineFeatures: Map<String, Any?>?,
    ) {
        with(session) {
            // Publish the capability map BEFORE the derived capability flags
            // (account maturity, Experiences). Flag observers such as
            // ExperiencesScreen's lazy sync react to `capabilitiesAvailable`
            // by immediately calling refreshAgentExperiences(), which reads
            // `_capabilities`; flag-first ordering let that call observe an
            // empty map, return success as "unsupported", and clobber
            // `capabilitiesAvailable` back to false with no later publish to
            // restore it (Publish #691 ExperiencePermissionTest failure).
            // Do not reorder.
            _gridCapabilityProfile.value = profile
            _capabilities.value = profile.capabilities
            refreshAccountMaturityCapability(profile.capabilities)
            refreshExperienceCapabilities(profile.capabilities)
            pathfindingHandler.syncCapabilityAvailability(profile.capabilities)
            configureRegionAppearanceSsa(profile.capabilities, inlineFeatures)
        }
    }

    /**
     * Returns the active capability map, first waiting for the current region's
     * capabilities to settle when connected, settlement is still pending, and any
     * of [required] is not yet present. Without this, a refresh issued during
     * initial capability fetch or a region transition (caps cleared, seed fetch
     * in flight) mistook "not settled yet" for "grid does not advertise these
     * capabilities" and returned success without fetching anything. The wait
     * also ends if the session leaves [ConnectionState.CONNECTED] so teardown
     * or logout never leaves a caller suspended; callers re-check state after.
     */
    suspend fun awaitSettledCapabilities(required: List<String>): Map<String, String> {
        with(session) {
            if (_state.value == ConnectionState.CONNECTED &&
                !_capabilitiesSettled.value &&
                required.any { _capabilities.value[it].isNullOrBlank() }
            ) {
                combine(_capabilitiesSettled, _state) { settled, state ->
                    settled || state != ConnectionState.CONNECTED
                }.first { it }
            }
            return _capabilities.value
        }
    }

    private fun refreshExperienceCapabilities(caps: Map<String, String>) {
        with(session) {
            val hasGetExperiences = !caps["GetExperiences"].isNullOrBlank()
            val hasAgentExperiences = !caps["AgentExperiences"].isNullOrBlank()
            val hasExperienceList = hasGetExperiences || hasAgentExperiences
            val hasExperiencePreferences = !caps["ExperiencePreferences"].isNullOrBlank()
            val hasGetExperienceInfo = !caps["GetExperienceInfo"].isNullOrBlank()
            val hasRegionExperiences = !caps["RegionExperiences"].isNullOrBlank()
            val hasFindByName = !caps["FindExperienceByName"].isNullOrBlank()
            val hasParcelExperienceSupport = hasRegionExperiences || hasGetExperienceInfo || hasExperienceList
            _agentExperiences.update {
                it.copy(
                    capabilitiesAvailable = hasExperienceList || hasExperiencePreferences,
                    canManage = hasExperiencePreferences,
                )
            }
            _parcelExperiences.update {
                it.copy(
                    capabilitiesAvailable = hasParcelExperienceSupport,
                    findByNameAvailable = hasFindByName,
                )
            }
            _regionExperiences.update {
                it.copy(
                    capabilitiesAvailable = hasRegionExperiences,
                    findByNameAvailable = hasFindByName,
                )
            }
        }
    }

    private fun refreshAccountMaturityCapability(caps: Map<String, String>) {
        with(session) {
            val hasCap = !caps["UpdateAgentInformation"].isNullOrBlank() || !caps["AgentPreferences"].isNullOrBlank()
            _accountMaturity.update { prev ->
                prev.copy(
                    canUpdate = hasCap && prev.maxAllowed != null,
                )
            }
        }
    }

    private fun configureRegionAppearanceSsa(
        caps: Map<String, String>,
        inlineFeatures: Map<String, Any?>?,
    ) {
        with(session) {
            val updateUrl = caps["UpdateAvatarAppearance"]
            val centralBakeVersion = (inlineFeatures?.get("CentralBakeVersion") as? Number)?.toInt()
            val appearanceServiceUrl = inlineFeatures?.get("AppearanceServiceURL")?.toString()
            val generation = appearanceBakeCoordinator.configureRegion(
                updateAvatarAppearanceUrl = updateUrl,
                centralBakeVersion = centralBakeVersion,
                appearanceServiceUrl = appearanceServiceUrl,
            )
            val featuresCapUrl = caps["SimulatorFeatures"]
            if (inlineFeatures == null && !featuresCapUrl.isNullOrBlank()) {
                val expectedGridKey = capabilitySeparator.activeGridKey()
                val expectedCapGen = capabilitySeparator.activeGeneration()
                scope.launch {
                    val fetched = fetchSimulatorFeaturesMap(featuresCapUrl) ?: return@launch
                    appearanceBakeCoordinator.updateSimulatorFeatures(
                        generation = generation,
                        centralBakeVersion = (fetched["CentralBakeVersion"] as? Number)?.toInt(),
                        appearanceServiceUrl = fetched["AppearanceServiceURL"]?.toString(),
                    )
                    capabilitySeparator.updateSimulatorFeatures(
                        expectedGridKey = expectedGridKey,
                        expectedGeneration = expectedCapGen,
                        simulatorFeatures = fetched,
                    )?.let { updatedProfile ->
                        _gridCapabilityProfile.value = updatedProfile
                    }
                }
            }
        }
    }

    private suspend fun fetchSimulatorFeaturesMap(featuresCapUrl: String): Map<String, Any?>? = with(session) {
        runCatching {
            val r = http.get(
                featuresCapUrl,
                mapOf("Accept" to "application/llsd+xml"),
                30_000,
                maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
            )
            if (!r.ok) return@runCatching null
            val root = Llsd.parseXml(r.body).asLlsdMap() ?: return@runCatching null
            root["SimulatorFeatures"].asLlsdMap() ?: root
        }.getOrNull()
    }

    /**
     * Synchronize avatar appearance with the simulator:
     * - On SSA-capable grids (`UpdateAvatarAppearance` advertised and `CentralBakeVersion != 0`),
     *   posts the exact Current Outfit Folder version (`cof_version`) via [appearanceBakeCoordinator]
     *   without running client-side texture compositing.
     * - On legacy non-SSA grids, runs the serialized off-UI-thread legacy baking pipeline
     *   (`AgentCachedTexture` -> `AgentCachedTextureResponse` -> layer compositing & J2K upload
     *   -> `AgentSetAppearance`).
     *
     * Concurrent appearance changes cancel any superseded in-flight bake job.
     */
    fun syncAppearanceToGrid(forcedRebakeIndices: Set<Int> = emptySet()) {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED || circuit == null) {
                _appearanceSyncState.value = AppearanceSyncState.Failed(
                    failureReason = AppearanceSyncFailureReason.NotConnected,
                    retryable = true,
                )
                return
            }
            appearanceBakeCoordinator.requestSync(
                isRebake = false,
                immediate = true,
                forcedRebakeIndices = forcedRebakeIndices,
            )
        }
    }

    /**
     * Launch a tracked legacy UDP bake serialized by [legacyBakeMutex] and registered in
     * [appearanceBakeJob] before starting so concurrent bake requests, region transitions, and
     * disconnects always cancel in-flight bakes safely.
     */
    fun launchTrackedLegacyBake(
        forcedRebakeIndices: Set<Int>,
        visualParamsOverride: ByteArray? = null,
        parsedWearablesSeed: Map<UUID, LLWearable> = emptyMap(),
        bakingStage: AppearanceBakeStage = AppearanceBakeStage.REQUESTING_GRID_BAKE,
        successOutcome: AppearanceSyncSuccessReason = AppearanceSyncSuccessReason.SyncedToGrid,
        persistedAfterUpload: Boolean = false,
    ): Job {
        with(session) {
            val job = scope.launch(Dispatchers.Default, start = CoroutineStart.LAZY) {
                val selfJob = coroutineContext[Job]
                var terminalStateEmitted = false
                try {
                    legacyBakeMutex.withLock {
                        currentCoroutineContext().ensureActive()
                        _appearanceSyncState.value = AppearanceSyncState.Baking(bakingStage)
                        try {
                            performLegacyBake(
                                forcedRebakeIndices = forcedRebakeIndices,
                                visualParamsOverride = visualParamsOverride,
                                parsedWearablesSeed = parsedWearablesSeed,
                            )
                            terminalStateEmitted = true
                            _appearanceSyncState.value = AppearanceSyncState.Succeeded(successOutcome)
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            terminalStateEmitted = true
                            _appearanceSyncState.value = AppearanceSyncState.Failed(
                                failureReason = AppearanceSyncFailureReason.LegacyBakeFailed(
                                    detail = e.message?.takeIf { it.isNotBlank() },
                                ),
                                retryable = true,
                                persisted = persistedAfterUpload,
                            )
                        }
                    }
                } finally {
                    val clearedSelf = appearanceBakeJob.compareAndSet(selfJob, null)
                    if (!terminalStateEmitted && (clearedSelf || appearanceBakeJob.get() == null) && appearanceSaveJob.get() == null) {
                        _appearanceSyncState.value = AppearanceSyncState.Idle
                    }
                }
            }
            appearanceBakeJob.getAndSet(job)?.cancel()
            val _ = job.start()
            return job
        }
    }

    /** Schedule the off-UI-thread legacy UDP baking pipeline, cancelling any superseded in-flight bake job. */
    fun scheduleLegacyBake(isRebake: Boolean, forcedRebakeIndices: Set<Int>) {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED) return
            val c = circuit ?: return
            if (isRebake) {
                c.send(Messages.agentWearablesRequest(agentId, sessionId))
            }
            val hasUploadCap = !_capabilities.value["UploadBakedTexture"].isNullOrBlank() ||
                secureSessionId != Messages.NULL_UUID
            if (wornWearables.value.isEmpty() && (forcedRebakeIndices.isEmpty() || !hasUploadCap)) {
                appearanceBakeJob.getAndSet(null)?.cancel()
                sendAgentSetAppearance()
                return
            }
            val _ = launchTrackedLegacyBake(forcedRebakeIndices = forcedRebakeIndices)
        }
    }

    private suspend fun performLegacyBake(
        forcedRebakeIndices: Set<Int>,
        visualParamsOverride: ByteArray? = null,
        parsedWearablesSeed: Map<UUID, LLWearable> = emptyMap(),
    ) {
        with(session) {
            val c = circuit ?: return
            if (_state.value != ConnectionState.CONNECTED) return
            val bakeAgent = agentId
            val bakeSession = sessionId
            val bakeRegionGeneration = appearanceBakeCoordinator.currentRegionGeneration()
            val bakeContext = currentCoroutineContext()
            val wearablesSnapshot = HashMap(wornWearables.value)
            val appearance = scene.avatarAppearance(bakeAgent)
            val authoritativeGeneration = appearance?.authoritativeBakeGeneration ?: 0L

            fun sameRegion(): Boolean =
                circuit === c && agentIdBacking == bakeAgent && sessionIdBacking == bakeSession &&
                    _state.value == ConnectionState.CONNECTED

            fun requirePublication(publish: () -> Unit = {}) {
                bakeContext.ensureActive()
                val accepted = appearanceBakeCoordinator.withCurrentRegionGeneration(bakeRegionGeneration) {
                    sameRegion() && scene.withAuthoritativeBakeGeneration(bakeAgent, authoritativeGeneration) {
                        bakeContext.ensureActive()
                        publish()
                    }
                }
                if (!accepted) {
                    bakeContext.ensureActive()
                    throw LegacyBakeSupersededException()
                }
            }
            val existingParams = appearance?.persistedVisualParams
            var params = when {
                visualParamsOverride != null && visualParamsOverride.isNotEmpty() -> visualParamsOverride.copyOf()
                existingParams != null && existingParams.isNotEmpty() -> existingParams.copyOf()
                else -> VisualParams.defaultParams()
            }

            // If no wearables are known yet and no explicit rebake was requested (or no upload transport is available),
            // preserve the simulator-cached baked TextureEntry instead of overwriting it with empty bake slots.
            val hasUploadCap = !_capabilities.value["UploadBakedTexture"].isNullOrBlank() ||
                secureSessionId != Messages.NULL_UUID
            if (wearablesSnapshot.isEmpty() && (forcedRebakeIndices.isEmpty() || !hasUploadCap)) {
                sendAgentSetAppearance(params)
                return
            }

            val bakeDefaults = tierDefaults
            val fetchConcurrency = bakeDefaults.legacyBakeFetchConcurrency.coerceAtLeast(1)
            val viewerAssetCap = _capabilities.value["ViewerAsset"]?.takeIf { it.isNotBlank() }
            val wearableFetchSemaphore = Semaphore(fetchConcurrency)
            val preResolvedWearables = LinkedHashMap<UUID, LLWearable?>(parsedWearablesSeed)
            if ((visualParamsOverride == null || visualParamsOverride.isEmpty()) &&
                wearablesSnapshot.values.any { it.isNotEmpty() }
            ) {
                val allParamOwningTypes = WearableType.entries.filter { wType ->
                    VisualParams.wireIndicesFor(wType).isNotEmpty()
                }
                val wornParamOwningTypes = allParamOwningTypes.filter { wType ->
                    !wearablesSnapshot[wType].isNullOrEmpty()
                }
                if (wornParamOwningTypes.isNotEmpty()) {
                    coroutineScope {
                        val fetchScope = this
                        val pendingFetches = LinkedHashMap<UUID, Deferred<LLWearable?>>()
                        for (wType in wornParamOwningTypes) {
                            for (worn in wearablesSnapshot[wType].orEmpty()) {
                                if (worn.assetId == Messages.NULL_UUID) continue
                                if (!preResolvedWearables.containsKey(worn.assetId) &&
                                    !pendingFetches.containsKey(worn.assetId)
                                ) {
                                    pendingFetches[worn.assetId] = async(Dispatchers.IO) {
                                        currentCoroutineContext().ensureActive()
                                        fetchWearableAsset(worn, viewerAssetCap, wearableFetchSemaphore, fetchScope)
                                    }
                                }
                            }
                        }
                        for ((assetId, deferred) in pendingFetches) {
                            preResolvedWearables[assetId] = deferred.await()
                        }
                    }
                }

                val hasExistingParams = existingParams != null && existingParams.isNotEmpty()
                if (!hasExistingParams) {
                    val failedShape = wearablesSnapshot[WearableType.SHAPE].orEmpty().any { worn ->
                        worn.assetId != Messages.NULL_UUID && preResolvedWearables[worn.assetId] == null
                    }
                    if (failedShape) {
                        throw java.io.IOException("Failed to fetch worn shape wearable parameters before legacy bake.")
                    }
                }

                var updatedParams = false
                for (wType in allParamOwningTypes) {
                    val rawWorn = wearablesSnapshot[wType].orEmpty()
                    if (rawWorn.isEmpty()) {
                        if (!wType.isMandatoryBodyPart) {
                            params = VisualParams.resetWearableSlotToDefaults(params, wType)
                            updatedParams = true
                        }
                        continue
                    }
                    val nonNullWorn = rawWorn.filter { it.assetId != Messages.NULL_UUID }
                    if (nonNullWorn.isEmpty()) {
                        continue
                    }
                    val allResolved = nonNullWorn.size == rawWorn.size && nonNullWorn.all { preResolvedWearables[it.assetId] != null }
                    if (allResolved) {
                        params = VisualParams.resetWearableSlotToDefaults(params, wType)
                        updatedParams = true
                        for (worn in nonNullWorn) {
                            val wearable = preResolvedWearables[worn.assetId] ?: continue
                            params = wearable.applyToVisualParams(params)
                        }
                    } else if (!hasExistingParams) {
                        for (worn in nonNullWorn) {
                            val wearable = preResolvedWearables[worn.assetId] ?: continue
                            params = wearable.applyToVisualParams(params)
                            updatedParams = true
                        }
                    }
                }

                if (updatedParams) {
                    val committed = appearanceBakeCoordinator.withCurrentRegionGeneration(bakeRegionGeneration) {
                        sameRegion() && scene.commitPersistedVisualParams(
                            avatarId = bakeAgent,
                            persistedVisualParams = params,
                            previewVisualParams = resolveSelfPreviewVisualParams(
                                avatarId = bakeAgent,
                                incoming = params,
                            ),
                            // params derives from the appearance snapshot taken at bake
                            // start; if an authoritative AvatarAppearance landed while
                            // wearables were fetching, its clean-slot bytes are newer
                            // than this snapshot and must not be rolled back.
                            expectedAuthoritativeBakeGeneration = authoritativeGeneration,
                        )
                    }
                    if (!committed) {
                        bakeContext.ensureActive()
                        throw LegacyBakeSupersededException()
                    }
                }
            }

            val hashes = LegacyBakeHasher.computeAllHashes(wearablesSnapshot, params)
            val serial = cachedTextureSerial.getAndIncrement()
            val wait = CompletableDeferred<Incoming.AgentCachedTextureResponse>()
            cachedTextureWaits[serial] = wait
            val cachedResponse = try {
                requirePublication {
                    c.send(Messages.agentCachedTexture(bakeAgent, bakeSession, serial, hashes))
                }
                withTimeoutOrNull(LEGACY_CACHE_WAIT_MS) { wait.await() }
            } finally {
                cachedTextureWaits.remove(serial, wait)
            }

            val cachedByIndex = HashMap<Int, UUID>()
            cachedResponse?.wearables?.forEach { entry ->
                if (entry.textureId != Messages.NULL_UUID &&
                    !AvatarTextureSlots.isUnsetTexture(entry.textureId) &&
                    entry.textureIndex !in forcedRebakeIndices
                ) {
                    cachedByIndex[entry.textureIndex] = entry.textureId
                }
            }

            val textureCap = (_capabilities.value["GetTexture"] ?: viewerAssetCap)?.takeIf { it.isNotBlank() }
            val universalWearables = wearablesSnapshot[WearableType.UNIVERSAL].orEmpty()
            val hasUniversal = universalWearables.isNotEmpty()
            val textureFetchSemaphore = Semaphore(fetchConcurrency)
            val maxCompositePermits = bakeDefaults.legacyBakeCompositeConcurrency.coerceAtLeast(1)
            val compositePermits = if (maxCompositePermits == 1) {
                1
            } else {
                Runtime.getRuntime().availableProcessors().coerceIn(1, maxCompositePermits)
            }
            val cpuCompositeSemaphore = Semaphore(compositePermits)
            val httpUploadSemaphore = Semaphore(bakeDefaults.legacyBakeUploadConcurrency.coerceAtLeast(1))
            val decodeTargetPx = bakeDefaults.legacyBakeDecodeTargetPx.coerceAtLeast(1)
            val strictDecodeBound = bakeDefaults.legacyBakeStrictDecodeBound

            // Stage 1-3: deduplicated bounded-parallel pipeline inside a single coroutineScope so
            // wearable fetches, texture fetches, CPU compositing, and uploads overlap cleanly while
            // strictly honoring tier-scaled semaphore bounds, early raw texture release, and
            // structured cancellation.
            val hasSkirt: Boolean
            val preResolvedByIndex = HashMap<Int, UUID>()
            val bakedOutcomesByIndex: Map<Int, LegacyBakeLayerOutcome> = coroutineScope {
                val bakeScope = this
                val wearableDeferreds = LinkedHashMap<UUID, Deferred<LLWearable?>>()
                for ((assetId, wearable) in preResolvedWearables) {
                    wearableDeferreds[assetId] = CompletableDeferred(wearable)
                }
                fun startWearableFetch(worn: WornWearable) {
                    if (worn.assetId == Messages.NULL_UUID) return
                    if (!wearableDeferreds.containsKey(worn.assetId)) {
                        wearableDeferreds[worn.assetId] = async(Dispatchers.IO) {
                            currentCoroutineContext().ensureActive()
                            fetchWearableAsset(worn, viewerAssetCap, wearableFetchSemaphore, bakeScope)
                        }
                    }
                }

                if (hasUniversal) {
                    for (worn in universalWearables) {
                        startWearableFetch(worn)
                    }
                }
                for ((bakeIdx, _) in hashes) {
                    val layer = BakedTextureLayer.fromBakeIndex(bakeIdx) ?: continue
                    if (layer == BakedTextureLayer.SKIRT && wearablesSnapshot[WearableType.SKIRT].isNullOrEmpty() && !hasUniversal) {
                        continue
                    }
                    if (layer.isBomOnly && !hasUniversal) {
                        continue
                    }
                    val cachedId = cachedByIndex[bakeIdx]
                    if (cachedId != null && cachedId != Messages.NULL_UUID) {
                        continue
                    }
                    for (wType in layer.contributingWearables) {
                        if (layer.textureSlotsFor(wType).isEmpty()) continue
                        for (worn in wearablesSnapshot[wType].orEmpty()) {
                            startWearableFetch(worn)
                        }
                    }
                }

                // If UNIVERSAL wearables are worn, await only them to resolve skirt/BoM eligibility
                // while all other wearables continue downloading concurrently.
                val parsedUniversalByAsset: Map<UUID, LLWearable?> = if (hasUniversal) {
                    val resolved = HashMap<UUID, LLWearable?>()
                    for (worn in universalWearables) {
                        if (worn.assetId != Messages.NULL_UUID && !resolved.containsKey(worn.assetId)) {
                            resolved[worn.assetId] = wearableDeferreds[worn.assetId]?.await()
                        }
                    }
                    resolved
                } else {
                    emptyMap()
                }

                val skirtUniversalPresence = hasValidTextureForLayer(
                    BakedTextureLayer.SKIRT,
                    WearableType.UNIVERSAL,
                    wearablesSnapshot,
                    parsedUniversalByAsset,
                )
                hasSkirt = !wearablesSnapshot[WearableType.SKIRT].isNullOrEmpty() ||
                    skirtUniversalPresence != LayerTexturePresence.NO_TEXTURE

                val missingLayers = ArrayList<PendingLegacyBakeLayer>()
                for ((bakeIdx, hashId) in hashes) {
                    val layer = BakedTextureLayer.fromBakeIndex(bakeIdx) ?: continue
                    if (layer == BakedTextureLayer.SKIRT && !hasSkirt) {
                        preResolvedByIndex[bakeIdx] = AvatarTextureSlots.IMG_INVISIBLE
                        continue
                    }
                    if (layer.isBomOnly &&
                        hasValidTextureForLayer(
                            layer,
                            WearableType.UNIVERSAL,
                            wearablesSnapshot,
                            parsedUniversalByAsset,
                        ) == LayerTexturePresence.NO_TEXTURE
                    ) {
                        preResolvedByIndex[bakeIdx] = AvatarTextureSlots.IMG_INVISIBLE
                        continue
                    }
                    val cachedId = cachedByIndex[bakeIdx]
                    if (cachedId != null && cachedId != Messages.NULL_UUID) {
                        preResolvedByIndex[bakeIdx] = cachedId
                        continue
                    }
                    missingLayers += PendingLegacyBakeLayer(bakeIdx = bakeIdx, hashId = hashId, layer = layer)
                }

                if (missingLayers.isEmpty()) {
                    emptyMap()
                } else {
                    val textureEntries = java.util.concurrent.ConcurrentHashMap<UUID, ActiveBakeTextureEntry>()
                    legacyBakeRetainedTextureCountBacking.set(0)
                    fun acquireTexture(texId: UUID): ActiveBakeTextureEntry {
                        val entry = textureEntries.compute(texId) { _, existing ->
                            if (existing != null) {
                                existing.activeConsumers++
                                existing
                            } else {
                                ActiveBakeTextureEntry(
                                    deferred = async(Dispatchers.IO, start = CoroutineStart.LAZY) {
                                        currentCoroutineContext().ensureActive()
                                        fetchRawTextureBytes(textureCap, texId, textureFetchSemaphore, bakeScope)
                                    },
                                    activeConsumers = 1,
                                )
                            }
                        }!!
                        legacyBakeRetainedTextureCountBacking.set(textureEntries.size)
                        val _ = entry.deferred.start()
                        return entry
                    }
                    fun releaseTexture(texId: UUID, entry: ActiveBakeTextureEntry) {
                        val _ = textureEntries.computeIfPresent(texId) { _, current ->
                            if (current !== entry) {
                                current
                            } else {
                                current.activeConsumers--
                                if (current.activeConsumers <= 0) null else current
                            }
                        }
                        legacyBakeRetainedTextureCountBacking.set(textureEntries.size)
                    }

                    try {
                        missingLayers.map { pending ->
                            async(Dispatchers.Default) {
                                currentCoroutineContext().ensureActive()
                                val layer = pending.layer
                                val layerParsedWearables = java.util.concurrent.ConcurrentHashMap<UUID, LLWearable>()
                                val layerTextureEntries = java.util.concurrent.ConcurrentHashMap<UUID, ActiveBakeTextureEntry>()
                                val wearableSlots = LinkedHashMap<UUID, MutableList<AvatarTextureSlots.WearableSlotEntry>>()
                                for (wType in layer.contributingWearables) {
                                    val slotsForWearable = layer.textureSlotsFor(wType)
                                    if (slotsForWearable.isEmpty()) continue
                                    for (worn in wearablesSnapshot[wType].orEmpty()) {
                                        val cacheKey = if (worn.assetId != Messages.NULL_UUID) worn.assetId else worn.itemId
                                        wearableSlots.getOrPut(cacheKey) { ArrayList() }.addAll(slotsForWearable)
                                    }
                                }

                                var emptyBom = false
                                var clearToDefault = false
                                val j2kBytes: ByteArray? = try {
                                    coroutineScope {
                                        for ((cacheKey, slotsForWearable) in wearableSlots) {
                                            val wearableDeferred = wearableDeferreds[cacheKey] ?: continue
                                            val _ = launch {
                                                val resolved = wearableDeferred.await() ?: return@launch
                                                layerParsedWearables[cacheKey] = resolved
                                                val textures = resolved.textures
                                                if (textures.isEmpty()) return@launch
                                                for (slotEntry in slotsForWearable) {
                                                    val texId = textures[slotEntry.teIndex] ?: continue
                                                    if (!AvatarTextureSlots.isUnsetTexture(texId) &&
                                                        !AvatarTextureSlots.isInvisibleTexture(texId)
                                                    ) {
                                                        val _ = layerTextureEntries.computeIfAbsent(texId) {
                                                            acquireTexture(texId)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    val layerRawTextures = HashMap<UUID, ByteArray?>(layerTextureEntries.size)
                                    for ((texId, entry) in layerTextureEntries) {
                                        layerRawTextures[texId] = entry.deferred.await()
                                    }

                                    cpuCompositeSemaphore.withPermit {
                                        currentCoroutineContext().ensureActive()
                                        legacyBakeCompositeHookForTest?.invoke(layer)
                                        when (
                                            val compositeOutcome = streamCompositeWearableLayer(
                                                layer = layer,
                                                wearables = wearablesSnapshot,
                                                parsedCache = layerParsedWearables,
                                                rawTextures = layerRawTextures,
                                                decodeTargetPx = decodeTargetPx,
                                                strictDecodeBound = strictDecodeBound,
                                            )
                                        ) {
                                            StreamedLayerCompositeOutcome.Failed -> null

                                            StreamedLayerCompositeOutcome.Empty -> {
                                                if (layer.isBomOnly) {
                                                    emptyBom = true
                                                } else {
                                                    // Never composite or upload flat 256x256 baseRgba placeholders when no textures contributed.
                                                    clearToDefault = true
                                                }
                                                null
                                            }

                                            is StreamedLayerCompositeOutcome.Baked -> compositeOutcome.j2kBytes
                                        }
                                    }
                                } finally {
                                    for ((texId, entry) in layerTextureEntries) {
                                        releaseTexture(texId, entry)
                                    }
                                    layerTextureEntries.clear()
                                }

                                if (j2kBytes == null) {
                                    LegacyBakeLayerOutcome(
                                        bakeIdx = pending.bakeIdx,
                                        hashId = pending.hashId,
                                        layer = layer,
                                        emptyBom = emptyBom,
                                        clearToDefault = clearToDefault,
                                        uploadedId = null,
                                    )
                                } else {
                                    val uploadedId = withContext(Dispatchers.IO) {
                                        uploadLegacyBakedTexture(j2kBytes, httpUploadSemaphore)
                                    }
                                    LegacyBakeLayerOutcome(
                                        bakeIdx = pending.bakeIdx,
                                        hashId = pending.hashId,
                                        layer = layer,
                                        uploadedId = uploadedId,
                                    )
                                }
                            }
                        }.awaitAll().associateBy { it.bakeIdx }
                    } finally {
                        textureEntries.clear()
                        legacyBakeRetainedTextureCountBacking.set(0)
                    }
                }
            }

            // Stage 4: commit resolvedBaked, lastBakedTextures, and lastBakeCacheHashes in deterministic hashes order.
            val failedLayers = ArrayList<BakedTextureLayer>()
            requirePublication {
                val resolvedBaked = LinkedHashMap<Int, UUID>()
                val existingTe = appearance?.textures

                fun preservePriorBaked(layer: BakedTextureLayer) {
                    val priorValidId = lastBakedTextures[layer.bakeIndex]
                        ?.takeIf { it != Messages.NULL_UUID && !AvatarTextureSlots.isUnsetTexture(it) }
                        ?: existingTe
                            ?.takeIf { layer.textureEntrySlot in it.explicitFaces }
                            ?.face(layer.textureEntrySlot)
                            ?.textureId
                            ?.takeIf { it != Messages.NULL_UUID && !AvatarTextureSlots.isUnsetTexture(it) }
                    if (priorValidId != null) {
                        resolvedBaked[layer.bakeIndex] = priorValidId
                    }
                }

                fun recordLayerFailure(layer: BakedTextureLayer) {
                    failedLayers += layer
                    preservePriorBaked(layer)
                }

                for ((bakeIdx, hashId) in hashes) {
                    val layer = BakedTextureLayer.fromBakeIndex(bakeIdx) ?: continue
                    val preResolved = preResolvedByIndex[bakeIdx]
                    if (preResolved != null) {
                        resolvedBaked[bakeIdx] = preResolved
                        lastBakedTextures[bakeIdx] = preResolved
                        lastBakeCacheHashes[bakeIdx] = hashId
                        continue
                    }
                    val outcome = bakedOutcomesByIndex[bakeIdx] ?: continue
                    if (outcome.emptyBom) {
                        resolvedBaked[bakeIdx] = AvatarTextureSlots.IMG_INVISIBLE
                        lastBakedTextures[bakeIdx] = AvatarTextureSlots.IMG_INVISIBLE
                        lastBakeCacheHashes[bakeIdx] = hashId
                    } else if (outcome.clearToDefault) {
                        lastBakedTextures.remove(bakeIdx)
                        lastBakeCacheHashes.remove(bakeIdx)
                    } else if (outcome.uploadedId != null) {
                        resolvedBaked[bakeIdx] = outcome.uploadedId
                        lastBakedTextures[bakeIdx] = outcome.uploadedId
                        lastBakeCacheHashes[bakeIdx] = hashId
                    } else {
                        recordLayerFailure(layer)
                    }
                }

                val teBytes = AvatarLayerCompositor.buildBakedTextureEntry(resolvedBaked, hasSkirt).serialize()
                val avatarSize = VisualParams.computeAvatarSize(params)
                val appSerial = appearanceSerial.getAndIncrement()
                val wearableData = hashes.mapNotNull { (bakeIdx, _) ->
                    lastBakeCacheHashes[bakeIdx]?.let { bakeIdx to it }
                }
                c.send(
                    Messages.agentSetAppearance(
                        agentId = bakeAgent,
                        sessionId = bakeSession,
                        serialNum = appSerial,
                        size = avatarSize,
                        visualParams = params,
                        textureEntry = teBytes,
                        wearableData = wearableData,
                        hoverZ = activeAvatarHoverZ(appearance),
                    ),
                )
            }
            if (failedLayers.isNotEmpty()) {
                val layerNames = failedLayers.joinToString(", ") { it.name.lowercase() }
                throw java.io.IOException("Failed to bake/upload texture(s) for $layerNames.")
            }
        }
    }

    private fun hasValidTextureForLayer(
        layer: BakedTextureLayer,
        wearableType: WearableType,
        wearables: Map<WearableType, List<WornWearable>>,
        parsedCache: Map<UUID, LLWearable?>,
    ): LayerTexturePresence {
        with(session) {
            val wornList = wearables[wearableType].orEmpty()
            if (wornList.isEmpty()) return LayerTexturePresence.NO_TEXTURE
            val slots = layer.textureSlotsFor(wearableType)
            if (slots.isEmpty()) return LayerTexturePresence.NO_TEXTURE
            var hasFetchFailure = false
            for (worn in wornList) {
                val cacheKey = if (worn.assetId != Messages.NULL_UUID) worn.assetId else worn.itemId
                val parsed = parsedCache[cacheKey]
                if (parsed == null) {
                    hasFetchFailure = true
                    continue
                }
                val textures = parsed.textures
                for (slotEntry in slots) {
                    val texId = textures[slotEntry.teIndex] ?: continue
                    if (!AvatarTextureSlots.isUnsetTexture(texId) &&
                        !AvatarTextureSlots.isInvisibleTexture(texId)
                    ) {
                        return LayerTexturePresence.HAS_TEXTURE
                    }
                }
            }
            return if (hasFetchFailure) LayerTexturePresence.FETCH_FAILED else LayerTexturePresence.NO_TEXTURE
        }
    }

    private suspend fun streamCompositeWearableLayer(
        layer: BakedTextureLayer,
        wearables: Map<WearableType, List<WornWearable>>,
        parsedCache: Map<UUID, LLWearable?>,
        rawTextures: Map<UUID, ByteArray?>,
        decodeTargetPx: Int,
        strictDecodeBound: Boolean,
    ): StreamedLayerCompositeOutcome {
        with(session) {
            var compositor: AvatarLayerCompositor.StreamingCompositor? = null

            for (wType in layer.contributingWearables) {
                val slotsForWearable = layer.textureSlotsFor(wType)
                if (slotsForWearable.isEmpty()) continue
                for (worn in wearables[wType].orEmpty()) {
                    val cacheKey = if (worn.assetId != Messages.NULL_UUID) worn.assetId else worn.itemId
                    val parsed = parsedCache[cacheKey] ?: return StreamedLayerCompositeOutcome.Failed
                    val textures = parsed.textures
                    if (textures.isEmpty()) continue
                    val (tintR, tintG, tintB) = AvatarLayerCompositor.extractWearableTint(wType, parsed.parameters)
                    for (slotEntry in slotsForWearable) {
                        val texId = textures[slotEntry.teIndex] ?: continue
                        if (AvatarTextureSlots.isUnsetTexture(texId)) continue
                        if (AvatarTextureSlots.isInvisibleTexture(texId)) {
                            if (slotEntry.isAlphaMask) {
                                val activeCompositor = compositor
                                    ?: AvatarLayerCompositor.startStreaming(layer).also { compositor = it }
                                activeCompositor.blend(
                                    image = ZERO_ALPHA_MASK_IMAGE,
                                    isAlphaMask = true,
                                )
                            }
                            continue
                        }
                        val j2k = rawTextures[texId] ?: return StreamedLayerCompositeOutcome.Failed
                        currentCoroutineContext().ensureActive()
                        val decoded = AvatarLayerCompositor.decodeBounded(
                            j2kBytes = j2k,
                            targetSize = decodeTargetPx,
                            strictBound = strictDecodeBound,
                        ) ?: return StreamedLayerCompositeOutcome.Failed
                        val activeCompositor = compositor
                            ?: AvatarLayerCompositor.startStreaming(layer).also { compositor = it }
                        activeCompositor.blend(
                            image = decoded,
                            isAlphaMask = slotEntry.isAlphaMask,
                            tintR = tintR,
                            tintG = tintG,
                            tintB = tintB,
                        )
                    }
                }
            }
            val activeCompositor = compositor ?: return StreamedLayerCompositeOutcome.Empty
            currentCoroutineContext().ensureActive()
            return StreamedLayerCompositeOutcome.Baked(activeCompositor.encodeToJ2k())
        }
    }

    suspend fun fetchWearableAssetInternal(
        assetId: UUID,
        wearableType: WearableType,
        viewerAssetCap: String?,
        httpTimeoutMs: Int,
        fetchSemaphore: Semaphore? = null,
        cacheWriteScope: CoroutineScope? = null,
    ): WearableAssetFetchOutcome {
        with(session) {
            if (assetId == Messages.NULL_UUID) {
                return WearableAssetFetchOutcome.Failure(
                    httpDetail = null,
                    udpDetail = "wearable has no readable asset ID",
                )
            }
            val cacheKey = wearableAssetCacheKey(wearableType, assetId)
            val cachedWearable = withContext(Dispatchers.IO) {
                val primary = assetDiskCache?.get(cacheKey)
                if (primary != null && primary.isNotEmpty()) {
                    val parsed = try {
                        LLWearable.parse(primary)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    if (parsed != null) return@withContext parsed
                }
                if (wearableType == WearableType.SHAPE) {
                    val legacy = assetDiskCache?.get("wearable_$assetId")
                    if (legacy != null && legacy.isNotEmpty()) {
                        val parsed = try {
                            LLWearable.parse(legacy)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        }
                        if (parsed != null) return@withContext parsed
                    }
                }
                null
            }
            if (cachedWearable != null) {
                return WearableAssetFetchOutcome.Success(cachedWearable)
            }

            val expectedDirGen = assetDiskCache?.dirGeneration()
            val normalizedCap = viewerAssetCap?.takeIf { it.isNotBlank() }

            suspend fun <T> withOptionalPermit(block: suspend () -> T): T = if (fetchSemaphore != null) {
                fetchSemaphore.withPermit {
                    currentCoroutineContext().ensureActive()
                    block()
                }
            } else {
                currentCoroutineContext().ensureActive()
                block()
            }

            suspend fun persistCache(bytes: ByteArray) {
                if (assetDiskCache == null) return
                if (cacheWriteScope != null) {
                    val _ = cacheWriteScope.launch(Dispatchers.IO) {
                        cacheWearableAssetBytes(wearableType, assetId, bytes, expectedDirGeneration = expectedDirGen)
                    }
                } else {
                    cacheWearableAssetBytes(wearableType, assetId, bytes, expectedDirGeneration = expectedDirGen)
                }
            }

            var httpDetail: String? = null
            var lastCause: Throwable? = null
            if (normalizedCap != null) {
                val paramName = if (wearableType.isBodyPart) "bodypart_id" else "clothing_id"
                val url = ViewerSession.viewerAssetUrl(normalizedCap, paramName, assetId)
                val resp = withOptionalPermit {
                    try {
                        http.get(url, mapOf("Accept" to "application/octet-stream"), httpTimeoutMs)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        lastCause = e
                        httpDetail = "request failed (${e.message?.takeIf { it.isNotBlank() } ?: e::class.simpleName})"
                        null
                    }
                }
                if (resp != null) {
                    when {
                        !resp.ok -> {
                            httpDetail = "HTTP ${resp.status}"
                        }

                        resp.body.isEmpty() -> {
                            httpDetail = "HTTP ${resp.status} empty body"
                        }

                        else -> {
                            val parsed = try {
                                LLWearable.parse(resp.body)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                lastCause = e
                                httpDetail = "HTTP ${resp.status} invalid wearable (${e.message?.takeIf { it.isNotBlank() } ?: e::class.simpleName})"
                                null
                            }
                            if (parsed != null) {
                                persistCache(resp.body)
                                return WearableAssetFetchOutcome.Success(parsed)
                            }
                        }
                    }
                }
            }

            val assetType = if (wearableType.isBodyPart) 13 else 5
            val udpBytes = withOptionalPermit {
                fetchAssetBytesViaUdp(assetId, assetType)?.takeIf { it.isNotEmpty() }
            }
            val udpDetail = if (udpBytes == null) {
                "UDP TransferRequest returned no data"
            } else {
                val parsed = try {
                    LLWearable.parse(udpBytes)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastCause = e
                    null
                }
                if (parsed != null) {
                    persistCache(udpBytes)
                    return WearableAssetFetchOutcome.Success(parsed)
                }
                "UDP TransferRequest returned invalid wearable (${lastCause?.message?.takeIf { it.isNotBlank() } ?: "parse failed"})"
            }

            return WearableAssetFetchOutcome.Failure(
                httpDetail = httpDetail,
                udpDetail = udpDetail,
                cause = lastCause,
            )
        }
    }

    suspend fun fetchWearableAsset(
        worn: WornWearable,
        viewerAssetCap: String?,
        fetchSemaphore: Semaphore,
        cacheWriteScope: CoroutineScope,
    ): LLWearable? = with(session) {
        when (
            val outcome = fetchWearableAssetInternal(
                assetId = worn.assetId,
                wearableType = worn.wearableType,
                viewerAssetCap = viewerAssetCap,
                httpTimeoutMs = 15_000,
                fetchSemaphore = fetchSemaphore,
                cacheWriteScope = cacheWriteScope,
            )
        ) {
            is WearableAssetFetchOutcome.Success -> outcome.wearable
            is WearableAssetFetchOutcome.Failure -> null
        }
    }

    private suspend fun fetchRawTextureBytes(
        textureCap: String?,
        textureId: UUID,
        fetchSemaphore: Semaphore,
        cacheWriteScope: CoroutineScope,
    ): ByteArray? {
        with(session) {
            val cacheKey = textureAssetCacheKey(textureId)
            val rawTextureCache = textureDiskCache ?: assetDiskCache
            val cached = rawTextureCache?.get(cacheKey)
            if (cached != null && cached.isNotEmpty()) return cached
            val expectedDirGen = rawTextureCache?.dirGeneration()

            val fetchedBytes = fetchSemaphore.withPermit {
                currentCoroutineContext().ensureActive()
                if (!textureCap.isNullOrBlank()) {
                    val url = ViewerSession.viewerAssetUrl(textureCap, "texture_id", textureId)
                    val resp = try {
                        http.get(url, mapOf("Accept" to "image/x-j2c, application/octet-stream"), 15_000)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    if (resp != null && resp.ok && resp.body.isNotEmpty()) {
                        return@withPermit resp.body
                    }
                }
                fetchRawTextureBytesViaUdp(textureId)?.takeIf { it.isNotEmpty() }
            } ?: return null
            rawTextureCache?.let { cache ->
                val _ = cacheWriteScope.launch(Dispatchers.IO) {
                    cache.put(cacheKey, fetchedBytes, expectedDirGeneration = expectedDirGen)
                }
            }
            return fetchedBytes
        }
    }

    suspend fun fetchAssetBytesViaUdp(assetId: UUID, assetType: Int): ByteArray? {
        with(session) {
            val c = circuit ?: return null
            if (_state.value != ConnectionState.CONNECTED) return null
            val transferId = UUID.randomUUID()
            val pending = PendingUdpTransfer(transferId)
            activeUdpTransfers[transferId] = pending
            var completed = false
            try {
                c.send(Messages.transferAssetRequest(transferId, assetId, assetType))
                val result = withTimeoutOrNull(udpTransferTimeoutMs) { pending.completion.await() }
                completed = pending.completion.isCompleted
                return result
            } finally {
                activeUdpTransfers.remove(transferId, pending)
                if (!completed) {
                    circuit?.send(Messages.transferAbort(transferId))
                }
            }
        }
    }

    suspend fun fetchRawTextureBytesViaUdp(textureId: UUID): ByteArray? {
        with(session) {
            val c = circuit ?: return null
            if (_state.value != ConnectionState.CONNECTED) return null
            val pending = PendingUdpImage(textureId)
            val existing = activeUdpImages.putIfAbsent(textureId, pending)
            val target = existing ?: pending
            var completed = false
            try {
                if (existing == null) {
                    c.send(Messages.requestImage(agentId, sessionId, textureId))
                }
                val result = withTimeoutOrNull(udpImageTimeoutMs) { target.completion.await() }
                completed = target.completion.isCompleted
                return result
            } finally {
                if (existing == null) {
                    activeUdpImages.remove(textureId, pending)
                    if (!completed) {
                        circuit?.send(
                            Messages.requestImage(
                                agentId = agentId,
                                sessionId = sessionId,
                                imageId = textureId,
                                discardLevel = -1,
                                downloadPriority = 0.0f,
                                packet = 0L,
                                type = 0,
                            ),
                        )
                    }
                }
            }
        }
    }

    fun onTransferInfo(m: Incoming.TransferInfo) {
        with(session) {
            val pending = activeUdpTransfers[m.transferId] ?: return
            var abortTransfer = false
            synchronized(pending) {
                if (pending.completion.isCompleted) return
                val isOk = m.status == Messages.TRANSFER_STATUS_OK || m.status == Messages.TRANSFER_STATUS_DONE
                if (!isOk || m.size < 0 || m.size > MAX_UDP_ASSET_BYTES) {
                    if (!isOk) {
                        pending.failureStatus = m.status
                    }
                    abortTransfer = m.size > MAX_UDP_ASSET_BYTES
                    activeUdpTransfers.remove(m.transferId, pending)
                    pending.completion.complete(null)
                } else if (m.size == 0 && m.status == Messages.TRANSFER_STATUS_DONE) {
                    activeUdpTransfers.remove(m.transferId, pending)
                    pending.completion.complete(ByteArray(0))
                } else {
                    pending.expectedSize = m.size
                    tryCompleteUdpTransferLocked(pending)
                }
            }
            if (abortTransfer) {
                circuit?.send(Messages.transferAbort(m.transferId, m.channelType))
            }
        }
    }

    fun onTransferPacket(m: Incoming.TransferPacket) {
        with(session) {
            val pending = activeUdpTransfers[m.transferId] ?: return
            var abortTransfer = false
            synchronized(pending) {
                if (pending.completion.isCompleted) return
                val isOk = m.status == Messages.TRANSFER_STATUS_OK || m.status == Messages.TRANSFER_STATUS_DONE
                if (!isOk || m.packet < 0 || m.packet >= MAX_UDP_ASSET_PACKETS) {
                    if (!isOk) {
                        pending.failureStatus = m.status
                    }
                    abortTransfer = m.packet >= MAX_UDP_ASSET_PACKETS
                    activeUdpTransfers.remove(m.transferId, pending)
                    pending.completion.complete(null)
                } else {
                    val prev = pending.packets.put(m.packet, m.data)
                    val delta = m.data.size - (prev?.size ?: 0)
                    pending.bufferedBytes += delta
                    if (pending.bufferedBytes > MAX_UDP_ASSET_BYTES) {
                        abortTransfer = true
                        activeUdpTransfers.remove(m.transferId, pending)
                        pending.completion.complete(null)
                    } else {
                        if (m.status == Messages.TRANSFER_STATUS_DONE) {
                            pending.finalPacketIndex = m.packet
                        }
                        tryCompleteUdpTransferLocked(pending)
                    }
                }
            }
            if (abortTransfer) {
                circuit?.send(Messages.transferAbort(m.transferId, m.channelType))
            }
        }
    }

    private fun tryCompleteUdpTransferLocked(pending: PendingUdpTransfer) {
        with(session) {
            val lastIdx = pending.finalPacketIndex ?: return
            if (pending.packets.size < lastIdx + 1) return
            for (i in 0..lastIdx) {
                if (i !in pending.packets) return
            }
            val out = java.io.ByteArrayOutputStream(pending.bufferedBytes)
            for (i in 0..lastIdx) {
                out.write(pending.packets[i]!!)
            }
            val bytes = out.toByteArray()
            activeUdpTransfers.remove(pending.transferId, pending)
            pending.completion.complete(bytes)
        }
    }

    fun onTransferAbort(m: Incoming.TransferAbort) {
        with(session) {
            val pending = activeUdpTransfers.remove(m.transferId) ?: return
            synchronized(pending) {
                pending.failureStatus = Messages.TRANSFER_STATUS_ABORT
                pending.completion.complete(null)
            }
        }
    }

    fun onImageData(m: Incoming.ImageData) {
        with(session) {
            val pending = activeUdpImages[m.imageId] ?: return
            synchronized(pending) {
                if (pending.completion.isCompleted) return
                if (m.size <= 0L || m.size > MAX_UDP_IMAGE_BYTES.toLong() || m.packets <= 0 || m.packets > MAX_UDP_IMAGE_PACKETS) {
                    activeUdpImages.remove(m.imageId, pending)
                    pending.completion.complete(null)
                    return
                }
                val prev = pending.packets.put(0, m.data)
                pending.bufferedBytes += m.data.size - (prev?.size ?: 0)
                if (pending.bufferedBytes > MAX_UDP_IMAGE_BYTES) {
                    activeUdpImages.remove(m.imageId, pending)
                    pending.completion.complete(null)
                    return
                }
                pending.expectedSize = m.size.toInt()
                pending.totalPackets = m.packets
                tryCompleteUdpImageLocked(pending)
            }
        }
    }

    fun onImagePacket(m: Incoming.ImagePacket) {
        with(session) {
            val pending = activeUdpImages[m.imageId] ?: return
            synchronized(pending) {
                if (pending.completion.isCompleted) return
                if (m.packet <= 0 || m.packet >= MAX_UDP_IMAGE_PACKETS) {
                    activeUdpImages.remove(m.imageId, pending)
                    pending.completion.complete(null)
                    return
                }
                val prev = pending.packets.put(m.packet, m.data)
                pending.bufferedBytes += m.data.size - (prev?.size ?: 0)
                if (pending.bufferedBytes > MAX_UDP_IMAGE_BYTES) {
                    activeUdpImages.remove(m.imageId, pending)
                    pending.completion.complete(null)
                    return
                }
                tryCompleteUdpImageLocked(pending)
            }
        }
    }

    private fun tryCompleteUdpImageLocked(pending: PendingUdpImage) {
        with(session) {
            val total = pending.totalPackets ?: return
            if (pending.packets.size < total) return
            for (i in 0 until total) {
                if (i !in pending.packets) return
            }
            val out = java.io.ByteArrayOutputStream(pending.bufferedBytes)
            for (i in 0 until total) {
                out.write(pending.packets[i]!!)
            }
            val assembled = out.toByteArray()
            val expected = pending.expectedSize
            val bytes = if (expected != null && expected in 1 until assembled.size) {
                assembled.copyOf(expected)
            } else {
                assembled
            }
            activeUdpImages.remove(pending.imageId, pending)
            pending.completion.complete(bytes)
        }
    }

    fun onImageNotInDatabase(m: Incoming.ImageNotInDatabase) {
        with(session) {
            val pending = activeUdpImages.remove(m.imageId) ?: return
            synchronized(pending) {
                pending.completion.complete(null)
            }
        }
    }

    fun cancelAllUdpDownloads() {
        with(session) {
            val transfers = activeUdpTransfers.values.toList()
            activeUdpTransfers.clear()
            for (t in transfers) {
                t.completion.cancel()
            }
            val images = activeUdpImages.values.toList()
            activeUdpImages.clear()
            for (img in images) {
                img.completion.cancel()
            }
        }
    }

    // A script/notecard save whose new_asset comes back as a blank/invisible/
    // BoM texture sentinel is masked exactly like the null UUID: it names no
    // readable text asset, so it must never be cached under a sentinel
    // script/notecard key, stamped onto the inventory/task item, or handed
    // back as the new asset id. (Texture uploads keep parseNonNilLlsdUuid:
    // blank/invisible are real texture assets there.)
    fun parseReadableTextAssetId(raw: Any?): UUID? = parseNonNilLlsdUuid(raw)?.takeUnless { isSentinelTextAssetId(it) }

    fun parseNonNilLlsdUuid(raw: Any?): UUID? = with(session) {
        when (raw) {
            is UUID -> raw

            is String -> raw.trim().takeIf { it.isNotEmpty() }?.let { trimmed ->
                runCatching { UUID.fromString(trimmed) }.getOrNull()
            }

            else -> null
        }?.takeUnless { it == Messages.NULL_UUID }
    }

    suspend fun uploadLegacyBakedTexture(
        j2kBytes: ByteArray,
        uploadSemaphore: Semaphore,
    ): UUID? {
        with(session) {
            val uploadBakedCap = _capabilities.value["UploadBakedTexture"]?.takeIf { it.isNotBlank() }
            if (uploadBakedCap != null) {
                val uploaded = try {
                    val step1 = uploadSemaphore.withPermit {
                        currentCoroutineContext().ensureActive()
                        http.post(
                            uploadBakedCap,
                            Llsd.toXml(emptyMap<String, Any?>()).toByteArray(Charsets.UTF_8),
                            "application/llsd+xml",
                            mapOf("Accept" to "application/llsd+xml"),
                            20_000,
                        )
                    }
                    if (!step1.ok) {
                        null
                    } else {
                        val m1 = Llsd.parseXml(step1.body).asLlsdMap()
                        val uploader = m1?.get("uploader")?.toString()?.takeIf { it.isNotBlank() }
                        if (uploader == null) {
                            null
                        } else {
                            validateUploaderUrl(uploader)
                            val step2 = uploadSemaphore.withPermit {
                                currentCoroutineContext().ensureActive()
                                http.post(
                                    uploader,
                                    j2kBytes,
                                    "application/octet-stream",
                                    mapOf("Accept" to "application/llsd+xml"),
                                    30_000,
                                )
                            }
                            if (!step2.ok) {
                                null
                            } else {
                                val m2 = Llsd.parseXml(step2.body).asLlsdMap()
                                // A BoM sentinel (IMG_USE_BAKED_*) in the completion
                                // reply names no minted bake: mask it like the null
                                // UUID so the asset_id fallback (or UDP upload) runs
                                // instead of committing the sentinel as the baked
                                // layer id and caching its hash. Blank/invisible
                                // stay real texture assets, as on texture uploads.
                                parseNonNilLlsdUuid(m2?.get("new_asset"))?.takeUnless {
                                    AvatarTextureSlots.isBomSentinel(it)
                                } ?: parseNonNilLlsdUuid(m2?.get("asset_id"))?.takeUnless {
                                    AvatarTextureSlots.isBomSentinel(it)
                                }
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (uploaded != null && uploaded != Messages.NULL_UUID) return uploaded
            }

            if (circuit != null && secureSessionId != Messages.NULL_UUID) {
                val uploaded = try {
                    uploadSemaphore.withPermit {
                        currentCoroutineContext().ensureActive()
                        udpAssetUploader.upload(
                            assetType = 0,
                            payload = j2kBytes,
                            secureSessionId = secureSessionId,
                            tempfile = true,
                            storeLocal = true,
                        ).assetId
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (uploaded != null && uploaded != Messages.NULL_UUID &&
                    !AvatarTextureSlots.isBomSentinel(uploaded)
                ) {
                    return uploaded
                }
            }
            return null
        }
    }

    fun handleRebakeAvatarTextures(requestedTextureId: UUID) {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED || circuit == null) return
            if (appearanceBakeCoordinator.isSsaEnabled) {
                // SSA grids bake server-side; trigger SSA sync without client-side compositing.
                syncAppearanceToGrid()
                return
            }
            val matchedIndices = HashSet<Int>()
            for ((bakeIdx, bakedId) in lastBakedTextures) {
                if (bakedId == requestedTextureId) matchedIndices += bakeIdx
            }
            val sceneTe = scene.avatarAppearance(selfId)?.textures
            if (sceneTe != null) {
                for (layer in BakedTextureLayer.entries) {
                    if (layer.textureEntrySlot in sceneTe.explicitFaces &&
                        sceneTe.face(layer.textureEntrySlot).textureId == requestedTextureId
                    ) {
                        matchedIndices += layer.bakeIndex
                    }
                }
            }
            val targets = if (matchedIndices.isNotEmpty()) {
                matchedIndices
            } else {
                BakedTextureLayer.entries.map { it.bakeIndex }.toSet()
            }
            syncAppearanceToGrid(forcedRebakeIndices = targets)
        }
    }

    /**
     * Enqueues `AgentIsNowWearing` (and `AgentWearablesRequest` if any worn item lacks an asset ID).
     * Invoked exclusively from [WornWearablesStore.mutate] / [WornWearablesStore.updateAndTransmit]
     * while `wearablesSyncLock` is held so outgoing wire packets match commit order.
     */
    fun sendWornWearablesLocked(wearablesMap: Map<WearableType, List<WornWearable>>): Boolean {
        with(session) {
            val c = circuit ?: return false
            val list = flattenWornWearables(wearablesMap).take(WearableType.MAX_WORN_WEARABLES)
            c.send(Messages.agentIsNowWearing(agentId, sessionId, list.map { it.itemId to it.wearableType.code }, includeAllSlots = true))
            if (list.any { it.assetId == Messages.NULL_UUID }) {
                c.send(Messages.agentWearablesRequest(agentId, sessionId))
            }
            return true
        }
    }

    fun resolveAttachmentPointId(itemId: UUID): Int? {
        with(session) {
            val inv = _inventory.value
            val targetId = inv.findItem(itemId)?.let { inv.linkTargetId(it) } ?: itemId
            return attachmentStateReconciler.resolvePointId(targetId, scene, selfId)
                ?: if (targetId != itemId) attachmentStateReconciler.resolvePointId(itemId, scene, selfId) else null
        }
    }

    fun classifyAttachmentSlot(
        itemId: UUID,
        targetId: UUID = itemId,
    ): AttachmentSlotKind {
        val resolvedPointId = resolveAttachmentPointId(targetId)
            ?: if (itemId != targetId) resolveAttachmentPointId(itemId) else null
        return WornAttachmentTracker.classifyPointId(resolvedPointId)
    }

    fun parseCategoryVersionUuids(raw: Map<String, Int>): Map<UUID, Int> {
        with(session) {
            if (raw.isEmpty()) return emptyMap()
            val parsed = LinkedHashMap<UUID, Int>(raw.size)
            for ((idStr, ver) in raw) {
                runCatching { UUID.fromString(idStr) }.getOrNull()?.let { uuid ->
                    parsed[uuid] = ver
                }
            }
            return parsed
        }
    }

    fun applyCategoryVersions(versions: Map<UUID, Int>) {
        with(session) {
            if (versions.isEmpty()) return
            updateInventoryState { st, _ ->
                var changed = false
                val nextFolders = LinkedHashMap(st.folders)
                for ((fid, ver) in versions) {
                    val existing = nextFolders[fid] ?: continue
                    if (ver > existing.version) {
                        nextFolders[fid] = existing.copy(version = ver)
                        changed = true
                    }
                }
                if (changed) st.copy(folders = nextFolders) else st
            }
        }
    }

    private suspend fun createInventoryLinksBatched(
        folderId: UUID,
        links: List<AisLinkRequest>,
    ): BatchedLinkCreationOutcome {
        with(session) {
            if (links.isEmpty()) {
                return BatchedLinkCreationOutcome(
                    confirmedCount = 0,
                    unconfirmedCount = 0,
                    failedCount = 0,
                    needsFolderRefresh = false,
                    firstError = null,
                )
            }
            val repo = inventoryRepository()
            val beforeIds = _inventory.value.items[folderId].orEmpty().mapTo(HashSet()) { it.id }
            val confirmedIds = HashSet<UUID>()
            val unconfirmedLinks = ArrayList<AisLinkRequest>()
            var confirmedCount = 0
            var failedCount = 0
            var needsFolderRefresh = false
            var firstError: Throwable? = null

            for (chunk in links.chunked(AisClient.MAX_LINKS_PER_BATCH)) {
                var partialException: PartialBatchCreateLinksException? = null
                val batchResult = try {
                    repo.createLinksWithVersions(folderId.toString(), chunk)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: PartialBatchCreateLinksException) {
                    partialException = e
                    e.partialResult
                } catch (e: AisHttpException) {
                    if (e.statusCode in 200..299) {
                        unconfirmedLinks += chunk
                        needsFolderRefresh = true
                        continue
                    }
                    failedCount += chunk.size
                    if (firstError == null) firstError = e
                    continue
                } catch (e: Exception) {
                    failedCount += chunk.size
                    if (firstError == null) firstError = e
                    continue
                }

                val versions = parseCategoryVersionUuids(batchResult.updatedCategoryVersions)
                if (versions.isNotEmpty()) {
                    applyCategoryVersions(versions)
                }

                val createdCount = if (partialException != null) {
                    minOf(chunk.size, batchResult.value.size)
                } else {
                    chunk.size
                }

                var chunkConfirmed = 0
                var chunkInvalid = 0
                for (index in 0 until createdCount) {
                    val rawId = batchResult.value.getOrNull(index)?.trim().orEmpty()
                    if (rawId.isEmpty()) {
                        unconfirmedLinks += chunk[index]
                        needsFolderRefresh = true
                        continue
                    }
                    val parsed = runCatching { UUID.fromString(rawId) }.getOrNull()
                    val isValid = parsed != null &&
                        parsed != Messages.NULL_UUID &&
                        parsed != folderId &&
                        !rawId.equals(chunk[index].targetId, ignoreCase = true)
                    if (isValid) {
                        confirmedIds += parsed
                        chunkConfirmed++
                    } else if (batchResult.usedAis) {
                        chunkInvalid++
                        if (firstError == null) {
                            firstError = IllegalStateException("Inventory service returned invalid outfit link UUID: '$rawId'")
                        }
                    } else {
                        unconfirmedLinks += chunk[index]
                        needsFolderRefresh = true
                    }
                }

                if (createdCount > 0) {
                    confirmedCount += chunkConfirmed
                    failedCount += chunkInvalid
                }

                if (partialException != null) {
                    val boundedFailedCount = partialException.failedIndices.count { it in chunk.indices }
                    val remainingCount = if (boundedFailedCount > 0) {
                        minOf(boundedFailedCount, chunk.size - createdCount)
                    } else {
                        chunk.size - createdCount
                    }
                    val cause = partialException.firstError
                    if (cause is AisHttpException && cause.statusCode in 200..299) {
                        if (remainingCount > 0) {
                            unconfirmedLinks += chunk.subList(createdCount, createdCount + remainingCount)
                        }
                        needsFolderRefresh = true
                    } else {
                        failedCount += remainingCount
                        needsFolderRefresh = true
                        if (firstError == null) firstError = cause
                    }
                }
            }

            if (unconfirmedLinks.isNotEmpty()) {
                var refreshError: Throwable? = null
                val refreshed = try {
                    fetchInventoryFolder(folderId, force = true)
                    true
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    refreshError = t
                    false
                }
                if (!refreshed) {
                    failedCount += unconfirmedLinks.size
                    needsFolderRefresh = true
                    if (firstError == null) {
                        firstError = java.io.IOException(
                            "Failed to verify ${unconfirmedLinks.size} unconfirmed inventory link(s) via folder refresh.",
                            refreshError,
                        )
                    }
                } else {
                    val refreshedItems = _inventory.value.items[folderId].orEmpty()
                    val matchedIds = HashSet<UUID>()
                    var missingCount = 0
                    for (req in unconfirmedLinks) {
                        val targetUuid = runCatching { UUID.fromString(req.targetId) }.getOrNull()
                        val candidates = if (targetUuid != null) {
                            refreshedItems.filter { candidate ->
                                candidate.id != Messages.NULL_UUID &&
                                    candidate.id != targetUuid &&
                                    candidate.id != folderId &&
                                    candidate.id !in beforeIds &&
                                    candidate.id !in confirmedIds &&
                                    candidate.id !in matchedIds &&
                                    candidate.assetType == req.assetType &&
                                    candidate.assetId == targetUuid
                            }
                        } else {
                            emptyList()
                        }
                        val matched = candidates.firstOrNull { it.name.equals(req.name, ignoreCase = true) }
                            ?: candidates.firstOrNull()
                        if (matched != null) {
                            matchedIds += matched.id
                            confirmedCount++
                        } else {
                            missingCount++
                        }
                    }
                    if (missingCount > 0) {
                        failedCount += missingCount
                        needsFolderRefresh = true
                        if (firstError == null) {
                            firstError = java.io.IOException(
                                "Server did not confirm $missingCount of ${unconfirmedLinks.size} unconfirmed inventory link(s).",
                            )
                        }
                    }
                }
            }

            return BatchedLinkCreationOutcome(
                confirmedCount = confirmedCount,
                unconfirmedCount = 0,
                failedCount = failedCount,
                needsFolderRefresh = needsFolderRefresh,
                firstError = firstError,
            )
        }
    }

    fun needsLinkTargetFetch(item: InventoryItem, inv: InventoryState = session._inventory.value): Boolean {
        with(session) {
            val resolution = wearingLinkResolver.resolve(item, inv) as? WearingLinkResolution.NeedsFetch
                ?: return false
            return allWornWearables().none { it.itemId == resolution.targetId && it.assetId != Messages.NULL_UUID }
        }
    }

    /**
     * Equip a clothing (`assetType == 5`) or body-part (`assetType == 13`) wearable via
     * `AgentWearablesUpdate` + `AgentIsNowWearing`, sync its Current Outfit Folder link, and push
     * `AgentSetAppearance`. Objects/meshes (`assetType == 6 || 49`) are routed to [attachInventoryItemResult].
     *
     * Single-layer slots (`isBodyPart` or `PHYSICS`) are always replaced. Stackable clothing and
     * Bakes on Mesh slots append when [replace] is `false` and replace the slot when [replace] is `true`.
     */
    fun wearItemResult(item: InventoryItem, replace: Boolean = false): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            if (!canQueueWearLinkTargetPrefetch(item)) {
                outfitMutationBusyResult()?.let { return it }
            }
            return wearItemResultInternal(item, replace)
        }
    }

    fun wearItemResultInternal(item: InventoryItem, replace: Boolean = false): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            val inv = _inventory.value
            when (val resolution = wearingLinkResolver.resolve(item, inv)) {
                is WearingLinkResolution.InTrash -> {
                    val msg = "Restore \"${resolution.item.name}\" from Trash before wearing it."
                    _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.ItemInTrashBeforeAction(resolution.item.name, TrashBlockedAction.WEAR)))
                    return OutfitActionResult.Failed(msg)
                }

                is WearingLinkResolution.Broken -> {
                    val msg = "Could not load linked item \"${item.name}\""
                    _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.LinkedItemLoadFailed(item.name)))
                    if (item.invType == 18) {
                        requestAgentWearables()
                    }
                    return OutfitActionResult.Failed(msg)
                }

                is WearingLinkResolution.NeedsFetch -> {
                    val isAttachmentLink = resolution.unresolvedLink.invType == 6 ||
                        resolution.unresolvedLink.invType == 17 ||
                        resolution.unresolvedLink.invType == 22
                    if (needsLinkTargetFetch(item, inv)) {
                        if (!isAttachmentLink && !rlva.canAddOutfit()) {
                            val msg = "Outfit changes are restricted by RLVa"
                            _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.RlvaOutfitRestricted))
                            return OutfitActionResult.BlockedByRlva(msg)
                        }
                        if (!hasItemFetchCapability()) {
                            val msg = "Could not load linked item \"${item.name}\""
                            _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.LinkedItemLoadFailed(item.name)))
                            if (!isAttachmentLink) {
                                requestAgentWearables()
                            }
                            return OutfitActionResult.Failed(msg)
                        }
                        if (!inFlightLinkTargetFetches.add(resolution.targetId)) {
                            return OutfitActionResult.Success(
                                itemCount = 1,
                                detail = "Already loading linked item \"${item.name}\"...",
                            )
                        }
                        scope.launch {
                            try {
                                ensureLinkTargetsLoaded(listOf(resolution.unresolvedLink))
                                withOutfitMutationLock {
                                    if (!isConnectedForOutfitAction()) return@withOutfitMutationLock
                                    val updatedInv = _inventory.value
                                    when (val refreshed = wearingLinkResolver.resolve(item, updatedInv)) {
                                        is WearingLinkResolution.InTrash -> {
                                            val _ = _notices.tryEmit(
                                                ViewerNotice.Error("Restore \"${refreshed.item.name}\" from Trash before wearing it.", typedReason = SessionNoticeReason.ItemInTrashBeforeAction(refreshed.item.name, TrashBlockedAction.WEAR)),
                                            )
                                        }

                                        is WearingLinkResolution.Resolved -> {
                                            val _ = wearResolvedItem(refreshed.targetItem, replace, sourceItemId = item.id)
                                        }

                                        is WearingLinkResolution.Broken,
                                        is WearingLinkResolution.NeedsFetch,
                                        -> {
                                            val _ = _notices.tryEmit(
                                                ViewerNotice.Error("Could not load linked item \"${item.name}\"", typedReason = SessionNoticeReason.LinkedItemLoadFailed(item.name)),
                                            )
                                            if (!isAttachmentLink) {
                                                requestAgentWearables()
                                            }
                                        }
                                    }
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                val msg = e.message?.takeIf { it.isNotBlank() }
                                    ?: "Could not load linked item \"${item.name}\""
                                val _ = _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.LinkedItemLoadFailed(item.name, e.message?.takeIf { it.isNotBlank() })))
                            } finally {
                                val _ = inFlightLinkTargetFetches.remove(resolution.targetId)
                            }
                        }
                        return OutfitActionResult.Success(itemCount = 1, detail = "Loading linked item \"${item.name}\"...")
                    }
                    val resolved = resolveLinkedItem(item, inv)
                    if (inv.isItemOrTargetInTrash(item, resolved)) {
                        val msg = "Restore \"${resolved.name}\" from Trash before wearing it."
                        _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.ItemInTrashBeforeAction(resolved.name, TrashBlockedAction.WEAR)))
                        return OutfitActionResult.Failed(msg)
                    }
                    return wearResolvedItem(resolved, replace, sourceItemId = item.id)
                }

                is WearingLinkResolution.Resolved -> {
                    return wearResolvedItem(resolution.targetItem, replace, sourceItemId = item.id)
                }
            }
        }
    }

    fun copyLibraryItemToPersonalInventoryAndThen(
        resolved: InventoryItem,
        inv: InventoryState,
        actionVerb: String,
        onCopied: (InventoryItem) -> OutfitActionResult,
    ): OutfitActionResult {
        with(session) {
            if (resolved.isLink) {
                val msg = "Cannot copy inventory link \"${resolved.name}\"."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.CannotCopyInventoryLink(resolved.name)))
                return OutfitActionResult.Failed(msg)
            }
            if (!resolved.canOwnerCopy) {
                val msg = "Cannot copy \"${resolved.name}\" because you do not have copy permission."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.NoCopyPermission(resolved.name)))
                return OutfitActionResult.Failed(msg)
            }
            val targetFolderId = defaultFolderForAssetType(resolved.assetType)
            if (targetFolderId == Messages.NULL_UUID || inv.isLibraryFolder(targetFolderId)) {
                val msg = "Personal inventory is not ready yet; try again in a moment."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.PersonalInventoryNotReady))
                return OutfitActionResult.Failed(msg)
            }
            if (!inFlightLibraryItemCopies.add(resolved.id)) {
                return OutfitActionResult.Success(
                    itemCount = 1,
                    detail = "Already copying \"${resolved.name}\" to My Inventory…",
                )
            }
            scope.launch {
                try {
                    val copiedId = copyInventoryItemAsync(resolved.id, targetFolderId)
                    withOutfitMutationLock {
                        if (!isConnectedForOutfitAction()) return@withOutfitMutationLock
                        val latestInv = _inventory.value
                        val copiedItem = latestInv.findItem(copiedId)
                        if (copiedItem == null || latestInv.isLibraryItem(copiedItem)) {
                            val msg = "Could not copy \"${resolved.name}\" to My Inventory."
                            val _ = _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.CopyToMyInventoryFailed(resolved.name)))
                            return@withOutfitMutationLock
                        }
                        val _ = onCopied(copiedItem)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = e.message?.takeIf { it.isNotBlank() }
                        ?: "Could not copy \"${resolved.name}\" to My Inventory."
                    _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.CopyToMyInventoryFailed(resolved.name, e.message?.takeIf { it.isNotBlank() })))
                } finally {
                    val _ = inFlightLibraryItemCopies.remove(resolved.id)
                }
            }
            val statusText = "Copying \"${resolved.name}\" to My Inventory to $actionVerb…"
            system(statusText)
            return OutfitActionResult.Success(itemCount = 1, detail = statusText)
        }
    }

    private fun wearResolvedItem(
        resolved: InventoryItem,
        replace: Boolean = false,
        sourceItemId: UUID? = null,
    ): OutfitActionResult {
        with(session) {
            val slot = resolveWearableType(resolved)
            if (slot == null) {
                return if (resolved.assetType == 6 || resolved.assetType == 49) {
                    attachInventoryItemResultInternal(resolved, attachmentPt = 0, add = !replace)
                } else {
                    OutfitActionResult.UnsupportedItem(
                        assetType = resolved.assetType,
                        detail = "\"${resolved.name}\" cannot be worn or attached.",
                    )
                }
            }
            val effectiveReplace = replace || !slot.allowsMultipleLayers
            val inv = _inventory.value
            if (inv.isLibraryItem(resolved)) {
                val current = wornWearables.value
                val existingList = current[slot].orEmpty()
                val replacedIds = if (effectiveReplace) {
                    existingList.map { it.itemId }.filter { it != resolved.id }.toSet()
                } else {
                    emptySet()
                }
                val layerName = slot.rlvaName
                if (!rlva.canAddOutfit(layerName) || (replacedIds.isNotEmpty() && !rlva.canRemoveOutfit(layerName))) {
                    val msg = "Outfit changes are restricted by RLVa"
                    _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.RlvaOutfitRestricted))
                    return OutfitActionResult.BlockedByRlva(msg)
                }
                val resolvedAssetId = resolved.assetId?.takeUnless { it == Messages.NULL_UUID }
                val matchingExisting = existingList.firstOrNull { it.itemId == resolved.id }
                val effectiveAssetId = resolvedAssetId
                    ?: matchingExisting?.assetId?.takeUnless { it == Messages.NULL_UUID }
                if (effectiveAssetId == null) {
                    val msg = "Could not load linked item \"${resolved.name}\""
                    _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.LinkedItemLoadFailed(resolved.name)))
                    requestAgentWearables()
                    return OutfitActionResult.Failed(msg)
                }
                if (!wornWearablesStore.isSyncedFromServer) {
                    if (wearablesRequestSent.compareAndSet(false, true)) {
                        circuit?.send(Messages.agentWearablesRequest(agentId, sessionId))
                    }
                    val msg = "Syncing current wearables from server; try again in a moment"
                    _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.WearablesSyncingFromServer))
                    return OutfitActionResult.Failed(msg)
                }
                val alreadyInSlot = existingList.any { it.itemId == resolved.id }
                val currentTotal = current.values.sumOf { it.size }
                val newTotal = currentTotal - replacedIds.size + if (alreadyInSlot) 0 else 1
                if (newTotal > WearableType.MAX_WORN_WEARABLES) {
                    val msg = "Cannot wear more than ${WearableType.MAX_WORN_WEARABLES} wearables at once"
                    val _ = _notices.tryEmit(
                        ViewerNotice.Error(
                            text = msg,
                            typedReason = SessionNoticeReason.MaxWornWearablesExceeded(WearableType.MAX_WORN_WEARABLES),
                            expectedUserError = true,
                        ),
                    )
                    return OutfitActionResult.Failed(msg)
                }
                return copyLibraryItemToPersonalInventoryAndThen(
                    resolved = resolved,
                    inv = inv,
                    actionVerb = "wear",
                ) { copiedItem ->
                    wearResolvedItem(copiedItem, replace)
                }
            }

            var committedReplacedIds: Set<UUID> = emptySet()
            var committedOrderDescriptions: Map<UUID, String> = emptyMap()
            var committedStackableOrder: Map<WearableType, List<UUID>> = emptyMap()
            var failureResult: OutfitActionResult? = null
            var noticeToEmit: ViewerNotice? = null
            var requestWearablesAfterLock = false
            var sendInitialWearablesRequestAfterLock = false
            enqueueGuardedWearableLayerOrderMutation(
                guardLayerOrder = slot.allowsMultipleLayers,
                triggerSync = true,
                mutateLocalState = {
                    commitWearableMutation(
                        invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.forWearItem(
                            slot = slot,
                            replace = effectiveReplace,
                            itemIds = setOfNotNull(sourceItemId, resolved.id),
                        ),
                    ) { current, syncedFromServer ->
                        val existingList = current[slot].orEmpty()
                        val replacedIds = if (effectiveReplace) {
                            existingList.map { it.itemId }.filter { it != resolved.id }.toSet()
                        } else {
                            emptySet()
                        }
                        val layerName = slot.rlvaName
                        if (!rlva.canAddOutfit(layerName) || (replacedIds.isNotEmpty() && !rlva.canRemoveOutfit(layerName))) {
                            val msg = "Outfit changes are restricted by RLVa"
                            noticeToEmit = ViewerNotice.Error(msg, typedReason = SessionNoticeReason.RlvaOutfitRestricted)
                            failureResult = OutfitActionResult.BlockedByRlva(msg)
                            return@commitWearableMutation WornWearablesStore.MutationDecision(current, Unit, commit = false, transmit = false)
                        }
                        val resolvedAssetId = resolved.assetId?.takeUnless { it == Messages.NULL_UUID }
                        val matchingExisting = existingList.firstOrNull { it.itemId == resolved.id }
                        val effectiveAssetId = resolvedAssetId
                            ?: matchingExisting?.assetId?.takeUnless { it == Messages.NULL_UUID }
                        if (effectiveAssetId == null) {
                            val msg = "Could not load linked item \"${resolved.name}\""
                            noticeToEmit = ViewerNotice.Error(msg, typedReason = SessionNoticeReason.LinkedItemLoadFailed(resolved.name))
                            requestWearablesAfterLock = true
                            failureResult = OutfitActionResult.Failed(msg)
                            return@commitWearableMutation WornWearablesStore.MutationDecision(current, Unit, commit = false, transmit = false)
                        }
                        if (!syncedFromServer) {
                            val msg = "Syncing current wearables from server; try again in a moment"
                            noticeToEmit = ViewerNotice.Error(msg, typedReason = SessionNoticeReason.WearablesSyncingFromServer)
                            sendInitialWearablesRequestAfterLock = true
                            failureResult = OutfitActionResult.Failed(msg)
                            return@commitWearableMutation WornWearablesStore.MutationDecision(current, Unit, commit = false, transmit = false)
                        }
                        val alreadyInSlot = existingList.any { it.itemId == resolved.id }
                        val currentTotal = current.values.sumOf { it.size }
                        val newTotal = currentTotal - replacedIds.size + if (alreadyInSlot) 0 else 1
                        if (newTotal > WearableType.MAX_WORN_WEARABLES) {
                            val msg = "Cannot wear more than ${WearableType.MAX_WORN_WEARABLES} wearables at once"
                            noticeToEmit = ViewerNotice.Error(
                                text = msg,
                                typedReason = SessionNoticeReason.MaxWornWearablesExceeded(WearableType.MAX_WORN_WEARABLES),
                                expectedUserError = true,
                            )
                            failureResult = OutfitActionResult.Failed(msg)
                            return@commitWearableMutation WornWearablesStore.MutationDecision(current, Unit, commit = false, transmit = false)
                        }
                        val newWorn = WornWearable(
                            wearableType = slot,
                            itemId = resolved.id,
                            assetId = effectiveAssetId,
                            name = resolved.name.ifBlank { slot.label },
                        )
                        val updated = LinkedHashMap(current)
                        updated[slot] = if (effectiveReplace) {
                            listOf(newWorn)
                        } else if (alreadyInSlot) {
                            existingList.map { if (it.itemId == resolved.id) newWorn else it }
                        } else {
                            existingList + newWorn
                        }
                        val updatedSlotLayers = updated[slot].orEmpty()
                        committedReplacedIds = replacedIds
                        committedOrderDescriptions = if (slot.allowsMultipleLayers) {
                            WearableLayerOrderPlanner.plan(mapOf(slot to updatedSlotLayers)).descriptionsByTargetId
                        } else {
                            emptyMap()
                        }
                        committedStackableOrder = buildStackableOrderBySlot(updated, setOf(slot))
                        WornWearablesStore.MutationDecision(updated, Unit, commit = true, transmit = true)
                    }
                },
                shouldEnqueueCofSync = { failureResult == null },
                cofMutation = {
                    cofCoordinator.syncAddItems(
                        itemsToLink = listOf(resolved),
                        replacedItemIds = committedReplacedIds,
                        wearableOrderDescriptions = committedOrderDescriptions,
                    )
                },
                resolveStackableOrderAfterMutation = { committedStackableOrder },
            )
            noticeToEmit?.let { val _ = _notices.tryEmit(it) }
            if (requestWearablesAfterLock) {
                requestAgentWearables()
            } else if (sendInitialWearablesRequestAfterLock && wearablesRequestSent.compareAndSet(false, true)) {
                circuit?.send(Messages.agentWearablesRequest(agentId, sessionId))
            }
            failureResult?.let { return it }
            system("Wearing ${resolved.name} (${slot.label})")
            return OutfitActionResult.Success(itemCount = 1, detail = "Wearing ${resolved.name} (${slot.label})")
        }
    }

    /**
     * Remove all worn clothing wearables from [wearableType], updating `AgentWearablesUpdate`,
     * `AgentIsNowWearing`, COF links, and `AgentSetAppearance`, returning a typed [OutfitActionResult].
     * Refuses to remove mandatory base body parts (`SHAPE`, `SKIN`, `HAIR`, `EYES`) or RLVa-locked layers.
     */
    fun takeOffWearableResult(wearableType: WearableType): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            outfitMutationBusyResult()?.let { return it }
            if (wearableType.isBodyPart) {
                _notices.tryEmit(ViewerNotice.Error("Cannot remove required body part (${wearableType.label}) without a replacement", typedReason = SessionNoticeReason.CannotRemoveRequiredBodyPart(wearableType)))
                return OutfitActionResult.MandatoryBodyPart(wearableType)
            }
            if (!rlva.canRemoveOutfit(wearableType.rlvaName)) {
                val msg = "Removing ${wearableType.label} is restricted by RLVa"
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.RlvaRemoveWearableRestricted(wearableType)))
                return OutfitActionResult.BlockedByRlva(msg)
            }
            val existingList = commitWearableMutation(
                invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.DiffBased(),
            ) { current, _ ->
                val layers = current[wearableType].orEmpty()
                if (layers.isEmpty()) {
                    WornWearablesStore.MutationDecision(current, null, commit = false, transmit = false)
                } else {
                    val updated = LinkedHashMap(current)
                    updated.remove(wearableType)
                    WornWearablesStore.MutationDecision(updated, layers, commit = true, transmit = true)
                }
            } ?: return OutfitActionResult.NotWorn("${wearableType.label} is not currently worn.")
            val removedIds = existingList.map { it.itemId }.toSet()
            appearanceBakeCoordinator.enqueueCofMutationAndSync(triggerSync = true) {
                val _ = cofCoordinator.removeLinksMatching(removedIds)
            }
            val removedLabel = if (existingList.size == 1) {
                existingList.first().name.ifBlank { wearableType.label }
            } else {
                "${existingList.size} ${wearableType.label} layers"
            }
            system("Took off $removedLabel")
            return OutfitActionResult.Success(itemCount = existingList.size, detail = "Took off $removedLabel")
        }
    }

    /** Remove a single currently worn wearable identified by its inventory [itemId] (or link ID), returning a typed [OutfitActionResult]. */
    fun takeOffWearableItemResult(itemId: UUID): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            outfitMutationBusyResult()?.let { return it }
            return takeOffWearableItemResultInternal(itemId)
        }
    }

    fun takeOffWearableItemResultInternal(itemId: UUID): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            val inv = _inventory.value
            val unwrappedId = inv.findItem(itemId)?.let { inv.linkTargetId(it) }
            var matchedSlot: WearableType? = null
            var matchedTargetWearable: WornWearable? = null
            var matchedStackableOrder: Map<WearableType, List<UUID>> = emptyMap()
            var earlyFailure: OutfitActionResult? = null
            var noticeToEmit: ViewerNotice? = null
            var mutationToken: Any? = null
            val committedMatched = commitWearableMutation(
                invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.DiffBased(
                    extraPartialItemIds = setOfNotNull(itemId, unwrappedId),
                ),
            ) { current, _ ->
                val matched = current.entries.firstNotNullOfOrNull { (slot, layers) ->
                    layers.firstOrNull { it.itemId == itemId }?.let { slot to it }
                } ?: unwrappedId?.let { target ->
                    current.entries.firstNotNullOfOrNull { (slot, layers) ->
                        layers.firstOrNull { it.itemId == target }?.let { slot to it }
                    }
                } ?: return@commitWearableMutation WornWearablesStore.MutationDecision(current, false, commit = false, transmit = false)

                val (slot, targetWearable) = matched
                if (slot.isBodyPart) {
                    noticeToEmit = ViewerNotice.Error("Cannot remove required body part (${slot.label}) without a replacement", typedReason = SessionNoticeReason.CannotRemoveRequiredBodyPart(slot))
                    earlyFailure = OutfitActionResult.MandatoryBodyPart(slot)
                    return@commitWearableMutation WornWearablesStore.MutationDecision(current, false, commit = false, transmit = false)
                }
                if (!rlva.canRemoveOutfit(slot.rlvaName)) {
                    val msg = "Removing ${slot.label} is restricted by RLVa"
                    noticeToEmit = ViewerNotice.Error(msg, typedReason = SessionNoticeReason.RlvaRemoveWearableRestricted(slot))
                    earlyFailure = OutfitActionResult.BlockedByRlva(msg)
                    return@commitWearableMutation WornWearablesStore.MutationDecision(current, false, commit = false, transmit = false)
                }
                val remaining = current[slot].orEmpty().filterNot { it.itemId == targetWearable.itemId }
                val updated = LinkedHashMap(current)
                if (remaining.isEmpty()) {
                    updated.remove(slot)
                } else {
                    updated[slot] = remaining
                }
                val stackableOrderBySlot = buildStackableOrderBySlot(updated, setOf(slot))
                if (stackableOrderBySlot.isNotEmpty()) {
                    val token = Any()
                    val _ = pendingLayerOrderMutations.add(token)
                    mutationToken = token
                }
                matchedSlot = slot
                matchedTargetWearable = targetWearable
                matchedStackableOrder = stackableOrderBySlot
                WornWearablesStore.MutationDecision(updated, true, commit = true, transmit = true)
            }
            noticeToEmit?.let { val _ = _notices.tryEmit(it) }
            earlyFailure?.let { return it }
            if (committedMatched) {
                val slot = matchedSlot!!
                val targetWearable = matchedTargetWearable!!
                val targetIds = setOfNotNull(itemId, targetWearable.itemId, unwrappedId)
                val token = mutationToken
                var handedOffToCofSync = false
                try {
                    appearanceBakeCoordinator.enqueueCofMutationAndSync(triggerSync = true) {
                        try {
                            val shouldSyncOrder = cofCoordinator.removeLinksMatching(targetIds)
                            if (shouldSyncOrder && matchedStackableOrder.isNotEmpty()) {
                                val _ = syncStackableLayerOrders(matchedStackableOrder)
                            }
                        } finally {
                            if (token != null) {
                                releaseWearableLayerOrderMutation(token)
                            }
                        }
                    }
                    handedOffToCofSync = true
                } finally {
                    if (token != null && !handedOffToCofSync) {
                        releaseWearableLayerOrderMutation(token)
                    }
                }
                val displayName = targetWearable.name.ifBlank { slot.label }
                system("Took off $displayName")
                return OutfitActionResult.Success(itemCount = 1, detail = "Took off $displayName")
            }
            val cofId = currentOutfitFolderId()
            val cofItem = cofId?.let { inv.items[it] }?.firstOrNull {
                it.assetType == AT_LINK &&
                    it.isDeletableCofLink() &&
                    (it.id == itemId || it.assetId == itemId || it.assetId == unwrappedId)
            }
            if (cofItem != null) {
                if (isBodyPartItem(cofItem, inv)) {
                    val slot = resolveWearableSlot(cofItem, inv)
                    _notices.tryEmit(ViewerNotice.Error("Cannot remove required body part (${slot?.label ?: "Body part"}) without a replacement", typedReason = SessionNoticeReason.CannotRemoveRequiredBodyPart(slot)))
                    return OutfitActionResult.MandatoryBodyPart(slot)
                }
                val slot = resolveWearableSlot(cofItem, inv)
                if (slot != null) {
                    if (!rlva.canRemoveOutfit(slot.rlvaName)) {
                        val msg = "Removing ${slot.label} is restricted by RLVa"
                        _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.RlvaRemoveWearableRestricted(slot)))
                        return OutfitActionResult.BlockedByRlva(msg)
                    }
                    val removedItemIds = if (slot.allowsMultipleLayers) {
                        setOfNotNull(itemId, cofItem.id, cofItem.assetId, unwrappedId)
                    } else {
                        emptySet()
                    }
                    clearDirtyAppearanceSlots(setOf(slot), itemIds = removedItemIds)
                    enqueueGuardedWearableLayerOrderMutation(
                        guardLayerOrder = slot.allowsMultipleLayers,
                        triggerSync = true,
                        cofMutation = {
                            cofCoordinator.removeLinksByIds(cofId, listOf(cofItem.id))
                        },
                        resolveStackableOrderAfterMutation = {
                            if (!slot.allowsMultipleLayers) {
                                emptyMap()
                            } else {
                                val latestInv = _inventory.value
                                val remainingSlotLinks = latestInv.items[cofId].orEmpty()
                                    .filter { entry ->
                                        entry.assetType == AT_LINK &&
                                            entry.assetId != null &&
                                            resolveWearableSlot(entry, latestInv) == slot
                                    }
                                val orderedRemainingTargets = app.linkpoint.core.model.WearableLayerOrderCodec
                                    .sortBySlotOrder(
                                        entries = remainingSlotLinks,
                                        slotOf = { slot },
                                        descriptionOf = { it.description },
                                    )
                                    .mapNotNull { it.assetId }
                                    .distinct()
                                if (orderedRemainingTargets.isNotEmpty()) {
                                    mapOf(slot to orderedRemainingTargets)
                                } else {
                                    emptyMap()
                                }
                            }
                        },
                    )
                    return OutfitActionResult.Success(itemCount = 1, detail = "Took off ${slot.label}")
                }
            }
            return OutfitActionResult.NotWorn("Item is not currently worn.")
        }
    }

    /**
     * Reorder a stacked wearable layer identified by [itemId] (or its COF link ID) within its
     * [WearableType] slot by [delta] (negative moves toward skin/base, positive moves toward
     * outer/top), returning a typed [OutfitActionResult].
     */
    fun moveWearableLayerResult(itemId: UUID, delta: Int): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            outfitMutationBusyResult()?.let { return it }
            if (delta == 0) {
                return OutfitActionResult.Failed("Layer order is unchanged.")
            }
            val inv = _inventory.value
            val unwrappedId = inv.findItem(itemId)?.let { inv.linkTargetId(it) }
            val cofId = currentOutfitFolderId()
            val cofItems = cofId?.let { inv.items[it] }.orEmpty()

            var movedSlot: WearableType? = null
            var committedStackableOrder: Map<WearableType, List<UUID>> = emptyMap()
            var failureResult: OutfitActionResult? = null
            var noticeToEmit: ViewerNotice? = null
            var mutationToken: Any? = null
            commitWearableMutation(
                invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.Preserve,
            ) { current, syncedFromServer ->
                val liveMatch = current.entries.firstNotNullOfOrNull { (slot, layers) ->
                    layers.firstOrNull { it.itemId == itemId }?.let { slot to it.itemId }
                } ?: unwrappedId?.let { target ->
                    current.entries.firstNotNullOfOrNull { (slot, layers) ->
                        layers.firstOrNull { it.itemId == target }?.let { slot to it.itemId }
                    }
                }
                val matched = liveMatch ?: cofItems.firstNotNullOfOrNull { entry ->
                    if (entry.assetType != AT_LINK || entry.assetId == null || entry.id == entry.assetId) {
                        return@firstNotNullOfOrNull null
                    }
                    if (!isWearableItem(entry, inv)) return@firstNotNullOfOrNull null
                    val entrySlot = resolveWearableSlot(entry, inv) ?: return@firstNotNullOfOrNull null
                    val entryTargetId = inv.linkTargetId(entry)
                    if (entry.id == itemId || entry.assetId == itemId || entryTargetId == itemId ||
                        (unwrappedId != null && (entry.assetId == unwrappedId || entryTargetId == unwrappedId))
                    ) {
                        entrySlot to entryTargetId
                    } else {
                        null
                    }
                }
                if (matched == null) {
                    failureResult = OutfitActionResult.NotWorn("Wearable layer is not currently worn.")
                    return@commitWearableMutation WornWearablesStore.MutationDecision(current, Unit, commit = false, transmit = false)
                }

                val (slot, targetItemId) = matched
                val layers = ArrayList<WornWearable>(current[slot].orEmpty())
                val knownItemIds = HashSet<UUID>(layers.size + cofItems.size)
                for (slotLayers in current.values) {
                    for (worn in slotLayers) {
                        val _ = knownItemIds.add(worn.itemId)
                    }
                }
                if (cofItems.isNotEmpty()) {
                    val cofSlotEntries = ArrayList<InventoryItem>()
                    for (entry in cofItems) {
                        if (entry.assetType != AT_LINK || entry.assetId == null || entry.id == entry.assetId) continue
                        if (!isWearableItem(entry, inv)) continue
                        if (resolveWearableSlot(entry, inv) != slot) continue
                        val entryTargetId = inv.linkTargetId(entry)
                        if (entryTargetId in knownItemIds || entry.id in knownItemIds) continue
                        val _ = cofSlotEntries.add(entry)
                    }
                    val orderedCofEntries = WearableLayerOrderCodec.sortBySlotOrder(
                        entries = cofSlotEntries,
                        slotOf = { slot },
                        descriptionOf = { it.description },
                    )
                    for (entry in orderedCofEntries) {
                        val entryTargetId = inv.linkTargetId(entry)
                        if (entryTargetId in knownItemIds || entry.id in knownItemIds) continue
                        val resolved = inv.resolveItem(entry)
                        val resolvedName = resolved.name.ifBlank { entry.name }.ifBlank { slot.label }
                        val wearableAssetId = if (resolved.isLink) Messages.NULL_UUID else (resolved.assetId ?: Messages.NULL_UUID)
                        val _ = knownItemIds.add(entryTargetId)
                        val _ = layers.add(
                            WornWearable(
                                wearableType = slot,
                                itemId = entryTargetId,
                                assetId = wearableAssetId,
                                name = resolvedName,
                            ),
                        )
                    }
                }
                val index = layers.indexOfFirst { it.itemId == targetItemId }
                if (index < 0) {
                    failureResult = OutfitActionResult.NotWorn("Wearable layer is not currently worn.")
                    return@commitWearableMutation WornWearablesStore.MutationDecision(current, Unit, commit = false, transmit = false)
                }
                if (!slot.allowsMultipleLayers || layers.size < 2) {
                    failureResult = OutfitActionResult.Failed("${slot.label} cannot be reordered without multiple worn layers.")
                    return@commitWearableMutation WornWearablesStore.MutationDecision(current, Unit, commit = false, transmit = false)
                }
                val targetIndex = (index + delta).coerceIn(0, layers.lastIndex)
                if (targetIndex == index) {
                    val edge = if (delta > 0) "top" else "bottom"
                    failureResult = OutfitActionResult.Failed("Layer is already at the $edge of ${slot.label}.")
                    return@commitWearableMutation WornWearablesStore.MutationDecision(current, Unit, commit = false, transmit = false)
                }
                if (!rlva.canModifyOutfit() || !rlva.canAddOutfit(slot.rlvaName) || !rlva.canRemoveOutfit(slot.rlvaName)) {
                    val detail = "Reordering ${slot.label} layers is restricted by RLVa"
                    noticeToEmit = ViewerNotice.Error(detail, typedReason = SessionNoticeReason.RlvaReorderWearableRestricted(slot))
                    failureResult = OutfitActionResult.BlockedByRlva(detail)
                    return@commitWearableMutation WornWearablesStore.MutationDecision(current, Unit, commit = false, transmit = false)
                }
                val reordered = layers.toMutableList()
                val moved = reordered.removeAt(index)
                reordered.add(targetIndex, moved)
                val updated = LinkedHashMap(current)
                updated[slot] = reordered
                val stackableOrderBySlot = buildStackableOrderBySlot(updated, setOf(slot))
                if (stackableOrderBySlot.isNotEmpty()) {
                    val token = Any()
                    val _ = pendingLayerOrderMutations.add(token)
                    mutationToken = token
                }
                movedSlot = slot
                committedStackableOrder = stackableOrderBySlot
                WornWearablesStore.MutationDecision(
                    nextWearables = updated,
                    result = Unit,
                    commit = syncedFromServer,
                    transmit = syncedFromServer,
                )
            }
            noticeToEmit?.let { val _ = _notices.tryEmit(it) }
            failureResult?.let { return it }
            val slot = movedSlot!!
            val token = mutationToken
            var handedOffToCofSync = false
            try {
                appearanceBakeCoordinator.enqueueCofMutationAndSync(triggerSync = true) {
                    try {
                        if (committedStackableOrder.isNotEmpty()) {
                            val _ = syncStackableLayerOrders(committedStackableOrder)
                        }
                    } finally {
                        if (token != null) {
                            releaseWearableLayerOrderMutation(token)
                        }
                    }
                }
                handedOffToCofSync = true
            } finally {
                if (token != null && !handedOffToCofSync) {
                    releaseWearableLayerOrderMutation(token)
                }
            }
            return OutfitActionResult.Success(itemCount = 1, detail = "Updated layer order for ${slot.label}")
        }
    }

    fun buildStackableOrderBySlot(
        wearables: Map<WearableType, List<WornWearable>>,
        slots: Set<WearableType>? = null,
    ): Map<WearableType, List<UUID>> {
        with(session) {
            val planned = WearableLayerOrderPlanner.plan(wearables).orderedTargetIdsBySlot
            if (slots == null) return planned
            if (slots.isEmpty() || planned.isEmpty()) return emptyMap()
            val filtered = LinkedHashMap<WearableType, List<UUID>>(slots.size)
            for (slot in slots) {
                if (!slot.allowsMultipleLayers) continue
                val targetIds = planned[slot]
                if (!targetIds.isNullOrEmpty()) {
                    filtered[slot] = targetIds
                }
            }
            return filtered
        }
    }

    fun enqueueGuardedWearableLayerOrderMutation(
        stackableOrderBySlot: Map<WearableType, List<UUID>> = emptyMap(),
        guardLayerOrder: Boolean = stackableOrderBySlot.isNotEmpty(),
        triggerSync: Boolean = true,
        mutateLocalState: () -> Unit = {},
        shouldEnqueueCofSync: () -> Boolean = { true },
        cofMutation: suspend () -> Boolean,
        resolveStackableOrderAfterMutation: (() -> Map<WearableType, List<UUID>>)? = null,
        onFinally: () -> Unit = {},
    ) {
        with(session) {
            val mutationToken = if (guardLayerOrder) Any() else null
            if (mutationToken != null) {
                val _ = pendingLayerOrderMutations.add(mutationToken)
            }
            var handedOffToCofSync = false
            try {
                mutateLocalState()
                if (shouldEnqueueCofSync()) {
                    appearanceBakeCoordinator.enqueueCofMutationAndSync(triggerSync = triggerSync) {
                        try {
                            val shouldSyncOrder = cofMutation()
                            if (shouldSyncOrder) {
                                val effectiveOrder = resolveStackableOrderAfterMutation?.invoke() ?: stackableOrderBySlot
                                if (effectiveOrder.isNotEmpty()) {
                                    val _ = syncStackableLayerOrders(effectiveOrder)
                                }
                            }
                        } finally {
                            try {
                                onFinally()
                            } finally {
                                if (mutationToken != null) {
                                    releaseWearableLayerOrderMutation(mutationToken)
                                }
                            }
                        }
                    }
                    handedOffToCofSync = true
                }
            } finally {
                if (!handedOffToCofSync) {
                    try {
                        onFinally()
                    } finally {
                        if (mutationToken != null) {
                            releaseWearableLayerOrderMutation(mutationToken)
                        }
                    }
                }
            }
        }
    }

    suspend fun runGuardedWearableLayerOrderMutation(
        stackableOrderBySlot: Map<WearableType, List<UUID>> = emptyMap(),
        guardLayerOrder: Boolean = stackableOrderBySlot.isNotEmpty(),
        triggerSync: Boolean = true,
        timeoutMs: Long? = null,
        swallowCofErrors: Boolean = false,
        mutateLocalState: suspend () -> Unit = {},
        shouldRunCofSync: () -> Boolean = { true },
        onSkippedCofSync: () -> Unit = {},
        cofMutation: suspend () -> Boolean,
        resolveStackableOrderAfterMutation: (() -> Map<WearableType, List<UUID>>)? = null,
    ): Boolean {
        with(session) {
            val mutationToken = if (guardLayerOrder) Any() else null
            if (mutationToken != null) {
                val _ = pendingLayerOrderMutations.add(mutationToken)
            }
            try {
                mutateLocalState()
                if (!shouldRunCofSync()) {
                    onSkippedCofSync()
                    return false
                }
                val runSync: suspend () -> Boolean = {
                    appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = triggerSync) {
                        val shouldSyncOrder = cofMutation()
                        val effectiveOrder = resolveStackableOrderAfterMutation?.invoke() ?: stackableOrderBySlot
                        if (!shouldSyncOrder) {
                            false
                        } else if (effectiveOrder.isNotEmpty()) {
                            syncStackableLayerOrders(effectiveOrder)
                        } else {
                            true
                        }
                    }
                }
                return if (swallowCofErrors) {
                    try {
                        if (timeoutMs != null) {
                            withTimeoutOrNull(timeoutMs) { runSync() } ?: false
                        } else {
                            runSync()
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        false
                    }
                } else if (timeoutMs != null) {
                    withTimeoutOrNull(timeoutMs) { runSync() } ?: false
                } else {
                    runSync()
                }
            } finally {
                if (mutationToken != null) {
                    releaseWearableLayerOrderMutation(mutationToken)
                }
            }
        }
    }

    fun reconcileWornWearablesWithCofMap(
        wearables: Map<WearableType, List<WornWearable>>,
        inv: InventoryState,
    ): Map<WearableType, List<WornWearable>> {
        with(session) {
            if (wearables.isEmpty() || pendingLayerOrderMutations.isNotEmpty()) return wearables
            val cofId = inv.currentOutfitFolderId() ?: return wearables
            if (cofId !in inv.loaded) return wearables
            val cofItems = inv.items[cofId].orEmpty()
            if (cofItems.isEmpty()) return wearables
            return WearableLayerOrderPlanner.reconcileWithCof(
                wornWearables = wearables,
                cofItems = cofItems,
                resolveTargetId = { inv.linkTargetId(it) },
            )
        }
    }

    fun reconcileWornWearablesWithCof() {
        with(session) {
            val _ = wornWearablesStore.reconcileWithCof(
                shouldSkip = { pendingLayerOrderMutations.isNotEmpty() },
            ) { current ->
                val inv = _inventory.value
                val cofId = inv.currentOutfitFolderId() ?: return@reconcileWithCof null
                if (cofId !in inv.loaded) return@reconcileWithCof null
                val cofItems = inv.items[cofId].orEmpty()
                if (cofItems.isEmpty()) return@reconcileWithCof null
                WearableLayerOrderPlanner.reconcileWithCof(
                    wornWearables = current,
                    cofItems = cofItems,
                    resolveTargetId = { inv.linkTargetId(it) },
                )
            }
        }
    }

    fun releaseWearableLayerOrderMutation(token: Any) {
        with(session) {
            if (pendingLayerOrderMutations.remove(token) && pendingLayerOrderMutations.isEmpty()) {
                reconcileWornWearablesWithCof()
            }
        }
    }

    /**
     * Take off a wearable (`AgentWearablesUpdate` + `AgentIsNowWearing`) or detach an object/mesh
     * attachment (`DetachAttachmentIntoInv`) for [item], unwrapping `AT_LINK` items cleanly.
     * Refuses to remove mandatory base body parts without a replacement.
     */
    fun takeOffOrDetachItemResult(item: InventoryItem): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            outfitMutationBusyResult()?.let { return it }
            return takeOffOrDetachItemResultInternal(item)
        }
    }

    fun takeOffOrDetachItemResultInternal(item: InventoryItem): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            val inv = _inventory.value
            if (isBodyPartItem(item, inv)) {
                val slot = resolveWearableSlot(item, inv)
                _notices.tryEmit(ViewerNotice.Error("Cannot remove required body part (${slot?.label ?: "Body part"}) without a replacement", typedReason = SessionNoticeReason.CannotRemoveRequiredBodyPart(slot)))
                return OutfitActionResult.MandatoryBodyPart(slot)
            }
            val targetId = inv.linkTargetId(item)
            if (isWearableItem(item, inv)) {
                val primary = takeOffWearableItemResultInternal(targetId)
                if (primary !is OutfitActionResult.NotWorn || item.id == targetId) return primary
                return takeOffWearableItemResultInternal(item.id)
            }
            val pointName = resolveAttachmentPointName(targetId) ?: resolveAttachmentPointName(item.id) ?: ""
            return detachInventoryItemInternal(targetId, pointName, syncCof = true)
        }
    }

    /** Suspend variant of [takeOffWearableItemResult] that fetches an unloaded COF before lookup. */
    suspend fun takeOffWearableItemAsync(itemId: UUID): Boolean {
        with(session) {
            requireConnected()
            return withOutfitMutationLock {
                requireConnected()
                currentOutfitFolderId()?.let { cofId ->
                    appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {
                        val _ = cofCoordinator.ensureCofLoaded(cofId)
                    }
                }
                takeOffWearableItemResultInternal(itemId).isSuccess
            }
        }
    }

    /**
     * Remove all currently worn non-mandatory clothing wearables in a single
     * [WornWearablesStore] commit/transmit and a single [CofSyncCoordinator] sync.
     *
     * Mandatory body parts (`SHAPE`, `SKIN`, `HAIR`, `EYES`) and RLVa-restricted slots
     * (`@remoutfit=n`) are preserved, and skipped RLVa-locked items are reported in the returned
     * [OutfitActionResult].
     */
    fun removeAllClothesResult(): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            outfitMutationBusyResult()?.let { return it }
            val inv = _inventory.value
            val cofId = currentOutfitFolderId()
            val removedTargetIds = LinkedHashSet<UUID>()
            val cofLinkIdsToRemove = LinkedHashSet<UUID>()
            val cofOnlyRemovedSlots = LinkedHashSet<WearableType>()
            var removedCount = 0
            var skippedRlvaCount = 0

            commitWearableMutation(
                invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.DiffBased(),
            ) { current, _ ->
                val updated = LinkedHashMap<WearableType, List<WornWearable>>(current.size)
                val removedFromWornSlots = LinkedHashSet<WearableType>()
                for ((slot, layers) in current.entries.sortedBy { it.key.code }) {
                    if (layers.isEmpty()) continue
                    if (slot.isBodyPart) {
                        updated[slot] = layers
                        continue
                    }
                    if (!rlva.canRemoveOutfit(slot.rlvaName)) {
                        updated[slot] = layers
                        skippedRlvaCount += layers.size
                        continue
                    }
                    val _ = removedFromWornSlots.add(slot)
                    for (worn in layers) {
                        val _ = removedTargetIds.add(worn.itemId)
                        removedCount++
                    }
                }

                if (cofId != null) {
                    val cofItems = inv.items[cofId].orEmpty()
                    for (item in cofItems) {
                        if (item.assetType == AT_LINK_FOLDER) continue
                        if (!item.isDeletableCofLink()) continue
                        if (!isWearableItem(item, inv) || isBodyPartItem(item, inv)) continue
                        val targetId = inv.linkTargetId(item)
                        if (targetId in removedTargetIds || item.id in removedTargetIds) continue
                        val slot = resolveWearableSlot(item, inv) ?: continue
                        if (slot.isBodyPart) continue
                        if (!rlva.canRemoveOutfit(slot.rlvaName)) {
                            skippedRlvaCount++
                            continue
                        }
                        if (slot !in removedFromWornSlots) {
                            val _ = cofOnlyRemovedSlots.add(slot)
                        }
                        val _ = cofLinkIdsToRemove.add(item.id)
                        val _ = removedTargetIds.add(targetId)
                        removedCount++
                    }
                }

                val wearablesChanged = removedCount > 0 && updated != current
                WornWearablesStore.MutationDecision(
                    nextWearables = updated,
                    result = Unit,
                    commit = wearablesChanged,
                    transmit = wearablesChanged,
                )
            }

            if (removedCount == 0) {
                if (skippedRlvaCount > 0) {
                    val msg = "All removable clothing is restricted by RLVa ($skippedRlvaCount locked)"
                    _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.RlvaAllClothingRestricted(skippedRlvaCount)))
                    return OutfitActionResult.BlockedByRlva(msg)
                }
                return OutfitActionResult.NotWorn("No removable clothing is currently worn.")
            }
            if (cofOnlyRemovedSlots.isNotEmpty()) {
                clearDirtyAppearanceSlots(cofOnlyRemovedSlots)
            }
            val allCofRemovalTargets = LinkedHashSet<UUID>(removedTargetIds.size + cofLinkIdsToRemove.size).apply {
                addAll(removedTargetIds)
                addAll(cofLinkIdsToRemove)
            }
            appearanceBakeCoordinator.enqueueCofMutationAndSync(triggerSync = true) {
                val _ = cofCoordinator.removeLinksMatching(allCofRemovalTargets)
            }

            val itemWord = if (removedCount == 1) "clothing item" else "clothing items"
            val detail =
                if (skippedRlvaCount > 0) {
                    "Removed $removedCount $itemWord ($skippedRlvaCount locked by RLVa)"
                } else {
                    "Removed $removedCount $itemWord"
                }
            system(detail)
            return OutfitActionResult.Success(itemCount = removedCount, detail = detail)
        }
    }

    suspend fun wearOutfitFolderResult(
        folderId: UUID,
        replace: Boolean = true,
        includeGestures: Boolean = true,
    ): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            val invBefore = _inventory.value
            val cofId = invBefore.currentOutfitFolderId()
            if (folderId == cofId || invBefore.isCurrentOutfitFolder(folderId)) {
                val msg = "Current Outfit cannot be worn as an outfit folder."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.CurrentOutfitFolderActionDisallowed(OutfitFolderAction.WEAR)))
                return OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted()
            }
            val trashId = invBefore.trashFolderId()
            if (invBefore.folders[folderId]?.typeDefault == 14 || (trashId != null && invBefore.isInSubtree(folderId, trashId))) {
                val msg = "Restore this folder from Trash before wearing it as an outfit."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.FolderInTrashBeforeOutfitAction(OutfitFolderAction.WEAR)))
                return OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted()
            }
            val isLibrarySourceFolder = invBefore.isLibraryFolder(folderId)
            if (isLibrarySourceFolder && !inFlightLibraryFolderCopies.add(folderId)) {
                val folderName = invBefore.folders[folderId]?.name?.ifBlank { "Outfit" } ?: "Outfit"
                return OutfitActionResult.Failed("Already copying \"$folderName\" to My Inventory…")
            }
            try {
                val phase1 = withOutfitMutationLock(folderId = folderId) {
                    if (!isConnectedForOutfitAction()) {
                        _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                        return@withOutfitMutationLock WearOutfitPhase1Result.Completed(OutfitActionResult.NotConnected)
                    }
                    val freshInvBefore = _inventory.value
                    val freshCofId = freshInvBefore.currentOutfitFolderId()
                    if (folderId == freshCofId || freshInvBefore.isCurrentOutfitFolder(folderId)) {
                        val msg = "Current Outfit cannot be worn as an outfit folder."
                        _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.CurrentOutfitFolderActionDisallowed(OutfitFolderAction.WEAR)))
                        return@withOutfitMutationLock WearOutfitPhase1Result.Completed(OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted())
                    }
                    val freshTrashId = freshInvBefore.trashFolderId()
                    if (freshInvBefore.folders[folderId]?.typeDefault == 14 ||
                        (freshTrashId != null && freshInvBefore.isInSubtree(folderId, freshTrashId))
                    ) {
                        val msg = "Restore this folder from Trash before wearing it as an outfit."
                        _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.FolderInTrashBeforeOutfitAction(OutfitFolderAction.WEAR)))
                        return@withOutfitMutationLock WearOutfitPhase1Result.Completed(OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted())
                    }
                    wearOutfitFolderResultPhase1(
                        folderId = folderId,
                        replace = replace,
                        invBefore = freshInvBefore,
                        cofId = freshCofId,
                        isLibrarySourceFolder = isLibrarySourceFolder,
                        includeGestures = includeGestures,
                    )
                }
                val copyPlan = when (phase1) {
                    is WearOutfitPhase1Result.Completed -> return phase1.result
                    is WearOutfitPhase1Result.NeedsLibraryMaterialization -> phase1
                }

                // Perform personal destination folder creation and bounded-concurrency library item
                // copies outside outfitMutationMutex so unrelated outfit actions are not blocked
                // for the entire network waterfall.
                val fixedDestinationFolderId = if (isLibrarySourceFolder) {
                    val personalParentId = copyPlan.personalParentId
                    if (personalParentId == null) {
                        val msg = "Personal inventory is not ready yet; try again in a moment."
                        _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.PersonalInventoryNotReady))
                        return OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted()
                    }
                    try {
                        createInventoryFolderAsync(personalParentId, copyPlan.sourceFolderName, folderType = 47)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        val msg = e.message?.takeIf { it.isNotBlank() }
                            ?: "Could not create personal folder for \"${copyPlan.sourceFolderName}\"."
                        _notices.tryEmit(
                            ViewerNotice.Error(
                                msg,
                                typedReason = SessionNoticeReason.CreatePersonalFolderFailed(
                                    copyPlan.sourceFolderName,
                                    e.message?.takeIf { it.isNotBlank() },
                                ),
                            ),
                        )
                        return OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted()
                    }
                } else {
                    null
                }

                val materialized = materializeLibraryOutfitItems(
                    sourceName = copyPlan.sourceFolderName,
                    fixedDestinationFolderId = fixedDestinationFolderId,
                    wearableEntries = copyPlan.wearableEntries,
                    attachmentItems = copyPlan.attachmentItems,
                    gestureItems = copyPlan.gestureItems,
                )
                if (materialized.failureMessage != null) {
                    if (fixedDestinationFolderId != null) {
                        try {
                            try {
                                purgeInventoryFolderAsync(fixedDestinationFolderId)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Throwable) {
                                // Best-effort purge; still attempt folder removal below.
                            }
                            removeInventoryFolderAsync(fixedDestinationFolderId)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Throwable) {
                            // Best-effort rollback; preserve original copy failure result.
                        }
                    }
                    return OutfitActionResult.Failed(materialized.failureMessage)
                }

                return withOutfitMutationLock(folderId = folderId) {
                    if (!isConnectedForOutfitAction()) {
                        _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                        return@withOutfitMutationLock OutfitActionResult.NotConnected
                    }
                    val freshInv = _inventory.value
                    val freshCofId = freshInv.currentOutfitFolderId()
                    if (replace && freshCofId != null) {
                        val cofLinks = freshInv.items[freshCofId].orEmpty().filter { it.assetType == AT_LINK }
                        if (cofLinks.isNotEmpty()) {
                            ensureLinkTargetsLoaded(cofLinks)
                        }
                    }
                    val postCopyInv = _inventory.value
                    val plan = planWearOutfitItems(
                        inv = postCopyInv,
                        wearableItems = materialized.wearableEntries,
                        attachmentItems = materialized.attachmentItems,
                        gestureItems = materialized.gestureItems,
                        replace = replace,
                        sortWearablesByDescription = false,
                    )
                    val combinedUnresolved = copyPlan.totalUnresolved + plan.totalUnresolved
                    val combinedLimitExceeded = copyPlan.limitExceeded || plan.limitExceeded
                    val combinedAttachmentsBlocked = copyPlan.attachmentsBlockedByRlva || plan.attachmentsBlockedByRlva
                    if (plan.totalValidated == 0) {
                        return@withOutfitMutationLock failEmptyWearOutfitPlan(
                            plan = plan,
                            totalUnresolved = combinedUnresolved,
                            limitExceeded = combinedLimitExceeded,
                        )
                    }
                    emitNonFatalWearOutfitPlanNotices(
                        totalUnresolved = combinedUnresolved,
                        limitExceeded = combinedLimitExceeded,
                        attachmentsBlockedByRlva = combinedAttachmentsBlocked,
                    )
                    applyWearOutfitPlan(
                        inv = postCopyInv,
                        cofId = freshCofId,
                        effectiveBaseFolderId = fixedDestinationFolderId ?: folderId,
                        isLibrarySourceFolder = isLibrarySourceFolder,
                        replace = replace,
                        plan = plan,
                        includeGestures = includeGestures,
                    )
                }
            } finally {
                if (isLibrarySourceFolder) {
                    val _ = inFlightLibraryFolderCopies.remove(folderId)
                }
            }
        }
    }

    suspend fun ensureOutfitAndCofLoaded(
        folderId: UUID,
        cofId: UUID?,
        invBefore: InventoryState,
    ): OutfitActionResult.Failed? {
        with(session) {
            val loadedBefore = invBefore.loaded
            val needOutfit = folderId !in loadedBefore
            val needCof = cofId != null && cofId != folderId && cofId !in loadedBefore
            when {
                needOutfit && needCof -> {
                    try {
                        fetchInventoryFolders(listOf(folderId, cofId))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Preserve best-effort COF sync: retry the outfit folder and COF separately
                        // when the batched fetch fails so a transient combined failure does not leave
                        // COF unloaded before stale-link reconciliation.
                        if (folderId !in _inventory.value.loaded) {
                            try {
                                fetchInventoryFolder(folderId)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                val msg = e.message ?: "Could not load outfit folder"
                                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.OutfitFolderLoadFailed(e.message?.takeIf { it.isNotBlank() })))
                                return OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted()
                            }
                        }
                        if (cofId !in _inventory.value.loaded) {
                            appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {
                                val _ = cofCoordinator.ensureCofLoaded(cofId)
                            }
                        }
                    }
                }

                needOutfit -> {
                    try {
                        fetchInventoryFolder(folderId)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        val msg = e.message ?: "Could not load outfit folder"
                        _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.OutfitFolderLoadFailed(e.message?.takeIf { it.isNotBlank() })))
                        return OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted()
                    }
                }

                needCof -> {
                    appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {
                        val _ = cofCoordinator.ensureCofLoaded(cofId)
                    }
                }
            }
            return null
        }
    }

    fun containsLibraryItems(
        inv: InventoryState,
        wearableEntries: List<Pair<WearableType, InventoryItem>>,
        attachmentItems: List<InventoryItem>,
        gestureItems: List<InventoryItem> = emptyList(),
    ): Boolean = with(session) {
        wearableEntries.any { (_, item) -> inv.isLibraryItem(inv.resolveItem(item)) } ||
            attachmentItems.any { item -> inv.isLibraryItem(inv.resolveItem(item)) } ||
            gestureItems.any { item -> inv.isLibraryItem(inv.resolveItem(item)) }
    }

    fun hasResolvedLibraryOutfitItems(folderId: UUID, inv: InventoryState): Boolean {
        with(session) {
            val rawItems = inv.items[folderId].orEmpty()
            for (rawItem in rawItems) {
                if (inv.isItemInTrash(rawItem)) continue
                val resolved = inv.resolveItem(rawItem)
                if (inv.isItemInTrash(resolved)) continue
                if (!inv.isLibraryItem(resolved)) continue
                val slot = resolveWearableSlot(rawItem, inv)
                val effType = inv.effectiveAssetTypeForResolved(resolved)
                if (slot != null || effType == 5 || effType == 13 || effType == 6 || effType == 49) {
                    return true
                }
            }
            return false
        }
    }

    suspend fun materializeLibraryOutfitItems(
        sourceName: String,
        fixedDestinationFolderId: UUID?,
        wearableEntries: List<Pair<WearableType, InventoryItem>>,
        attachmentItems: List<InventoryItem>,
        gestureItems: List<InventoryItem> = emptyList(),
        keepNonLibraryItem: (InventoryItem) -> InventoryItem = { it },
    ): MaterializedLibraryOutfit {
        with(session) {
            val initialInv = _inventory.value
            val uniqueRequests = LinkedHashMap<UUID, LibraryCopyRequest>()
            val failedSourceIds = LinkedHashSet<UUID>()
            var firstCopyError: Throwable? = null

            fun recordFailure(sourceId: UUID, error: Throwable) {
                val _ = failedSourceIds.add(sourceId)
                if (firstCopyError == null) {
                    firstCopyError = error
                }
            }

            fun enqueueLibraryItem(rawItem: InventoryItem) {
                val resolved = initialInv.resolveItem(rawItem)
                if (!initialInv.isLibraryItem(resolved)) return
                if (resolved.id in uniqueRequests || resolved.id in failedSourceIds) return
                if (initialInv.isItemInCurrentOutfit(resolved)) {
                    recordFailure(
                        resolved.id,
                        IllegalArgumentException("Items in Current Outfit cannot be copied directly."),
                    )
                    return
                }
                if (initialInv.isItemInTrash(resolved)) {
                    recordFailure(
                        resolved.id,
                        IllegalArgumentException("Restore \"${resolved.name}\" from Trash before copying it."),
                    )
                    return
                }
                if (resolved.isLink) {
                    recordFailure(
                        resolved.id,
                        IllegalArgumentException("Cannot copy inventory link \"${resolved.name}\"."),
                    )
                    return
                }
                if (!resolved.canOwnerCopy) {
                    recordFailure(
                        resolved.id,
                        IllegalArgumentException("Cannot copy \"${resolved.name}\" because you do not have copy permission."),
                    )
                    return
                }
                val targetFolderId = fixedDestinationFolderId ?: defaultFolderForAssetType(resolved.assetType)
                if (targetFolderId == Messages.NULL_UUID ||
                    initialInv.isLibraryFolder(targetFolderId) ||
                    initialInv.isCurrentOutfitFolder(targetFolderId)
                ) {
                    recordFailure(
                        resolved.id,
                        IllegalStateException("Personal inventory is not ready yet; try again in a moment."),
                    )
                    return
                }
                val sourceOwnerId = initialInv.libraryOwnerId
                    ?: resolved.ownerId.takeUnless { it == Messages.NULL_UUID }
                    ?: agentId
                uniqueRequests[resolved.id] = LibraryCopyRequest(
                    source = resolved,
                    targetFolderId = targetFolderId,
                    sourceOwnerId = sourceOwnerId,
                )
            }

            for ((_, rawItem) in wearableEntries) enqueueLibraryItem(rawItem)
            for (rawItem in attachmentItems) enqueueLibraryItem(rawItem)
            for (rawItem in gestureItems) enqueueLibraryItem(rawItem)

            val requests = uniqueRequests.values.toList()
            val copiedBySourceId = HashMap<UUID, InventoryItem>(requests.size)

            if (requests.isNotEmpty()) {
                val beforeIdsByFolder = HashMap<UUID, Set<UUID>>()
                for (req in requests) {
                    if (req.targetFolderId !in beforeIdsByFolder) {
                        beforeIdsByFolder[req.targetFolderId] =
                            initialInv.items[req.targetFolderId].orEmpty().mapTo(HashSet()) { it.id }
                    }
                }

                val repo = inventoryRepository()
                val outcomes = arrayOfNulls<LibraryCopyOutcome>(requests.size)
                val nextIndex = AtomicInteger(0)
                val workerCount = minOf(LIBRARY_OUTFIT_COPY_CONCURRENCY, requests.size)
                coroutineScope {
                    repeat(workerCount) {
                        launch {
                            while (true) {
                                ensureActive()
                                val idx = nextIndex.getAndIncrement()
                                if (idx >= requests.size) break
                                val req = requests[idx]
                                outcomes[idx] = try {
                                    if (!isConnectedForOutfitAction()) {
                                        LibraryCopyOutcome.Failed(IllegalStateException("Not connected to Second Life"))
                                    } else {
                                        val returnedIdStr = repo.copyItem(
                                            itemId = req.source.id.toString(),
                                            targetFolderId = req.targetFolderId.toString(),
                                            newName = "",
                                            oldAgentId = req.sourceOwnerId,
                                            notifyFolderMutated = false,
                                        )
                                        val copiedId = returnedIdStr
                                            ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                                            ?.takeIf {
                                                it != Messages.NULL_UUID &&
                                                    it != req.source.id &&
                                                    it != req.targetFolderId
                                            }
                                        if (copiedId != null) {
                                            LibraryCopyOutcome.Direct(copiedId)
                                        } else {
                                            LibraryCopyOutcome.NeedsFolderRefresh
                                        }
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    LibraryCopyOutcome.Failed(e)
                                }
                            }
                        }
                    }
                }

                val directEntries = ArrayList<Pair<LibraryCopyRequest, UUID>>()
                val refreshRequestsByFolder = LinkedHashMap<UUID, MutableList<LibraryCopyRequest>>()
                for (idx in requests.indices) {
                    val req = requests[idx]
                    when (val outcome = outcomes[idx]) {
                        is LibraryCopyOutcome.Direct -> directEntries += req to outcome.copiedId

                        LibraryCopyOutcome.NeedsFolderRefresh -> {
                            val _ = refreshRequestsByFolder.getOrPut(req.targetFolderId) { mutableListOf() }.add(req)
                        }

                        is LibraryCopyOutcome.Failed -> recordFailure(req.source.id, outcome.error)

                        null -> recordFailure(
                            req.source.id,
                            java.io.IOException("Could not copy \"${req.source.name}\" to My Inventory."),
                        )
                    }
                }

                if (directEntries.isNotEmpty()) {
                    val directIds = Array(directEntries.size) { directEntries[it].second }
                    recordLocalInventoryIds(*directIds)
                    val byFolder = LinkedHashMap<UUID, MutableList<Pair<UUID, InventoryItem>>>()
                    for ((req, copiedId) in directEntries) {
                        val synthetic = req.source.copy(
                            id = copiedId,
                            parentId = req.targetFolderId,
                            name = req.source.name,
                            ownerId = agentId,
                        ).withRecomputedCrc32()
                        val _ = byFolder.getOrPut(req.targetFolderId) { mutableListOf() }.add(copiedId to synthetic)
                    }
                    updateInventoryState(folderIndexMaintained = true) { st, index ->
                        val nextItems = st.items.toMutableMap()
                        val nextFolders = st.folders.toMutableMap()
                        var foldersChanged = false
                        for ((folderId, additions) in byFolder) {
                            val currentDest = st.items[folderId].orEmpty()
                            val existingById = currentDest.associateBy { it.id }
                            val addedIds = HashSet<UUID>(additions.size)
                            val resolvedAdditions = ArrayList<InventoryItem>(additions.size)
                            for ((copiedId, synthetic) in additions) {
                                val _ = addedIds.add(copiedId)
                                resolvedAdditions += existingById[copiedId] ?: synthetic
                                index[copiedId] = folderId
                            }
                            val merged = ArrayList<InventoryItem>(currentDest.size + resolvedAdditions.size)
                            for (existing in currentDest) {
                                if (existing.id !in addedIds) {
                                    merged += existing
                                }
                            }
                            merged.addAll(resolvedAdditions)
                            merged.sortBy { it.name.lowercase() }
                            nextItems[folderId] = merged
                            st.folders[folderId]?.let { existingFolder ->
                                nextFolders[folderId] = existingFolder.copy(version = existingFolder.version + additions.size)
                                foldersChanged = true
                            }
                        }
                        if (foldersChanged) {
                            st.copy(items = nextItems, folders = nextFolders)
                        } else {
                            st.copy(items = nextItems)
                        }
                    }
                    val latestInv = _inventory.value
                    for ((req, copiedId) in directEntries) {
                        val copiedItem = latestInv.findItem(copiedId)
                        if (copiedItem == null || latestInv.isLibraryItem(copiedItem)) {
                            recordFailure(
                                req.source.id,
                                java.io.IOException("Could not copy \"${req.source.name}\" to My Inventory."),
                            )
                        } else {
                            copiedBySourceId[req.source.id] = copiedItem
                        }
                    }
                }

                if (refreshRequestsByFolder.isNotEmpty()) {
                    val claimedIds = HashSet<UUID>(directEntries.size)
                    for ((_, copiedId) in directEntries) {
                        val _ = claimedIds.add(copiedId)
                    }
                    val matchedFallbackIds = ArrayList<UUID>()
                    for ((targetFolderId, folderRequests) in refreshRequestsByFolder) {
                        var refreshError: Throwable? = null
                        try {
                            fetchInventoryFolder(targetFolderId, force = true)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (t: Throwable) {
                            refreshError = t
                        }
                        val beforeIds = beforeIdsByFolder[targetFolderId].orEmpty()
                        val latestInv = _inventory.value
                        val folderItems = latestInv.items[targetFolderId].orEmpty()
                        for (req in folderRequests) {
                            val candidates = folderItems.filter { candidate ->
                                candidate.id != Messages.NULL_UUID &&
                                    candidate.id != req.source.id &&
                                    candidate.id != targetFolderId &&
                                    candidate.id !in beforeIds &&
                                    candidate.id !in claimedIds &&
                                    candidate.assetType == req.source.assetType &&
                                    (req.source.assetId == null || candidate.assetId == null || candidate.assetId == req.source.assetId)
                            }
                            val matched = candidates.firstOrNull { it.name.equals(req.source.name, ignoreCase = true) }
                                ?: candidates.firstOrNull()
                            if (matched == null || latestInv.isLibraryItem(matched)) {
                                recordFailure(
                                    req.source.id,
                                    java.io.IOException(
                                        "Server did not confirm inventory copy of \"${req.source.name}\".",
                                        refreshError,
                                    ),
                                )
                            } else {
                                val _ = claimedIds.add(matched.id)
                                matchedFallbackIds += matched.id
                                copiedBySourceId[req.source.id] = matched
                            }
                        }
                    }
                    if (matchedFallbackIds.isNotEmpty()) {
                        recordLocalInventoryIds(*matchedFallbackIds.toTypedArray())
                    }
                }
            }

            fun resolveMaterialized(rawItem: InventoryItem): InventoryItem? {
                val currentInv = _inventory.value
                val resolved = currentInv.resolveItem(rawItem)
                if (!currentInv.isLibraryItem(resolved)) return keepNonLibraryItem(rawItem)
                return copiedBySourceId[resolved.id]
            }

            val materializedWearableEntries = mutableListOf<Pair<WearableType, InventoryItem>>()
            val materializedWearables = mutableListOf<InventoryItem>()
            for ((slot, rawItem) in wearableEntries) {
                val materialized = resolveMaterialized(rawItem)
                if (materialized != null) {
                    materializedWearableEntries += slot to materialized
                    materializedWearables += materialized
                }
            }
            val materializedAttachments = attachmentItems.mapNotNull(::resolveMaterialized)
            val materializedGestures = gestureItems.mapNotNull(::resolveMaterialized)

            if (materializedWearables.isEmpty() && materializedAttachments.isEmpty() && materializedGestures.isEmpty()) {
                val msg = firstCopyError?.message?.takeIf { it.isNotBlank() }
                    ?: "Could not copy \"$sourceName\" to My Inventory."
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        msg,
                        typedReason = SessionNoticeReason.CopyToMyInventoryFailed(
                            sourceName,
                            firstCopyError?.message?.takeIf { it.isNotBlank() },
                        ),
                    ),
                )
                return MaterializedLibraryOutfit(
                    wearableEntries = emptyList(),
                    wearableItems = emptyList(),
                    attachmentItems = emptyList(),
                    gestureItems = emptyList(),
                    failureMessage = msg,
                )
            }
            if (failedSourceIds.isNotEmpty()) {
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        text = "Skipped ${failedSourceIds.size} item${if (failedSourceIds.size == 1) "" else "s"} that could not be copied from \"$sourceName\".",
                        typedReason = SessionNoticeReason.CopySkippedItems(failedSourceIds.size, sourceName),
                    ),
                )
            }
            return MaterializedLibraryOutfit(
                wearableEntries = materializedWearableEntries,
                wearableItems = materializedWearables,
                attachmentItems = materializedAttachments,
                gestureItems = materializedGestures,
            )
        }
    }

    fun planWearOutfitItems(
        inv: InventoryState,
        wearableItems: List<Pair<WearableType, InventoryItem>>,
        attachmentItems: List<InventoryItem>,
        gestureItems: List<InventoryItem>,
        replace: Boolean,
        sortWearablesByDescription: Boolean = true,
    ): WearOutfitPlan {
        with(session) {
            val updatedWearables = LinkedHashMap<WearableType, MutableList<WornWearable>>()
            val removedWearableIds = HashSet<UUID>()
            val lockedWearableTargetIds = HashSet<UUID>()
            val lockedWearableSlots = HashSet<WearableType>()
            if (replace) {
                // Preserve mandatory base body parts and RLVa-locked slots unless validly replaceable.
                for ((slot, existingList) in wornWearables.value) {
                    if (existingList.isEmpty()) continue
                    if (slot.isBodyPart) {
                        updatedWearables[slot] = existingList.toMutableList()
                    } else if (!rlva.canRemoveOutfit(slot.rlvaName)) {
                        updatedWearables[slot] = existingList.toMutableList()
                        lockedWearableSlots += slot
                        for (existing in existingList) {
                            lockedWearableTargetIds += existing.itemId
                        }
                    } else {
                        for (existing in existingList) {
                            removedWearableIds += existing.itemId
                        }
                    }
                }
            } else {
                for ((slot, existingList) in wornWearables.value) {
                    if (existingList.isNotEmpty()) {
                        updatedWearables[slot] = existingList.toMutableList()
                    }
                }
            }

            val hasItemFetchCap = hasItemFetchCapability()
            val appliedWearableEntries = mutableListOf<Pair<WearableType, InventoryItem>>()
            val appliedWearableItems = mutableListOf<InventoryItem>()
            var unresolvedWearables = 0
            var limitExceeded = false
            var rlvaBlockedCount = 0
            val orderedWearableItems = if (sortWearablesByDescription) {
                app.linkpoint.core.model.WearableLayerOrderCodec.sortBySlotOrder(
                    entries = wearableItems,
                    slotOf = { it.first },
                    descriptionOf = { it.second.description },
                )
            } else {
                wearableItems
            }
            for ((slot, item) in orderedWearableItems) {
                val layerName = slot.rlvaName
                val targetId = inv.linkTargetId(item)
                val resolved = inv.resolveItem(item)
                if (inv.isItemInTrash(item) || inv.isItemInTrash(resolved)) {
                    unresolvedWearables++
                    continue
                }
                if (replace && slot in lockedWearableSlots) {
                    rlvaBlockedCount++
                    continue
                }
                val existingList = updatedWearables[slot].orEmpty()
                val resolvedAssetId = if (resolved.assetType == AT_LINK) {
                    allWornWearables().firstOrNull { it.itemId == targetId }?.assetId?.takeUnless { it == Messages.NULL_UUID }
                } else {
                    resolved.assetId?.takeUnless { it == Messages.NULL_UUID }
                }
                val matchingExisting = existingList.firstOrNull { it.itemId == targetId }
                val effectiveAssetId = resolvedAssetId
                    ?: matchingExisting?.assetId?.takeUnless { it == Messages.NULL_UUID }
                if (effectiveAssetId == null && (
                        hasItemFetchCap ||
                            slot.isBodyPart ||
                            (!slot.allowsMultipleLayers && existingList.any { it.assetId != Messages.NULL_UUID }) ||
                            (matchingExisting != null && matchingExisting.assetId != Messages.NULL_UUID)
                        )
                ) {
                    unresolvedWearables++
                    continue
                }
                val newWorn = WornWearable(
                    wearableType = slot,
                    itemId = targetId,
                    assetId = effectiveAssetId ?: Messages.NULL_UUID,
                    name = resolved.name.ifBlank { slot.label },
                )
                if (!slot.allowsMultipleLayers) {
                    val replacedInSlot = existingList.map { it.itemId }.filter { it != targetId }
                    if (!rlva.canAddOutfit(layerName) || (replacedInSlot.isNotEmpty() && !rlva.canRemoveOutfit(layerName))) {
                        rlvaBlockedCount++
                        continue
                    }
                    val alreadyInSlot = existingList.any { it.itemId == targetId }
                    val currentTotal = updatedWearables.values.sumOf { it.size }
                    val newTotal = currentTotal - replacedInSlot.size + if (alreadyInSlot) 0 else 1
                    if (newTotal > WearableType.MAX_WORN_WEARABLES) {
                        limitExceeded = true
                        continue
                    }
                    removedWearableIds += replacedInSlot
                    val _ = removedWearableIds.remove(targetId)
                    updatedWearables[slot] = mutableListOf(newWorn)
                    appliedWearableEntries += slot to item
                    appliedWearableItems += item
                } else {
                    if (!rlva.canAddOutfit(layerName)) {
                        rlvaBlockedCount++
                        continue
                    }
                    val alreadyInSlot = existingList.any { it.itemId == targetId }
                    if (!alreadyInSlot && updatedWearables.values.sumOf { it.size } >= WearableType.MAX_WORN_WEARABLES) {
                        limitExceeded = true
                        continue
                    }
                    val _ = removedWearableIds.remove(targetId)
                    val bucket = updatedWearables.getOrPut(slot) { mutableListOf() }
                    val existingIdx = bucket.indexOfFirst { it.itemId == targetId }
                    if (existingIdx >= 0) {
                        bucket[existingIdx] = newWorn
                    } else {
                        bucket.add(newWorn)
                    }
                    appliedWearableEntries += slot to item
                    appliedWearableItems += item
                }
            }

            val candidateAttachmentItems = mutableListOf<InventoryItem>()
            var unresolvedAttachments = 0
            for (item in attachmentItems) {
                when (wearingLinkResolver.resolve(item, inv)) {
                    is WearingLinkResolution.Resolved,
                    is WearingLinkResolution.NeedsFetch,
                    -> candidateAttachmentItems += item

                    is WearingLinkResolution.InTrash,
                    is WearingLinkResolution.Broken,
                    -> unresolvedAttachments++
                }
            }

            val validatedAttachmentItems = mutableListOf<InventoryItem>()
            var attachmentsBlockedByRlva = false
            for (item in candidateAttachmentItems) {
                val resolved = inv.resolveItem(item)
                val targetId = inv.linkTargetId(resolved)
                val attachDecision = attachmentRlvaGate.canAttachInventoryItem(
                    itemId = item.id,
                    targetId = targetId,
                    attachmentPt = 0,
                    add = true,
                )
                if (attachDecision.isAllowed) {
                    validatedAttachmentItems += item
                } else {
                    attachmentsBlockedByRlva = true
                    rlvaBlockedCount++
                }
            }

            val validatedGestureItems = mutableListOf<InventoryItem>()
            var unresolvedGestures = 0
            for (item in gestureItems) {
                val resolved = inv.resolveItem(item)
                if (inv.isItemInTrash(item) || inv.isItemInTrash(resolved)) {
                    unresolvedGestures++
                    continue
                }
                if (resolved.assetType == AT_LINK) {
                    unresolvedGestures++
                    continue
                }
                val assetId = resolved.assetId?.takeUnless { it == Messages.NULL_UUID }
                if (assetId == null) {
                    unresolvedGestures++
                    continue
                }
                validatedGestureItems += item
            }

            return WearOutfitPlan(
                updatedWearables = updatedWearables,
                removedWearableIds = removedWearableIds,
                lockedWearableTargetIds = lockedWearableTargetIds,
                appliedWearableEntries = appliedWearableEntries,
                appliedWearableItems = appliedWearableItems,
                validatedAttachmentItems = validatedAttachmentItems,
                validatedGestureItems = validatedGestureItems,
                unresolvedWearables = unresolvedWearables,
                totalUnresolved = unresolvedWearables + unresolvedAttachments + unresolvedGestures,
                limitExceeded = limitExceeded,
                rlvaBlockedCount = rlvaBlockedCount,
                attachmentsBlockedByRlva = attachmentsBlockedByRlva,
            )
        }
    }

    private fun failEmptyWearOutfitPlan(
        plan: WearOutfitPlan,
        totalUnresolved: Int = plan.totalUnresolved,
        limitExceeded: Boolean = plan.limitExceeded,
    ): OutfitActionResult {
        with(session) {
            if (totalUnresolved > 0) {
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        text = "Skipped $totalUnresolved broken outfit link${if (totalUnresolved == 1) "" else "s"}",
                        typedReason = SessionNoticeReason.BrokenOutfitLinksSkipped(totalUnresolved),
                        reasonCode = ViewerNotice.REASON_BROKEN_OUTFIT_LINKS,
                    ),
                )
                if (plan.unresolvedWearables > 0) {
                    requestAgentWearables()
                }
            }
            if (plan.rlvaBlockedCount > 0) {
                val msg = "Outfit changes are restricted by RLVa"
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.RlvaOutfitRestricted))
                return OutfitActionResult.BlockedByRlva(msg).withNoticeAlreadyEmitted()
            }
            val msg = when {
                totalUnresolved > 0 -> "Outfit folder has no valid wearable items"
                limitExceeded -> "Cannot wear more than ${WearableType.MAX_WORN_WEARABLES} wearables at once"
                else -> "Outfit folder contains no wearable items"
            }
            if (limitExceeded) {
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        text = msg,
                        typedReason = SessionNoticeReason.MaxWornWearablesExceeded(WearableType.MAX_WORN_WEARABLES),
                        expectedUserError = true,
                    ),
                )
            }
            val noticeEmitted = totalUnresolved > 0 || limitExceeded
            return if (noticeEmitted) {
                OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted()
            } else {
                OutfitActionResult.Failed(msg)
            }
        }
    }

    private fun emitNonFatalWearOutfitPlanNotices(
        totalUnresolved: Int,
        limitExceeded: Boolean,
        attachmentsBlockedByRlva: Boolean,
    ) {
        with(session) {
            if (totalUnresolved > 0) {
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        text = "Skipped $totalUnresolved broken outfit link${if (totalUnresolved == 1) "" else "s"}",
                        typedReason = SessionNoticeReason.BrokenOutfitLinksSkipped(totalUnresolved),
                        reasonCode = ViewerNotice.REASON_BROKEN_OUTFIT_LINKS,
                    ),
                )
            }
            if (limitExceeded) {
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        text = "Cannot wear more than ${WearableType.MAX_WORN_WEARABLES} wearables at once",
                        typedReason = SessionNoticeReason.MaxWornWearablesExceeded(WearableType.MAX_WORN_WEARABLES),
                        expectedUserError = true,
                    ),
                )
            }
            if (attachmentsBlockedByRlva) {
                _notices.tryEmit(ViewerNotice.Error("Outfit changes are restricted by RLVa", typedReason = SessionNoticeReason.RlvaOutfitRestricted))
            }
        }
    }

    private suspend fun wearOutfitFolderResultPhase1(
        folderId: UUID,
        replace: Boolean,
        invBefore: InventoryState,
        cofId: UUID?,
        isLibrarySourceFolder: Boolean,
        includeGestures: Boolean = true,
    ): WearOutfitPhase1Result {
        with(session) {
            ensureOutfitAndCofLoaded(folderId, cofId, invBefore)?.let {
                return WearOutfitPhase1Result.Completed(it)
            }

            val resolvedContents = outfitFolderResolver.resolve(folderId)
            if (replace && cofId != null) {
                val cofLinks = _inventory.value.items[cofId].orEmpty().filter { it.assetType == AT_LINK }
                if (cofLinks.isNotEmpty()) {
                    ensureLinkTargetsLoaded(cofLinks)
                }
            }

            val inv = _inventory.value
            val wearableItems = resolvedContents.wearableItems
            val attachmentItems = resolvedContents.attachmentItems
            val gestureItems = if (includeGestures) resolvedContents.gestureItems else emptyList()
            if (resolvedContents.rawItemCount == 0) {
                val clothingAllowed = if (replace) rlva.canModifyOutfit() else rlva.canAddOutfit()
                if (!clothingAllowed) {
                    val msg = "Outfit changes are restricted by RLVa"
                    _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.RlvaOutfitRestricted))
                    return WearOutfitPhase1Result.Completed(OutfitActionResult.BlockedByRlva(msg).withNoticeAlreadyEmitted())
                }
                return WearOutfitPhase1Result.Completed(OutfitActionResult.Failed("Outfit folder is empty"))
            }
            if (wearableItems.isEmpty() && attachmentItems.isEmpty() && gestureItems.isEmpty()) {
                return WearOutfitPhase1Result.Completed(OutfitActionResult.Failed("Outfit folder contains no wearable items"))
            }
            if ((replace || wearableItems.isNotEmpty()) && !wornWearablesStore.isSyncedFromServer) {
                if (wearablesRequestSent.compareAndSet(false, true)) {
                    circuit?.send(Messages.agentWearablesRequest(agentId, sessionId))
                }
                return WearOutfitPhase1Result.Completed(OutfitActionResult.Failed("Syncing current wearables from server; try again in a moment"))
            }

            val plan = planWearOutfitItems(
                inv = inv,
                wearableItems = wearableItems,
                attachmentItems = attachmentItems,
                gestureItems = gestureItems,
                replace = replace,
            )
            if (plan.totalValidated == 0) {
                return WearOutfitPhase1Result.Completed(failEmptyWearOutfitPlan(plan))
            }

            val needsLibraryMaterialization = isLibrarySourceFolder || containsLibraryItems(
                inv = inv,
                wearableEntries = plan.appliedWearableEntries,
                attachmentItems = plan.validatedAttachmentItems,
                gestureItems = plan.validatedGestureItems,
            )
            if (needsLibraryMaterialization) {
                val sourceFolderName = inv.folders[folderId]?.name?.trim().takeUnless { it.isNullOrBlank() }
                    ?: if (isLibrarySourceFolder) "Library Outfit" else "Outfit"
                val personalParentId = if (isLibrarySourceFolder) {
                    val parentId = inv.personalSystemFolderId(48)
                        ?: inv.rootId?.takeUnless { it == Messages.NULL_UUID || inv.isLibraryFolder(it) }
                    if (parentId == null) {
                        val msg = "Personal inventory is not ready yet; try again in a moment."
                        _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.PersonalInventoryNotReady))
                        return WearOutfitPhase1Result.Completed(OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted())
                    }
                    parentId
                } else {
                    null
                }
                return WearOutfitPhase1Result.NeedsLibraryMaterialization(
                    sourceFolderName = sourceFolderName,
                    personalParentId = personalParentId,
                    wearableEntries = plan.appliedWearableEntries,
                    attachmentItems = plan.validatedAttachmentItems,
                    gestureItems = plan.validatedGestureItems,
                    totalUnresolved = plan.totalUnresolved,
                    limitExceeded = plan.limitExceeded,
                    attachmentsBlockedByRlva = plan.attachmentsBlockedByRlva,
                )
            }

            emitNonFatalWearOutfitPlanNotices(
                totalUnresolved = plan.totalUnresolved,
                limitExceeded = plan.limitExceeded,
                attachmentsBlockedByRlva = plan.attachmentsBlockedByRlva,
            )
            return WearOutfitPhase1Result.Completed(
                applyWearOutfitPlan(
                    inv = inv,
                    cofId = cofId,
                    effectiveBaseFolderId = folderId,
                    isLibrarySourceFolder = false,
                    replace = replace,
                    plan = plan,
                    includeGestures = includeGestures,
                ),
            )
        }
    }

    private suspend fun applyWearOutfitPlan(
        inv: InventoryState,
        cofId: UUID?,
        effectiveBaseFolderId: UUID,
        isLibrarySourceFolder: Boolean,
        replace: Boolean,
        plan: WearOutfitPlan,
        includeGestures: Boolean = true,
    ): OutfitActionResult {
        with(session) {
            val activeInv = inv
            val updatedWearables = plan.updatedWearables
            val removedWearableIds = plan.removedWearableIds
            val lockedWearableTargetIds = plan.lockedWearableTargetIds
            val effectiveWearableItems = plan.appliedWearableItems
            val effectiveAttachmentItems = plan.validatedAttachmentItems
            val effectiveGestureItems = plan.validatedGestureItems

            val incomingTargetIds = (
                effectiveWearableItems.map { activeInv.linkTargetId(it) } +
                    effectiveAttachmentItems.map { activeInv.linkTargetId(it) } +
                    effectiveGestureItems.map { activeInv.linkTargetId(it) }
                ).toSet()
            val detachedAttachmentTargetIds = HashSet<UUID>()
            if (replace) {
                val attachmentsToDetach = LinkedHashSet<UUID>()
                val gesturesToDeactivate = LinkedHashSet<UUID>()
                if (cofId != null) {
                    val existingCof = activeInv.items[cofId].orEmpty()
                    for (cofEntry in existingCof) {
                        val cofTargetId = activeInv.linkTargetId(cofEntry)
                        val cofEffType = activeInv.effectiveAssetType(cofEntry)
                        if (cofEntry.assetType != AT_LINK_FOLDER &&
                            !isBodyPartItem(cofEntry, activeInv) &&
                            cofTargetId !in incomingTargetIds &&
                            cofTargetId != Messages.NULL_UUID
                        ) {
                            when (cofEffType) {
                                6, 49 -> attachmentsToDetach += cofTargetId
                                AT_GESTURE -> if (includeGestures) gesturesToDeactivate += cofTargetId
                            }
                        }
                    }
                }
                if (includeGestures) {
                    for (gesture in _activeGestures.value) {
                        val targetId = activeInv.findItem(gesture.itemId)?.let { activeInv.linkTargetId(it) } ?: gesture.itemId
                        if (gesture.itemId != Messages.NULL_UUID &&
                            targetId != Messages.NULL_UUID &&
                            targetId !in incomingTargetIds &&
                            gesture.itemId !in incomingTargetIds
                        ) {
                            gesturesToDeactivate += gesture.itemId
                            if (targetId != gesture.itemId) {
                                gesturesToDeactivate += targetId
                            }
                        }
                    }
                }
                for (attachedId in attachmentStateReconciler.snapshotAttachedItemIds()) {
                    val targetId = activeInv.findItem(attachedId)?.let { activeInv.linkTargetId(it) } ?: attachedId
                    if (targetId != Messages.NULL_UUID && targetId !in incomingTargetIds) {
                        attachmentsToDetach += targetId
                    }
                }
                val selfObj = scene.findByFullId(agentId)
                val sceneOnlyLocalIdsToDetach = ArrayList<Long>()
                val sceneOnlySeenLocalIds = HashSet<Long>()
                val sceneOnlyRlvaReleaseIds = LinkedHashSet<UUID>()
                val sceneOnlyExcludedItemIds = HashSet<UUID>()
                val sceneOnlyDetachedTrackerIds = LinkedHashSet<UUID>()
                if (selfObj != null) {
                    val liveAttachments = scene.bodyAttachmentsOf(selfObj.localId) + scene.wornHudCandidates(selfObj.localId)
                    for (obj in liveAttachments) {
                        if (obj.parentId != selfObj.localId || obj.attachmentPoint <= 0) continue
                        val attachItemId = obj.attachItemId?.takeUnless { it == Messages.NULL_UUID }
                        if (obj.isTemporaryOnRez || attachItemId == null) {
                            val objFullId = obj.fullId?.takeUnless { it == Messages.NULL_UUID }
                            if (objFullId != null) {
                                sceneOnlyExcludedItemIds += objFullId
                                activeInv.findItem(objFullId)?.let { sceneOnlyExcludedItemIds += activeInv.linkTargetId(it) }
                            }
                            if (attachItemId != null) {
                                sceneOnlyExcludedItemIds += attachItemId
                                activeInv.findItem(attachItemId)?.let { sceneOnlyExcludedItemIds += activeInv.linkTargetId(it) }
                            }
                            if (attachmentRlvaGate.canDetachSceneObject(obj.localId).isAllowed) {
                                if (sceneOnlySeenLocalIds.add(obj.localId)) {
                                    sceneOnlyLocalIdsToDetach.add(obj.localId)
                                    sceneOnlyRlvaReleaseIds.addAll(attachmentRlvaGate.collectObjectIdsForSceneObject(obj, obj))
                                    if (objFullId != null) {
                                        sceneOnlyDetachedTrackerIds.addAll(expandAttachmentItemIds(setOf(objFullId)))
                                    }
                                    if (attachItemId != null) {
                                        sceneOnlyDetachedTrackerIds.addAll(expandAttachmentItemIds(setOf(attachItemId)))
                                    }
                                }
                            }
                            continue
                        }
                        val targetId = activeInv.findItem(attachItemId)?.let { activeInv.linkTargetId(it) } ?: attachItemId
                        if (targetId != Messages.NULL_UUID && targetId !in incomingTargetIds) {
                            attachmentsToDetach += targetId
                        }
                    }
                }
                if (sceneOnlyExcludedItemIds.isNotEmpty()) {
                    attachmentsToDetach.removeAll(sceneOnlyExcludedItemIds)
                }
                if (sceneOnlyLocalIdsToDetach.isNotEmpty()) {
                    val c = circuit!!
                    for (chunk in chunkObjectDetachIds(sceneOnlyLocalIdsToDetach)) {
                        c.send(Messages.objectDetach(agentId, sessionId, chunk))
                    }
                    if (sceneOnlyDetachedTrackerIds.isNotEmpty()) {
                        attachmentStateReconciler.recordDetach(
                            sceneOnlyDetachedTrackerIds,
                            recordOptimisticCofRemoval = false,
                        )
                    }
                    for (id in sceneOnlyRlvaReleaseIds) {
                        rlva.releaseObject(id)
                    }
                    if (rlva.enabled) {
                        _rlvaRestrictions.value = rlva.activeRestrictions()
                        _rlvaVisionSphere.value = rlva.visionSphereState()
                    }
                }
                for (detachTargetId in attachmentsToDetach) {
                    val pointName = resolveAttachmentPointName(detachTargetId).orEmpty()
                    val detachResult = detachInventoryItemInternal(
                        itemId = detachTargetId,
                        attachmentPointName = pointName,
                        syncCof = false,
                        recordOptimisticCofRemoval = cofId != null,
                    )
                    if (detachResult.isSuccess) {
                        detachedAttachmentTargetIds += detachTargetId
                    }
                }
                if (gesturesToDeactivate.isNotEmpty()) {
                    deactivateGesturesBatch(gesturesToDeactivate, syncCof = false)
                }
            }

            val initialLayerPlan = WearableLayerOrderPlanner.plan(updatedWearables)
            var stackableOrderDescriptions = initialLayerPlan.descriptionsByTargetId
            var committedStackableOrder = initialLayerPlan.orderedTargetIdsBySlot
            val touchedWearableSlots = plan.appliedWearableEntries.mapTo(HashSet()) { it.first }
            var totalApplied = 0
            val folder = _inventory.value.folders[effectiveBaseFolderId]
            val appliedAttachmentItems = mutableListOf<InventoryItem>()
            var appliedGestureItems: List<InventoryItem> = emptyList()
            val currentInv = _inventory.value
            val baseOutfitUpdate = if (replace) {
                val validBaseFolder = folder?.takeUnless {
                    currentInv.isLibraryFolder(it.id) ||
                        currentInv.isCurrentOutfitFolder(it.id) ||
                        it.typeDefault == 14 ||
                        it.id == currentInv.trashFolderId() ||
                        currentInv.isFolderInTrash(it.id)
                }
                if (validBaseFolder != null) {
                    CofSyncCoordinator.BaseOutfitUpdate.Replace(validBaseFolder)
                } else {
                    CofSyncCoordinator.BaseOutfitUpdate.Clear
                }
            } else {
                CofSyncCoordinator.BaseOutfitUpdate.Preserve
            }
            val optimisticCofAddIds = LinkedHashSet<UUID>()
            var cofLoaded = true
            val cofSyncOk = try {
                runGuardedWearableLayerOrderMutation(
                    stackableOrderBySlot = committedStackableOrder,
                    guardLayerOrder = committedStackableOrder.isNotEmpty() || touchedWearableSlots.any { it.allowsMultipleLayers },
                    triggerSync = true,
                    mutateLocalState = {
                        if (effectiveWearableItems.isNotEmpty() || removedWearableIds.isNotEmpty()) {
                            val invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.forWearOutfit(
                                replace = replace,
                                touchedSlots = touchedWearableSlots,
                                appliedStackableItemIds = plan.appliedWearableEntries.asSequence()
                                    .filter { (slot, _) -> slot.allowsMultipleLayers }
                                    .flatMap { (_, item) -> sequenceOf(item.id, activeInv.linkTargetId(item)) }
                                    .filter { it != Messages.NULL_UUID }
                                    .toSet(),
                            )
                            val snapshot = commitWearableUpdateAndTransmit(invalidationPolicy = invalidationPolicy) { current ->
                                if (replace) {
                                    updatedWearables.filterValues { it.isNotEmpty() }.mapValues { (_, list) -> list.toList() }
                                } else {
                                    val merged = LinkedHashMap(current)
                                    for (slot in touchedWearableSlots) {
                                        val layers = updatedWearables[slot].orEmpty()
                                        if (layers.isEmpty()) merged.remove(slot) else merged[slot] = layers.toList()
                                    }
                                    merged
                                }
                            }
                            val committedPlan = WearableLayerOrderPlanner.plan(snapshot)
                            stackableOrderDescriptions = committedPlan.descriptionsByTargetId
                            committedStackableOrder = committedPlan.orderedTargetIdsBySlot
                        }

                        if (effectiveAttachmentItems.isNotEmpty()) {
                            appliedAttachmentItems += effectiveAttachmentItems
                            optimisticCofAddIds += transmitBatchAttachments(
                                effectiveAttachmentItems,
                                activeInv,
                                recordOptimisticCofAdds = true,
                            )
                        }

                        appliedGestureItems = if (effectiveGestureItems.isNotEmpty()) {
                            activateGesturesBatch(effectiveGestureItems, syncCof = false)
                        } else {
                            emptyList()
                        }

                        totalApplied = effectiveWearableItems.size + appliedAttachmentItems.size + appliedGestureItems.size
                    },
                    cofMutation = {
                        var removeOk = true
                        if (replace && cofId != null) {
                            if (cofCoordinator.ensureCofLoaded(cofId)) {
                                val freshInv = _inventory.value
                                val staleLinkIds = buildList {
                                    for (cofEntry in freshInv.items[cofId].orEmpty()) {
                                        val cofTargetId = freshInv.linkTargetId(cofEntry)
                                        val validatedTargetId = freshInv.validatedLinkTargetId(cofEntry)
                                        val cofEffType = freshInv.effectiveAssetType(cofEntry)
                                        val cofIsBodyPart = isBodyPartItem(cofEntry, freshInv)
                                        val cofSlot = resolveWearableSlot(cofEntry, freshInv)
                                        val isUnresolvedAmbiguousWearable = freshInv.isUnresolvedAmbiguousWearableLink(cofEntry)
                                        val confirmedMissingTargetId =
                                            validatedTargetId?.takeIf {
                                                cofEntry.assetType == AT_LINK &&
                                                    it in confirmedMissingInventoryItemIds &&
                                                    freshInv.findItem(it) == null
                                            }
                                        when {
                                            cofEntry.assetType == AT_LINK_FOLDER -> add(cofEntry.id)

                                            // Purge broken AT_LINK entries (null/zero target or cyclic chain).
                                            cofEntry.assetType == AT_LINK && validatedTargetId == null -> add(cofEntry.id)

                                            // Never remove mandatory base body parts without explicit replacement.
                                            cofIsBodyPart -> Unit

                                            // Keep active link IDs intact when carried over.
                                            cofTargetId in incomingTargetIds -> Unit

                                            // Protect unresolved zero-flag wearable links unless server wearables
                                            // are synced and live worn state confirms the entry is not a body part,
                                            // or the target is already confirmed missing from inventory.
                                            confirmedMissingTargetId == null &&
                                                isUnresolvedAmbiguousWearable &&
                                                (!wornWearablesStore.isSyncedFromServer || cofIsBodyPart) -> Unit

                                            cofSlot != null || cofEffType == 5 -> {
                                                val slotLocked = (cofSlot != null && !rlva.canRemoveOutfit(cofSlot.rlvaName)) ||
                                                    cofTargetId in lockedWearableTargetIds
                                                if (!slotLocked) {
                                                    add(cofEntry.id)
                                                }
                                            }

                                            cofEffType == 6 || cofEffType == 49 -> {
                                                val isDetached =
                                                    cofTargetId != Messages.NULL_UUID &&
                                                        cofTargetId in detachedAttachmentTargetIds
                                                val canPurgeConfirmedMissing =
                                                    confirmedMissingTargetId != null &&
                                                        attachmentRlvaGate.canDetachInventoryItem(
                                                            itemId = cofEntry.id,
                                                            targetId = confirmedMissingTargetId,
                                                            rawPointName = resolveAttachmentPointName(confirmedMissingTargetId).orEmpty(),
                                                        ).isAllowed
                                                if (isDetached || canPurgeConfirmedMissing) {
                                                    add(cofEntry.id)
                                                }
                                            }

                                            cofEffType == AT_GESTURE -> if (includeGestures) add(cofEntry.id)

                                            // Purge remaining unclassified (raw AT_LINK) and non-outfit AT_LINK entries.
                                            cofEntry.assetType == AT_LINK -> add(cofEntry.id)
                                        }
                                    }
                                }
                                if (staleLinkIds.isNotEmpty()) {
                                    removeOk = cofCoordinator.removeLinksByIds(cofId, staleLinkIds)
                                }
                            } else {
                                cofLoaded = false
                                removeOk = false
                            }
                        }
                        if (!cofLoaded) {
                            false
                        } else {
                            val addOk = cofCoordinator.syncAddItems(
                                itemsToLink = effectiveWearableItems + appliedAttachmentItems + appliedGestureItems,
                                replacedItemIds = removedWearableIds,
                                baseOutfitUpdate = baseOutfitUpdate,
                                wearableOrderDescriptions = stackableOrderDescriptions,
                            )
                            removeOk && addOk
                        }
                    },
                    resolveStackableOrderAfterMutation = { committedStackableOrder },
                )
            } finally {
                attachmentStateReconciler.clearPendingOptimisticCofAdds(optimisticCofAddIds)
            }

            val folderName = folder?.name ?: "Outfit"
            if (!cofSyncOk) {
                val msg = "Failed to sync Current Outfit Folder for \"$folderName\"."
                system(msg)
                if (!cofLoaded || cofId == null) {
                    val _ = _notices.tryEmit(
                        ViewerNotice.Error(
                            msg,
                            typedReason = SessionNoticeReason.CofSyncFailed(CofSyncFailureKind.LOAD_BEFORE_UPDATE),
                        ),
                    )
                }
                return OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted()
            }
            return if (isLibrarySourceFolder) {
                val verb = if (replace) "wore" else "added"
                val detail = "Copied \"$folderName\" to My Inventory and $verb $totalApplied item${if (totalApplied == 1) "" else "s"}."
                system(detail)
                OutfitActionResult.Success(itemCount = totalApplied, detail = detail)
            } else {
                system("Applied outfit \"$folderName\" ($totalApplied items)")
                OutfitActionResult.Success(itemCount = totalApplied, detail = "Applied outfit \"$folderName\"")
            }
        }
    }

    /** Request a Bakes on Mesh / wearable texture rebake from the simulator and publish live bake state. */
    fun rebakeAvatarTextures() {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED || circuit == null) {
                _appearanceSyncState.value = AppearanceSyncState.Failed(
                    failureReason = AppearanceSyncFailureReason.NotConnected,
                    retryable = true,
                )
                return
            }
            appearanceBakeCoordinator.requestSync(
                isRebake = true,
                immediate = true,
                forcedRebakeIndices = BakedTextureLayer.entries.map { it.bakeIndex }.toSet(),
            )
            system("Requested Bakes on Mesh & wearable rebake")
        }
    }

    /**
     * Save all currently worn items in the Current Outfit Folder (`typeDefault == 46`) as a new
     * outfit folder (`FT_OUTFIT = 47`) under My Outfits (`typeDefault == 48`) using batched
     * [InventoryRepository.createLinksWithVersions] (AISv3 with UDP fallback), returning a typed
     * [SaveOutfitResult]. Rolls back an empty outfit folder when worn items exist and zero links
     * succeed, and only updates the COF `AT_LINK_FOLDER` base-outfit marker on full success.
     */
    suspend fun saveCurrentOutfitResult(outfitName: String): SaveOutfitResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return SaveOutfitResult.NotConnected
            }
            return withOutfitMutationLock {
                saveCurrentOutfitResultLocked(outfitName)
            }
        }
    }

    private suspend fun saveCurrentOutfitResultLocked(outfitName: String): SaveOutfitResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return SaveOutfitResult.NotConnected
            }
            val cleanName = outfitName.trim().ifBlank { "New Outfit" }.take(63)
            val parentId = myOutfitsFolderId() ?: _inventory.value.rootId
                ?: run {
                    val msg = "Inventory root folder is not available."
                    val typedReason = SessionNoticeReason.InventoryRootUnavailable
                    _notices.tryEmit(ViewerNotice.Error(msg, typedReason = typedReason))
                    return SaveOutfitResult.Failed(failureReason = typedReason, rolledBack = false)
                }
            val cofId = currentOutfitFolderId()
            if (cofId != null) {
                val cofLoaded = appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {
                    cofCoordinator.ensureCofLoaded(cofId)
                }
                if (!cofLoaded) {
                    val msg = "Could not load Current Outfit Folder before saving outfit."
                    val typedReason = SessionNoticeReason.CofLoadFailedBeforeSave
                    _notices.tryEmit(ViewerNotice.Error(msg, typedReason = typedReason))
                    return SaveOutfitResult.Failed(failureReason = typedReason, rolledBack = false)
                }
            }

            val plan = OutfitLinkPlanner.plan(
                inventory = _inventory.value,
                cofId = cofId,
                wornWearables = wornWearables.value,
                confirmedMissingItemIds = confirmedMissingInventoryItemIds,
                activeGestures = _activeGestures.value,
                resolveWearableSlot = { item, state -> resolveWearableSlot(item, state) },
            )
            val linkRequests = plan.linkRequests

            val newFolderId = try {
                createInventoryFolderAsync(parentId, cleanName, folderType = 47)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val detail = e.message?.takeIf { it.isNotBlank() }
                val msg = detail ?: "Could not create outfit folder \"$cleanName\"."
                val typedReason = SessionNoticeReason.CreateOutfitFolderFailed(cleanName, detail)
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = typedReason))
                return SaveOutfitResult.Failed(failureReason = typedReason, rolledBack = false)
            }

            val linkOutcome = createInventoryLinksBatched(newFolderId, linkRequests)

            if (linkRequests.isNotEmpty() && linkOutcome.savedCount == 0) {
                val rolledBack = try {
                    try {
                        purgeInventoryFolderAsync(newFolderId)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        // Best-effort purge; still attempt folder removal below.
                    }
                    removeInventoryFolderAsync(newFolderId)
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    false
                }
                val detail = linkOutcome.firstError?.message?.takeIf { it.isNotBlank() }
                val msg = detail ?: "Could not save outfit \"$cleanName\": all ${linkRequests.size} item links failed."
                val typedReason = SessionNoticeReason.SaveOutfitAllLinksFailed(cleanName, linkRequests.size, detail)
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = typedReason))
                system("Failed to save outfit \"$cleanName\": $msg")
                return SaveOutfitResult.Failed(failureReason = typedReason, rolledBack = rolledBack)
            }

            updateInventoryState { st, index ->
                st.items[newFolderId]?.forEach { item ->
                    if (index[item.id] == newFolderId) index.remove(item.id)
                }
                st.copy(items = st.items - newFolderId, loaded = st.loaded - newFolderId)
            }

            if (linkOutcome.failedCount > 0) {
                formatSkippedBrokenOutfitLinks(plan.skippedBrokenLinkCount)?.let { skippedNote ->
                    val _ = _notices.tryEmit(
                        ViewerNotice.Info(
                            text = skippedNote,
                            typedReason = SessionNoticeReason.BrokenOutfitLinksSkipped(plan.skippedBrokenLinkCount),
                        ),
                    )
                }
                formatSkippedLibraryOutfitItems(plan.skippedLibraryItemCount)?.let { skippedLibraryNote ->
                    val _ = _notices.tryEmit(
                        ViewerNotice.Info(
                            text = skippedLibraryNote,
                            typedReason = SessionNoticeReason.LibraryOutfitItemsSkipped(plan.skippedLibraryItemCount),
                        ),
                    )
                }
                val reason = linkOutcome.firstError?.message?.takeIf { it.isNotBlank() }
                val warning = "Partially saved outfit \"$cleanName\" (${linkOutcome.savedCount} linked, ${linkOutcome.failedCount} failed)"
                _notices.tryEmit(ViewerNotice.Error(warning, typedReason = SessionNoticeReason.SaveOutfitPartiallySaved(cleanName, linkOutcome.savedCount, linkOutcome.failedCount)))
                system(warning)
                return SaveOutfitResult.PartialFailure(
                    folderId = newFolderId,
                    outfitName = cleanName,
                    linkedItemCount = linkOutcome.savedCount,
                    failedItemCount = linkOutcome.failedCount,
                    reason = reason,
                )
            }

            val savedFolder = _inventory.value.folders[newFolderId]
                ?: InventoryFolder(newFolderId, parentId, cleanName, 47, 0)
            var cofUpdated = false
            appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = true) {
                cofUpdated = cofCoordinator.syncAddItems(
                    itemsToLink = emptyList(),
                    baseOutfitUpdate = CofSyncCoordinator.BaseOutfitUpdate.Replace(savedFolder),
                )
            }
            val skippedBrokenNote = formatSkippedBrokenOutfitLinks(plan.skippedBrokenLinkCount)
            if (skippedBrokenNote != null) {
                val _ = _notices.tryEmit(
                    ViewerNotice.Info(
                        text = skippedBrokenNote,
                        typedReason = SessionNoticeReason.BrokenOutfitLinksSkipped(plan.skippedBrokenLinkCount),
                    ),
                )
            }
            val skippedLibraryNote = formatSkippedLibraryOutfitItems(plan.skippedLibraryItemCount)
            if (skippedLibraryNote != null) {
                val _ = _notices.tryEmit(
                    ViewerNotice.Info(
                        text = skippedLibraryNote,
                        typedReason = SessionNoticeReason.LibraryOutfitItemsSkipped(plan.skippedLibraryItemCount),
                    ),
                )
            }
            val skippedNotes = listOfNotNull(skippedBrokenNote, skippedLibraryNote).joinToString(" ")
            if (skippedNotes.isNotEmpty()) {
                system("Saved outfit \"$cleanName\" (${linkOutcome.savedCount} linked items; $skippedNotes)")
            } else {
                system("Saved outfit \"$cleanName\" (${linkOutcome.savedCount} linked items)")
            }
            return SaveOutfitResult.Success(
                folderId = newFolderId,
                outfitName = cleanName,
                linkedItemCount = linkOutcome.savedCount,
                unconfirmedItemCount = linkOutcome.unconfirmedCount,
                cofUpdated = cofUpdated,
                skippedBrokenLinkCount = plan.skippedBrokenLinkCount,
                skippedLibraryItemCount = plan.skippedLibraryItemCount,
            )
        }
    }

    /**
     * Save all currently worn items in the Current Outfit Folder (`typeDefault == 46`) as a new
     * outfit folder (`FT_OUTFIT = 47`) under My Outfits (`typeDefault == 48`). Delegates to
     * [saveCurrentOutfitResult] for backward compatibility with existing callers and tests.
     */
    suspend fun saveCurrentOutfitAs(outfitName: String): UUID? {
        with(session) {
            requireConnected()
            return when (val result = saveCurrentOutfitResult(outfitName)) {
                is SaveOutfitResult.Success -> result.folderId
                is SaveOutfitResult.PartialFailure -> result.folderId
                is SaveOutfitResult.Failed -> null
                SaveOutfitResult.NotConnected -> throw IllegalStateException("Not connected to Second Life")
            }
        }
    }

    /**
     * Update an existing outfit folder ([targetFolderId]) in place so its `AT_LINK` entries match
     * the currently worn COF items and wearables, without creating a new folder or losing existing
     * links on network error.
     */
    suspend fun updateCurrentOutfitInPlace(targetFolderId: UUID): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            return withOutfitMutationLock {
                updateCurrentOutfitInPlaceLocked(targetFolderId)
            }
        }
    }

    private suspend fun updateCurrentOutfitInPlaceLocked(targetFolderId: UUID): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            val invBefore = _inventory.value
            val targetFolder = invBefore.folders[targetFolderId]
                ?: return OutfitActionResult.Failed("Target outfit folder not found.")
            val cofId = invBefore.currentOutfitFolderId()
            if (targetFolderId == cofId || invBefore.isCurrentOutfitFolder(targetFolderId)) {
                val msg = "Current Outfit cannot be updated as a saved outfit folder."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.CurrentOutfitFolderActionDisallowed(OutfitFolderAction.UPDATE)))
                return OutfitActionResult.Failed(msg)
            }
            val trashId = invBefore.trashFolderId()
            if (targetFolder.typeDefault == 14 || (trashId != null && invBefore.isInSubtree(targetFolderId, trashId))) {
                val msg = "Restore this folder from Trash before updating it."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.FolderInTrashBeforeOutfitAction(OutfitFolderAction.UPDATE)))
                return OutfitActionResult.Failed(msg)
            }
            if (invBefore.isLibraryFolder(targetFolderId)) {
                val msg = "Library folders cannot be modified."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.LibraryFolderReadOnly()))
                return OutfitActionResult.Failed(msg)
            }
            try {
                if (cofId != null) {
                    val cofLoaded = appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {
                        cofCoordinator.ensureCofLoaded(cofId)
                    }
                    if (!cofLoaded) {
                        val msg = "Could not load Current Outfit Folder before updating outfit."
                        _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.CofLoadFailedBeforeUpdate))
                        return OutfitActionResult.Failed(msg)
                    }
                }
                if (targetFolderId !in _inventory.value.loaded) {
                    fetchInventoryFolders(listOf(targetFolderId))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message?.takeIf { it.isNotBlank() } ?: "Could not load outfit folder."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.OutfitFolderLoadFailed(e.message?.takeIf { it.isNotBlank() })))
                return OutfitActionResult.Failed(msg)
            }

            val inv = _inventory.value
            val plan = OutfitLinkPlanner.plan(
                inventory = inv,
                cofId = cofId,
                wornWearables = wornWearables.value,
                confirmedMissingItemIds = confirmedMissingInventoryItemIds,
                activeGestures = _activeGestures.value,
                resolveWearableSlot = { item, state -> resolveWearableSlot(item, state) },
            )
            val desiredLinksByTarget = plan.desiredLinksByTarget
            val desiredWearableDescriptions = plan.desiredWearableDescriptions

            val existingItems = inv.items[targetFolderId].orEmpty()
            val existingLinkIds = existingItems.asSequence()
                .filter { it.assetType == AT_LINK }
                .mapTo(HashSet()) { it.id }
            val diff = computeOutfitLinkDiff(
                existingItems = existingItems,
                desiredTargetIds = desiredLinksByTarget.keys,
                desiredDescriptions = desiredWearableDescriptions,
            )
            val staleLinkIdsToDelete = diff.staleLinkIds.filter { it in existingLinkIds }
            val repo = inventoryRepository()

            // Create missing links BEFORE deleting stale links so a network failure never strips
            // the existing outfit folder.
            if (diff.missingTargetIds.isNotEmpty()) {
                val missingRequests = diff.missingTargetIds.mapNotNull { desiredLinksByTarget[it] }
                val linkOutcome = createInventoryLinksBatched(targetFolderId, missingRequests)
                if (linkOutcome.failedCount > 0) {
                    updateInventoryState { st, _ -> st.copy(loaded = st.loaded - targetFolderId) }
                    val baseError = linkOutcome.firstError?.message?.takeIf { it.isNotBlank() }
                    val msg = if (linkOutcome.savedCount > 0) {
                        val summary = "Partially updated outfit (${linkOutcome.savedCount} linked, ${linkOutcome.failedCount} failed)"
                        if (baseError != null) "$summary: $baseError" else "$summary; existing links were preserved."
                    } else {
                        baseError ?: "Could not create all outfit links; existing links were preserved."
                    }
                    val typedReason = if (linkOutcome.savedCount > 0) {
                        SessionNoticeReason.UpdateOutfitPartiallyUpdated(
                            savedCount = linkOutcome.savedCount,
                            failedCount = linkOutcome.failedCount,
                            detail = baseError,
                        )
                    } else {
                        SessionNoticeReason.UpdateOutfitLinksFailed(baseError)
                    }
                    _notices.tryEmit(ViewerNotice.Error(msg, typedReason = typedReason))
                    return OutfitActionResult.Failed(msg)
                }
            }

            if (diff.descriptionUpdates.isNotEmpty()) {
                val batchUpdates = diff.descriptionUpdates.map { descUpdate ->
                    descUpdate.existingItem.copy(description = descUpdate.newDescription) to
                        InventoryItemPropertiesUpdate(description = descUpdate.newDescription)
                }
                val patchResult =
                    try {
                        repo.updateItemsPropertiesWithVersions(batchUpdates)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: PartialBatchUpdateItemPropertiesException) {
                        if (e.partialResult.updatedCategoryVersions.isNotEmpty()) {
                            applyCategoryVersions(parseCategoryVersionUuids(e.partialResult.updatedCategoryVersions))
                        }
                        updateInventoryState { st, _ -> st.copy(loaded = st.loaded - targetFolderId) }
                        val detail = e.firstError.message?.takeIf { it.isNotBlank() }
                        val msg = detail ?: "Could not update wearable layer order in outfit."
                        _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.UpdateOutfitLayerOrderFailed(detail)))
                        return OutfitActionResult.Failed(msg)
                    } catch (e: Exception) {
                        updateInventoryState { st, _ -> st.copy(loaded = st.loaded - targetFolderId) }
                        val detail = e.message?.takeIf { it.isNotBlank() }
                        val msg = detail ?: "Could not update wearable layer order in outfit."
                        _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.UpdateOutfitLayerOrderFailed(detail)))
                        return OutfitActionResult.Failed(msg)
                    }
                if (patchResult.updatedCategoryVersions.isNotEmpty()) {
                    applyCategoryVersions(parseCategoryVersionUuids(patchResult.updatedCategoryVersions))
                }
            }

            if (staleLinkIdsToDelete.isNotEmpty()) {
                val deleteResult =
                    try {
                        repo.deleteItemsWithVersions(
                            itemIds = staleLinkIdsToDelete.map { it.toString() },
                            parentFolderId = targetFolderId.toString(),
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: PartialBatchDeleteException) {
                        if (e.partialResult.updatedCategoryVersions.isNotEmpty()) {
                            applyCategoryVersions(parseCategoryVersionUuids(e.partialResult.updatedCategoryVersions))
                        }
                        updateInventoryState { st, _ -> st.copy(loaded = st.loaded - targetFolderId) }
                        val detail = e.firstError.message?.takeIf { it.isNotBlank() }
                        val msg = detail ?: "Could not remove stale outfit links."
                        _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.RemoveStaleOutfitLinksFailed(detail)))
                        return OutfitActionResult.Failed(msg)
                    } catch (e: Exception) {
                        updateInventoryState { st, _ -> st.copy(loaded = st.loaded - targetFolderId) }
                        val detail = e.message?.takeIf { it.isNotBlank() }
                        val msg = detail ?: "Could not remove stale outfit links."
                        _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.RemoveStaleOutfitLinksFailed(detail)))
                        return OutfitActionResult.Failed(msg)
                    }
                applyCategoryVersions(parseCategoryVersionUuids(deleteResult.categoryVersions))
                if (deleteResult.value.any { !it }) {
                    updateInventoryState { st, _ -> st.copy(loaded = st.loaded - targetFolderId) }
                    val msg = "Some stale outfit links could not be removed."
                    _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.SomeStaleOutfitLinksNotRemoved))
                    return OutfitActionResult.Failed(msg)
                }
            }

            val hasMutations = diff.missingTargetIds.isNotEmpty() ||
                diff.descriptionUpdates.isNotEmpty() ||
                staleLinkIdsToDelete.isNotEmpty()
            if (hasMutations) {
                try {
                    fetchInventoryFolders(listOf(targetFolderId))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    updateInventoryState { st, _ ->
                        st.copy(loaded = st.loaded - targetFolderId)
                    }
                    val reason = e.message?.takeIf { it.isNotBlank() } ?: "could not refresh folder contents"
                    _notices.tryEmit(
                        ViewerNotice.Error(
                            text = "Updated \"${targetFolder.name}\", but $reason.",
                            typedReason = SessionNoticeReason.OutfitUpdatedRefreshFailed(
                                folderName = targetFolder.name,
                                detail = e.message?.takeIf { it.isNotBlank() },
                            ),
                            transientRecovery = true,
                        ),
                    )
                }
            }
            if (activeBaseOutfitFolderId() != targetFolderId) {
                appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = true) {
                    val _ = cofCoordinator.syncAddItems(
                        itemsToLink = emptyList(),
                        baseOutfitUpdate = CofSyncCoordinator.BaseOutfitUpdate.Replace(targetFolder),
                    )
                }
            }
            val totalLinked = desiredLinksByTarget.size
            val skippedBrokenNote = formatSkippedBrokenOutfitLinks(plan.skippedBrokenLinkCount)
            val skippedLibraryNote = formatSkippedLibraryOutfitItems(plan.skippedLibraryItemCount)
            val skippedNotes = listOfNotNull(skippedBrokenNote, skippedLibraryNote).joinToString(" ")
            val detail = if (skippedNotes.isNotEmpty()) {
                "Updated \"${targetFolder.name}\" ($totalLinked linked items; $skippedNotes)"
            } else {
                "Updated \"${targetFolder.name}\" ($totalLinked linked items)"
            }
            if (skippedBrokenNote != null) {
                val _ = _notices.tryEmit(
                    ViewerNotice.Info(
                        text = skippedBrokenNote,
                        typedReason = SessionNoticeReason.BrokenOutfitLinksSkipped(plan.skippedBrokenLinkCount),
                    ),
                )
            }
            if (skippedLibraryNote != null) {
                val _ = _notices.tryEmit(
                    ViewerNotice.Info(
                        text = skippedLibraryNote,
                        typedReason = SessionNoticeReason.LibraryOutfitItemsSkipped(plan.skippedLibraryItemCount),
                    ),
                )
            }
            system(detail)
            return OutfitActionResult.Success(itemCount = totalLinked, detail = detail)
        }
    }

    private fun formatSkippedBrokenOutfitLinks(skippedCount: Int): String? = with(session) {
        if (skippedCount <= 0) {
            null
        } else {
            "Skipped $skippedCount broken link${if (skippedCount == 1) "" else "s"} in outfit."
        }
    }

    private fun formatSkippedLibraryOutfitItems(skippedCount: Int): String? = with(session) {
        if (skippedCount <= 0) {
            null
        } else {
            "Skipped $skippedCount Library item${if (skippedCount == 1) "" else "s"} that cannot be linked in an outfit."
        }
    }
}

internal fun ViewerSession.classifyAttachmentSlot(
    itemId: UUID,
    targetId: UUID = itemId,
): AttachmentSlotKind {
    val resolvedPointId = resolveAttachmentPointId(targetId)
        ?: if (itemId != targetId) resolveAttachmentPointId(itemId) else null
    return WornAttachmentTracker.classifyPointId(resolvedPointId)
}
