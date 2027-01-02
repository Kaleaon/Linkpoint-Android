package app.linkpoint.core

import app.linkpoint.core.appearance.AvatarLayerCompositor
import app.linkpoint.core.appearance.BakedTextureLayer
import app.linkpoint.core.appearance.LegacyBakeHasher
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.LegacyBakedTexturePublication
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

/** True when [item] (or its link target) represents a clothing wearable or body part. */
internal fun ViewerSession.isWearableItemImpl(item: InventoryItem, state: InventoryState = _inventory.value): Boolean {
    val eff = state.effectiveAssetType(item)
    if (eff == 5 || eff == 13) return true
    val targetId = state.linkTargetId(item)
    return allWornWearables().any { it.itemId == item.id || it.itemId == targetId }
}

/** True when [item] (or its link target) occupies a mandatory base body-part slot (`SHAPE`, `SKIN`, `HAIR`, `EYES`). */
internal fun ViewerSession.isBodyPartItemImpl(item: InventoryItem, state: InventoryState = _inventory.value): Boolean {
    val targetId = state.linkTargetId(item)
    allWornWearables().firstOrNull { it.itemId == item.id || it.itemId == targetId }?.let { worn ->
        return worn.wearableType.isBodyPart
    }
    val eff = state.effectiveAssetType(item)
    return eff == 13 || state.resolveWearableType(item)?.isBodyPart == true
}

/** Request the simulator's authoritative worn wearables list (`AgentWearablesRequest`, Low 381). */
internal fun ViewerSession.requestAgentWearablesImpl() {
    requireConnected()
    circuit!!.send(Messages.agentWearablesRequest(agentId, sessionId))
}

private fun ViewerSession.buildAppearanceTextureEntry(
    cachedBakedTextures: Map<Int, UUID>,
): TextureEntry {
    var te = scene.avatarAppearance(selfId)?.textures ?: TextureEntry(
        FaceAppearance(AvatarTextureSlots.IMG_DEFAULT_AVATAR, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
        emptyMap(),
    )
    for ((bakeIdx, cachedTexId) in cachedBakedTextures) {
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

internal fun ViewerSession.sendAgentSetAppearance(visualParams: ByteArray? = null) {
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
    val cacheSnapshot = if (appearanceBakeCoordinator.isSsaEnabled) {
        LegacyBakeCache.Snapshot.EMPTY
    } else {
        legacyBakeCache.snapshotForAppearanceSend(appearanceBakeCoordinator.currentRegionGeneration())
    }
    val hasNewCachedBake = cacheSnapshot.bakedTextures.any { (bakeIdx, cachedTexId) ->
        val slot = AvatarTextureSlots.bakedIndexToSlot(bakeIdx) ?: return@any false
        cachedTexId != Messages.NULL_UUID &&
            !AvatarTextureSlots.isUnsetTexture(cachedTexId) &&
            !LocalTextureRegistry.isLocalTextureId(cachedTexId) &&
            (existingTe == null || slot !in existingTe.explicitFaces || existingTe.face(slot).textureId != cachedTexId)
    }
    val teBytes = if (!hasSyntheticExistingTe && !hasNewCachedBake && appearance?.textureEntryBytes?.isNotEmpty() == true) {
        appearance.textureEntryBytes
    } else {
        buildAppearanceTextureEntry(cacheSnapshot.bakedTextures).serialize()
    }
    val wearableData = cacheSnapshot.bakeCacheHashes.entries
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

/** Clear any completed or failed appearance sync status back to [AppearanceSyncState.Idle]. */
internal fun ViewerSession.clearAppearanceSyncStatusImpl() {
    if (!_appearanceSyncState.value.isActive) {
        _appearanceSyncState.value = AppearanceSyncState.Idle
    }
}

/**
 * Execute an appearance save workflow in this session's coroutine scope so UI navigation or
 * sheet dismissal does not cancel in-flight grid uploads or bakes, while session disconnect
 * or a superseding save still cancels it cleanly and resets any orphaned active sync state.
 */
internal fun ViewerSession.launchAppearanceSaveImpl(
    context: kotlin.coroutines.CoroutineContext = kotlin.coroutines.EmptyCoroutineContext,
    block: suspend () -> Unit,
): Job {
    val job = scope.launch(context, start = CoroutineStart.LAZY) {
        val selfJob = coroutineContext[Job]
        try {
            block()
        } finally {
            val clearedSelf = uiAppearanceSaveJob.compareAndSet(selfJob, null)
            if (clearedSelf || uiAppearanceSaveJob.get() == null) {
                updateAppearanceSaveActive()
                if (appearanceSaveJob.get() == null && legacyBakeTracker.currentJob() == null && _appearanceSyncState.value.isActive) {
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

/**
 * Run a session-owned appearance save (shape, in-place wearable, or wearable copy) in
 * [scope], serialized by [appearanceSaveMutex] and tracked in [appearanceSaveJob].
 * Cancelling the caller's coroutine only cancels `await()`; the session-scoped upload and bake
 * finish in [scope], while session disconnect or a superseding save cancels it and resets
 * [_appearanceSyncState] back to [AppearanceSyncState.Idle] unless replaced.
 */
internal suspend fun <T> ViewerSession.runSessionAppearanceSave(
    block: suspend (markTerminalState: () -> Unit) -> T,
): T {
    with(this) {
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
                    legacyBakeTracker.clearAndTakeJob()?.let { previousBake ->
                        previousBake.cancel()
                        previousBake.join()
                    }
                    // A coordinator cancellation or superseding bake can detach the old
                    // job reference before its cancellable pipeline finishes cleanup.
                    // Drain that ownership too; do not hold the legacy mutex during the
                    // explicit save, which may itself launch and await a fresh bake.
                    legacyBakeMutex.withLock {
                        currentCoroutineContext().ensureActive()
                    }
                    try {
                        Result.success(block(markTerminalState))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        Result.failure(t)
                    }
                }
            } finally {
                val clearedSelf = appearanceSaveJob.compareAndSet(selfJob, null)
                updateAppearanceSaveActive()
                if (!terminalStateEmitted && (clearedSelf || appearanceSaveJob.get() == null)) {
                    val activeBake = legacyBakeTracker.currentJob()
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
        return deferred.await().getOrThrow()
    }
}

internal fun ViewerSession.publishActiveCapabilities(
    profile: GridCapabilityProfile,
    inlineFeatures: Map<String, Any?>?,
) {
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
internal suspend fun ViewerSession.awaitSettledCapabilities(required: List<String>): Map<String, String> {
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

private fun ViewerSession.refreshExperienceCapabilities(caps: Map<String, String>) {
    val hasGetExperiences = !caps["GetExperiences"].isNullOrBlank()
    val hasAgentExperiences = !caps["AgentExperiences"].isNullOrBlank()
    val hasExperienceList = hasGetExperiences || hasAgentExperiences
    val hasExperiencePreferences = !caps["ExperiencePreferences"].isNullOrBlank()
    val hasGetExperienceInfo = !caps["GetExperienceInfo"].isNullOrBlank()
    val hasRegionExperiences = !caps["RegionExperiences"].isNullOrBlank()
    val hasGroupExperiences = !caps["GroupExperiences"].isNullOrBlank()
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
    _groupExperiences.update { map ->
        if (map.isEmpty()) map else map.mapValues { (_, state) -> state.copy(capabilitiesAvailable = hasGroupExperiences) }
    }
}

private fun ViewerSession.refreshAccountMaturityCapability(caps: Map<String, String>) {
    val hasCap = !caps["UpdateAgentInformation"].isNullOrBlank() || !caps["AgentPreferences"].isNullOrBlank()
    _accountMaturity.update { prev ->
        prev.copy(
            canUpdate = hasCap && prev.maxAllowed != null,
        )
    }
}

private fun ViewerSession.configureRegionAppearanceSsa(
    caps: Map<String, String>,
    inlineFeatures: Map<String, Any?>?,
) {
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

private suspend fun ViewerSession.fetchSimulatorFeaturesMap(featuresCapUrl: String): Map<String, Any?>? = run {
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
internal fun ViewerSession.syncAppearanceToGridImpl(forcedRebakeIndices: Set<Int> = emptySet()) {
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

/** Launch a tracked legacy UDP bake serialized by [legacyBakeMutex] and tracked in [legacyBakeTracker]. */
internal fun ViewerSession.launchTrackedLegacyBakeContext(
    forcedRebakeIndices: Set<Int>,
    visualParamsOverride: ByteArray? = null,
    parsedWearablesSeed: Map<UUID, LLWearable> = emptyMap(),
    bakingStage: AppearanceBakeStage = AppearanceBakeStage.REQUESTING_GRID_BAKE,
    successOutcome: AppearanceSyncSuccessReason = AppearanceSyncSuccessReason.SyncedToGrid,
    persistedAfterUpload: Boolean = false,
): LegacyBakeTracker.ActiveBakeContext {
    val ctx = buildTrackedLegacyBake(forcedRebakeIndices, visualParamsOverride, parsedWearablesSeed, bakingStage, successOutcome, persistedAfterUpload)
    legacyBakeTracker.installExplicit(ctx)?.cancel()
    val _ = ctx.job.start()
    return ctx
}

/** Launch a tracked legacy UDP bake serialized by [legacyBakeMutex] and tracked in [legacyBakeTracker]. */
internal fun ViewerSession.launchTrackedLegacyBake(
    forcedRebakeIndices: Set<Int>,
    visualParamsOverride: ByteArray? = null,
    parsedWearablesSeed: Map<UUID, LLWearable> = emptyMap(),
    bakingStage: AppearanceBakeStage = AppearanceBakeStage.REQUESTING_GRID_BAKE,
    successOutcome: AppearanceSyncSuccessReason = AppearanceSyncSuccessReason.SyncedToGrid,
    persistedAfterUpload: Boolean = false,
): Job = launchTrackedLegacyBakeContext(
    forcedRebakeIndices = forcedRebakeIndices,
    visualParamsOverride = visualParamsOverride,
    parsedWearablesSeed = parsedWearablesSeed,
    bakingStage = bakingStage,
    successOutcome = successOutcome,
    persistedAfterUpload = persistedAfterUpload,
).job

private fun ViewerSession.buildTrackedLegacyBake(
    forcedRebakeIndices: Set<Int>,
    visualParamsOverride: ByteArray? = null,
    parsedWearablesSeed: Map<UUID, LLWearable> = emptyMap(),
    bakingStage: AppearanceBakeStage = AppearanceBakeStage.REQUESTING_GRID_BAKE,
    successOutcome: AppearanceSyncSuccessReason = AppearanceSyncSuccessReason.SyncedToGrid,
    persistedAfterUpload: Boolean = false,
    allowSameModeSupersessionRetry: Boolean =
        persistedAfterUpload ||
            visualParamsOverride != null ||
            parsedWearablesSeed.isNotEmpty() ||
            forcedRebakeIndices.isNotEmpty(),
): LegacyBakeTracker.ActiveBakeContext = run {
    val launchRegionGeneration = appearanceBakeCoordinator.currentRegionGeneration()
    legacyBakeTracker.createTrackedBakeContext(
        scope = scope,
        legacyBakeMutex = legacyBakeMutex,
        forcedRebakeIndices = forcedRebakeIndices,
        visualParamsOverride = visualParamsOverride,
        parsedWearablesSeed = parsedWearablesSeed,
        bakingStage = bakingStage,
        successOutcome = successOutcome,
        persistedAfterUpload = persistedAfterUpload,
        onState = { _appearanceSyncState.value = it },
        hasActiveSaveJob = { appearanceSaveJob.get() != null },
        shouldRetrySupersession = {
            allowSameModeSupersessionRetry &&
                _state.value == ConnectionState.CONNECTED &&
                circuit != null &&
                !appearanceBakeCoordinator.isSsaEnabled &&
                !appearanceBakeCoordinator.isRegionResolutionPending() &&
                appearanceBakeCoordinator.currentRegionGeneration() == launchRegionGeneration
        },
        maxSupersessionRetries = LegacyBakeTracker.DEFAULT_MAX_SUPERSESSION_RETRIES,
        runBake = {
            performLegacyBake(
                forcedRebakeIndices = forcedRebakeIndices,
                visualParamsOverride = visualParamsOverride,
                parsedWearablesSeed = parsedWearablesSeed,
                expectedRegionGeneration = launchRegionGeneration,
            )
        },
        onDeferredSync = { deferred ->
            if (_state.value == ConnectionState.CONNECTED && circuit != null && !appearanceBakeCoordinator.isSsaEnabled) {
                appearanceBakeCoordinator.requestLegacySyncIfNotSsa(deferred.isRebake, deferred.forcedRebakeIndices)
            }
        },
    )
}

/** Schedule the off-UI-thread legacy UDP baking pipeline, preserving active bake context. */
internal fun ViewerSession.scheduleLegacyBake(isRebake: Boolean, forcedRebakeIndices: Set<Int>) {
    if (_state.value != ConnectionState.CONNECTED) return
    val c = circuit ?: return
    val hasUploadCap = !_capabilities.value["UploadBakedTexture"].isNullOrBlank() || secureSessionId != Messages.NULL_UUID
    val hasPopulatedAppearance = isSelfAppearancePopulatedForLegacySync(scene.avatarAppearance(selfId))
    when (
        val outcome = legacyBakeTracker.scheduleOrDefer(
            isRebake = isRebake,
            forcedRebakeIndices = forcedRebakeIndices,
            allowEmptyFastPath = wornWearables.value.isEmpty(),
            hasUploadCap = hasUploadCap,
            hasPopulatedAppearance = hasPopulatedAppearance,
        ) { effectiveForced ->
            buildTrackedLegacyBake(
                forcedRebakeIndices = effectiveForced,
                allowSameModeSupersessionRetry = isRebake || effectiveForced.isNotEmpty(),
            )
        }
    ) {
        LegacyBakeTracker.ScheduleOutcome.Deferred -> Unit

        is LegacyBakeTracker.ScheduleOutcome.EmptyFastPath -> {
            if (isRebake) c.send(Messages.agentWearablesRequest(agentId, sessionId))
            outcome.previousJob?.cancel()
            sendAgentSetAppearance()
        }

        is LegacyBakeTracker.ScheduleOutcome.Start -> {
            if (isRebake) c.send(Messages.agentWearablesRequest(agentId, sessionId))
            outcome.previousJob?.cancel()
            val _ = outcome.newJob.start()
        }
    }
}

private sealed interface PopulatedAppearanceWaitResult {
    data class Populated(val appearance: AvatarAppearanceState) : PopulatedAppearanceWaitResult
    data object Aborted : PopulatedAppearanceWaitResult
}

private suspend fun ViewerSession.awaitPopulatedSelfAppearanceForLegacyBake(
    agentId: UUID,
    expectedRegionGeneration: Long,
    expectedCircuit: Circuit,
    expectedSessionId: UUID,
): AvatarAppearanceState? {
    val result = combine(
        scene.observeAvatarAppearance(agentId),
        state,
        appearanceBakeCoordinator.regionGenerationFlow,
    ) { observedAppearance, connState, regionGen ->
        when {
            connState != ConnectionState.CONNECTED ||
                regionGen != expectedRegionGeneration ||
                circuit !== expectedCircuit ||
                agentIdBacking != agentId ||
                sessionIdBacking != expectedSessionId -> PopulatedAppearanceWaitResult.Aborted

            isSelfAppearancePopulatedForLegacySync(observedAppearance) ->
                PopulatedAppearanceWaitResult.Populated(observedAppearance!!)

            else -> null
        }
    }.first { it != null }
    return (result as? PopulatedAppearanceWaitResult.Populated)?.appearance
}

/**
 * Resolve a locally composited baked RGBA8 [TextureData] by its uploaded asset [assetId],
 * allowing local avatar rendering to reuse the freshly baked buffer without a redundant
 * JPEG 2000 download and decode pass.
 */
fun ViewerSession.resolveLocalBakedTextureData(assetId: UUID): TextureData? = legacyBakeCache.resolveLocalBakedTextureData(assetId)

/**
 * Register a listener invoked off-lock whenever a locally composited baked texture asset ID is
 * replaced, invalidated, or trimmed in [legacyBakeCache], allowing [app.linkpoint.core.image.TextureFetcher]
 * to evict stale compressed or pre-mipped entries from its local prepared cache.
 */
fun ViewerSession.setLocalBakedTextureEvictionListener(listener: ((UUID) -> Unit)?) {
    legacyBakeCache.onLocalBakedEvicted = listener
}

internal fun ViewerSession.trimLegacyBakeCacheImpl() {
    legacyBakeCache.trimMemory()
}

internal fun ViewerSession.localBakedRgbaCacheSizeForTest(): Int = legacyBakeCache.localBakedRgbaCount()

internal suspend fun ViewerSession.performLegacyBake(
    forcedRebakeIndices: Set<Int>,
    visualParamsOverride: ByteArray? = null,
    parsedWearablesSeed: Map<UUID, LLWearable> = emptyMap(),
    expectedRegionGeneration: Long = appearanceBakeCoordinator.currentRegionGeneration(),
) {
    val c = circuit ?: throw CancellationException("Legacy appearance bake aborted: no active circuit.")
    if (_state.value != ConnectionState.CONNECTED) {
        throw CancellationException("Legacy appearance bake aborted: session is not connected.")
    }
    val bakeAgent = agentId
    val bakeSession = sessionId
    val bakeRegionGeneration = expectedRegionGeneration
    val bakeCacheEpoch = legacyBakeCache.captureBakeEpoch(bakeRegionGeneration)
    val bakeContext = currentCoroutineContext()
    val wearablesSnapshot = HashMap(wornWearables.value)
    val appearance = scene.avatarAppearance(bakeAgent)
    val authoritativeGeneration = appearance?.authoritativeBakeGeneration ?: 0L

    fun sameRegion(): Boolean = circuit === c && agentIdBacking == bakeAgent && sessionIdBacking == bakeSession &&
        _state.value == ConnectionState.CONNECTED

    fun requirePublication(
        expectedAuthoritativeGeneration: Long = authoritativeGeneration,
        publish: () -> Unit = {},
    ) {
        bakeContext.ensureActive()
        val accepted = appearanceBakeCoordinator.withCurrentRegionGeneration(bakeRegionGeneration) {
            sameRegion() && scene.withAuthoritativeBakeGeneration(bakeAgent, expectedAuthoritativeGeneration) {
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
    val hasVisualParamsOverride = visualParamsOverride != null && visualParamsOverride.isNotEmpty()
    var params = when {
        hasVisualParamsOverride -> visualParamsOverride.copyOf()
        existingParams != null && existingParams.isNotEmpty() -> existingParams.copyOf()
        else -> VisualParams.defaultParams()
    }

    // If no wearables are known yet and no explicit rebake was requested (or no upload transport is available,
    // or self appearance is not yet populated), preserve the simulator-cached baked TextureEntry instead of
    // overwriting it with empty bake slots or default Ruth parameters.
    val hasUploadCap = !_capabilities.value["UploadBakedTexture"].isNullOrBlank() ||
        secureSessionId != Messages.NULL_UUID
    val selfAppearancePopulated = isSelfAppearancePopulatedForLegacySync(appearance)
    if (wearablesSnapshot.isEmpty() && (forcedRebakeIndices.isEmpty() || !hasUploadCap || (!hasVisualParamsOverride && !selfAppearancePopulated))) {
        if (hasVisualParamsOverride || selfAppearancePopulated) {
            requirePublication {
                sendAgentSetAppearance(params)
            }
            return
        }
        val awaitedAppearance = awaitPopulatedSelfAppearanceForLegacyBake(
            agentId = bakeAgent,
            expectedRegionGeneration = bakeRegionGeneration,
            expectedCircuit = c,
            expectedSessionId = bakeSession,
        )
        if (awaitedAppearance == null) {
            bakeContext.ensureActive()
            throw CancellationException("Deferred legacy appearance sync cancelled before self appearance populated.")
        }
        val populatedAppearance = scene.avatarAppearance(bakeAgent)
        if (!isSelfAppearancePopulatedForLegacySync(populatedAppearance)) {
            bakeContext.ensureActive()
            throw LegacyBakeSupersededException()
        }
        val populatedParams = populatedAppearance!!.persistedVisualParams.copyOf()
        requirePublication(expectedAuthoritativeGeneration = populatedAppearance.authoritativeBakeGeneration) {
            sendAgentSetAppearance(populatedParams)
        }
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
                params = VisualParams.projectWearableSlot(
                    base = params,
                    wearableType = wType,
                    layers = nonNullWorn.mapNotNull { preResolvedWearables[it.assetId] },
                )
                updatedParams = true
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

    val activeDeviceTier = deviceTier
    val hashes = LegacyBakeHasher.computeAllHashes(wearablesSnapshot, params, deviceTier = activeDeviceTier)
    val needsCacheLookup = hashes.any { (bakeIdx, _) -> bakeIdx !in forcedRebakeIndices }
    val serial = cachedTextureSerial.getAndIncrement()
    val cachedResponse = if (needsCacheLookup) {
        val wait = CompletableDeferred<Incoming.AgentCachedTextureResponse>()
        cachedTextureWaits[serial] = wait
        try {
            requirePublication {
                c.send(Messages.agentCachedTexture(bakeAgent, bakeSession, serial, hashes))
            }
            withTimeoutOrNull(LEGACY_CACHE_WAIT_MS) { wait.await() }
        } finally {
            cachedTextureWaits.remove(serial, wait)
        }
    } else {
        requirePublication {
            c.send(Messages.agentCachedTexture(bakeAgent, bakeSession, serial, hashes))
        }
        null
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
    val compositePermits = resolveLegacyBakeCompositePermits(bakeDefaults.legacyBakeCompositeConcurrency)
    val cpuCompositeSemaphore = Semaphore(compositePermits)
    val httpUploadSemaphore = Semaphore(bakeDefaults.legacyBakeUploadConcurrency.coerceAtLeast(1))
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
            val textureEntries = java.util.concurrent.ConcurrentHashMap<Pair<UUID, Int>, ActiveBakeTextureEntry>()
            legacyBakeRetainedTextureCountBacking.set(0)
            fun acquireTexture(texId: UUID, targetSizePx: Int): ActiveBakeTextureEntry {
                val key = texId to targetSizePx
                val entry = textureEntries.compute(key) { _, existing ->
                    if (existing != null) {
                        existing.activeConsumers++
                        existing
                    } else {
                        ActiveBakeTextureEntry(
                            deferred = async(Dispatchers.IO, start = CoroutineStart.LAZY) {
                                currentCoroutineContext().ensureActive()
                                val j2kBytes = fetchRawTextureBytes(textureCap, texId, textureFetchSemaphore, bakeScope)
                                    ?: return@async null
                                cpuCompositeSemaphore.withPermit {
                                    currentCoroutineContext().ensureActive()
                                    withContext(Dispatchers.Default) {
                                        AvatarLayerCompositor.decodeBounded(
                                            j2kBytes = j2kBytes,
                                            targetSize = targetSizePx,
                                            strictBound = strictDecodeBound,
                                        )
                                    }
                                }
                            },
                            activeConsumers = 1,
                        )
                    }
                }!!
                legacyBakeRetainedTextureCountBacking.set(textureEntries.size)
                val _ = entry.deferred.start()
                return entry
            }
            fun releaseTexture(key: Pair<UUID, Int>, entry: ActiveBakeTextureEntry) {
                val _ = textureEntries.computeIfPresent(key) { _, current ->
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
                        val layerBakeSize = AvatarLayerCompositor.resolveBakeSize(layer, activeDeviceTier)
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
                        val compositeResult: AvatarLayerCompositor.CompositeBakeResult? = try {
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
                                                    acquireTexture(texId, layerBakeSize)
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            val layerDecodedTextures = HashMap<UUID, J2kImage?>(layerTextureEntries.size)
                            for ((texId, entry) in layerTextureEntries) {
                                layerDecodedTextures[texId] = entry.deferred.await()
                            }

                            cpuCompositeSemaphore.withPermit {
                                currentCoroutineContext().ensureActive()
                                legacyBakeCompositeHookForTest?.invoke(layer)
                                when (
                                    val compositeOutcome = streamCompositeWearableLayer(
                                        layer,
                                        wearablesSnapshot,
                                        layerParsedWearables,
                                        layerDecodedTextures,
                                        layerBakeSize,
                                        cpuCompositeSemaphore,
                                        compositePermits,
                                    )
                                ) {
                                    StreamedLayerCompositeOutcome.Failed -> null

                                    StreamedLayerCompositeOutcome.Empty -> {
                                        if (layer.isBomOnly) {
                                            emptyBom = true
                                        } else {
                                            // Never composite or upload flat baseRgba placeholders when no textures contributed.
                                            clearToDefault = true
                                        }
                                        null
                                    }

                                    is StreamedLayerCompositeOutcome.Baked -> compositeOutcome.result
                                }
                            }
                        } finally {
                            for ((texId, entry) in layerTextureEntries) {
                                releaseTexture(texId to layerBakeSize, entry)
                            }
                            layerTextureEntries.clear()
                        }

                        if (compositeResult == null) {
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
                                uploadLegacyBakedTexture(compositeResult.j2kBytes, httpUploadSemaphore)
                            }
                            val bakedRgba = if (uploadedId != null) {
                                BakedRgbaBuffer(
                                    width = compositeResult.width,
                                    height = compositeResult.height,
                                    rgbaTopDown = compositeResult.rgba,
                                )
                            } else {
                                null
                            }
                            LegacyBakeLayerOutcome(
                                bakeIdx = pending.bakeIdx,
                                hashId = pending.hashId,
                                layer = layer,
                                uploadedId = uploadedId,
                                bakedRgba = bakedRgba,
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
    val avatarSize = VisualParams.computeAvatarSize(params)
    bakeContext.ensureActive()
    val published = appearanceBakeCoordinator.withCurrentRegionGeneration(bakeRegionGeneration) {
        sameRegion() && scene.publishLegacyBakedTextureEntry(bakeAgent, authoritativeGeneration) {
            bakeContext.ensureActive()
            if (appearanceBakeCoordinator.isSsaEnabled) {
                throw LegacyBakeSupersededException()
            }
            val (resolvedBaked, wearableData) = legacyBakeCache.commitBake(
                expectedRegionGeneration = bakeRegionGeneration,
                expectedCacheEpoch = bakeCacheEpoch,
            ) { bakedTextures, bakeCacheHashes ->
                val resolved = resolveLegacyBakedLayers(
                    hashes = hashes,
                    preResolvedByIndex = preResolvedByIndex,
                    bakedOutcomesByIndex = bakedOutcomesByIndex,
                    existingTe = appearance?.textures,
                    lastBakedTextures = bakedTextures,
                    lastBakeCacheHashes = bakeCacheHashes,
                    failedLayers = failedLayers,
                    onBakedRgbaCommitted = { uploadedId, bakedRgba, replacedId ->
                        legacyBakeCache.putLocalBakedRgbaLocked(uploadedId, bakedRgba, replacedId)
                    },
                    onBakedSlotReplaced = { replacedId ->
                        legacyBakeCache.evictUnusedLocalBakedRgbaLocked(replacedId)
                    },
                )
                val data = hashes.mapNotNull { (bakeIdx, _) ->
                    bakeCacheHashes[bakeIdx]?.let { bakeIdx to it }
                }
                resolved to data
            } ?: throw LegacyBakeSupersededException()

            val bakedTextureEntry = AvatarLayerCompositor.buildBakedTextureEntry(resolvedBaked, hasSkirt)
            val teBytes = bakedTextureEntry.serialize()
            val appSerial = appearanceSerial.getAndIncrement()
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
            LegacyBakedTexturePublication(bakedTextureEntry, teBytes)
        }
    }
    if (!published) {
        bakeContext.ensureActive()
        throw LegacyBakeSupersededException()
    }
    if (failedLayers.isNotEmpty()) {
        val layerNames = failedLayers.joinToString(", ") { it.name.lowercase() }
        throw java.io.IOException("Failed to bake/upload texture(s) for $layerNames.")
    }
}

private fun ViewerSession.hasValidTextureForLayer(
    layer: BakedTextureLayer,
    wearableType: WearableType,
    wearables: Map<WearableType, List<WornWearable>>,
    parsedCache: Map<UUID, LLWearable?>,
): LayerTexturePresence {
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

private const val ROW_BAND_PARALLEL_MIN_SIZE = AvatarLayerCompositor.MAX_BAKE_SIZE

private fun resolveLegacyBakeCompositePermits(configuredConcurrency: Int): Int {
    val maxPermits = configuredConcurrency.coerceAtLeast(1)
    return if (maxPermits == 1) 1 else Runtime.getRuntime().availableProcessors().coerceIn(1, maxPermits)
}

private suspend fun ViewerSession.streamCompositeWearableLayer(
    layer: BakedTextureLayer,
    wearables: Map<WearableType, List<WornWearable>>,
    parsedCache: Map<UUID, LLWearable?>,
    decodedTextures: Map<UUID, J2kImage?>,
    bakeSize: Int,
    cpuCompositeSemaphore: Semaphore,
    maxBandWorkers: Int,
): StreamedLayerCompositeOutcome {
    val inputs = ArrayList<AvatarLayerCompositor.LayerInput>()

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
                        inputs += AvatarLayerCompositor.LayerInput(
                            image = ZERO_ALPHA_MASK_IMAGE,
                            isAlphaMask = true,
                        )
                    }
                    continue
                }
                val decoded = decodedTextures[texId] ?: return StreamedLayerCompositeOutcome.Failed
                inputs += AvatarLayerCompositor.LayerInput(
                    image = decoded,
                    isAlphaMask = slotEntry.isAlphaMask,
                    tintR = tintR,
                    tintG = tintG,
                    tintB = tintB,
                )
            }
        }
    }
    if (inputs.isEmpty()) return StreamedLayerCompositeOutcome.Empty
    currentCoroutineContext().ensureActive()

    val compositor = AvatarLayerCompositor.startStreaming(layer, bakeSize)
    val preparedBlends = ArrayList<AvatarLayerCompositor.PreparedLayerBlend>(inputs.size)
    for (input in inputs) {
        compositor.prepareBlend(
            image = input.image,
            isAlphaMask = input.isAlphaMask,
            tintR = input.tintR,
            tintG = input.tintG,
            tintB = input.tintB,
        )?.let { preparedBlends += it }
    }
    compositor.recordBlended(inputs.size)

    // Opportunistically borrow idle permits from cpuCompositeSemaphore via non-blocking
    // tryAcquire() so large 1024x1024 canvases parallelize across row bands without risking
    // deadlock or exceeding DeviceTier concurrency limits.
    var extraPermits = 0
    if (compositor.size >= ROW_BAND_PARALLEL_MIN_SIZE && maxBandWorkers > 1) {
        while (extraPermits < maxBandWorkers - 1 && cpuCompositeSemaphore.tryAcquire()) {
            extraPermits++
        }
    }
    try {
        val workerCount = 1 + extraPermits
        val outRgba = compositor.ensureRgbaBuffer()
        val canvasSize = compositor.size
        if (workerCount == 1) {
            for (prepared in preparedBlends) {
                currentCoroutineContext().ensureActive()
                compositor.blendPreparedRows(prepared, 0, canvasSize)
            }
            compositor.materializeRgbaRows(outRgba, 0, canvasSize)
        } else {
            coroutineScope {
                for (band in 0 until workerCount - 1) {
                    val startRow = (band * canvasSize) / workerCount
                    val endRow = ((band + 1) * canvasSize) / workerCount
                    val _ = launch(Dispatchers.Default) {
                        for (prepared in preparedBlends) {
                            currentCoroutineContext().ensureActive()
                            compositor.blendPreparedRows(prepared, startRow, endRow)
                        }
                        compositor.materializeRgbaRows(outRgba, startRow, endRow)
                    }
                }
                val lastStart = ((workerCount - 1) * canvasSize) / workerCount
                for (prepared in preparedBlends) {
                    currentCoroutineContext().ensureActive()
                    compositor.blendPreparedRows(prepared, lastStart, canvasSize)
                }
                compositor.materializeRgbaRows(outRgba, lastStart, canvasSize)
            }
        }
        compositor.markRgbaMaterialized()
    } finally {
        repeat(extraPermits) { cpuCompositeSemaphore.release() }
    }

    currentCoroutineContext().ensureActive()
    return StreamedLayerCompositeOutcome.Baked(compositor.finish())
}

internal suspend fun ViewerSession.fetchWearableAssetInternal(
    assetId: UUID,
    wearableType: WearableType,
    viewerAssetCap: String?,
    httpTimeoutMs: Int,
    fetchSemaphore: Semaphore? = null,
    cacheWriteScope: CoroutineScope? = null,
): WearableAssetFetchOutcome {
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
        val url = viewerAssetUrl(normalizedCap, paramName, assetId)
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

internal suspend fun ViewerSession.fetchWearableAsset(
    worn: WornWearable,
    viewerAssetCap: String?,
    fetchSemaphore: Semaphore,
    cacheWriteScope: CoroutineScope,
): LLWearable? = run {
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

private suspend fun ViewerSession.fetchRawTextureBytes(
    textureCap: String?,
    textureId: UUID,
    fetchSemaphore: Semaphore,
    cacheWriteScope: CoroutineScope,
): ByteArray? {
    val cacheKey = textureAssetCacheKey(textureId)
    val rawTextureCache = textureDiskCache ?: assetDiskCache
    val cached = rawTextureCache?.get(cacheKey)
    if (cached != null && cached.isNotEmpty()) return cached
    val expectedDirGen = rawTextureCache?.dirGeneration()

    val fetchedBytes = fetchSemaphore.withPermit {
        currentCoroutineContext().ensureActive()
        if (!textureCap.isNullOrBlank()) {
            val url = viewerAssetUrl(textureCap, "texture_id", textureId)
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

internal suspend fun ViewerSession.fetchAssetBytesViaUdp(assetId: UUID, assetType: Int): ByteArray? {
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

internal suspend fun ViewerSession.fetchRawTextureBytesViaUdp(textureId: UUID): ByteArray? {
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

internal fun ViewerSession.onTransferInfo(m: Incoming.TransferInfo) {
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

internal fun ViewerSession.onTransferPacket(m: Incoming.TransferPacket) {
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

private fun ViewerSession.tryCompleteUdpTransferLocked(pending: PendingUdpTransfer) {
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

internal fun ViewerSession.onTransferAbort(m: Incoming.TransferAbort) {
    val pending = activeUdpTransfers.remove(m.transferId) ?: return
    synchronized(pending) {
        pending.failureStatus = Messages.TRANSFER_STATUS_ABORT
        pending.completion.complete(null)
    }
}

internal fun ViewerSession.onImageData(m: Incoming.ImageData) {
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

internal fun ViewerSession.onImagePacket(m: Incoming.ImagePacket) {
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

private fun ViewerSession.tryCompleteUdpImageLocked(pending: PendingUdpImage) {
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

internal fun ViewerSession.onImageNotInDatabase(m: Incoming.ImageNotInDatabase) {
    val pending = activeUdpImages.remove(m.imageId) ?: return
    synchronized(pending) {
        pending.completion.complete(null)
    }
}

internal fun ViewerSession.cancelAllUdpDownloads() {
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

internal suspend fun ViewerSession.uploadLegacyBakedTexture(
    j2kBytes: ByteArray,
    uploadSemaphore: Semaphore,
): UUID? {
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

internal fun ViewerSession.handleRebakeAvatarTextures(requestedTextureId: UUID) {
    if (_state.value != ConnectionState.CONNECTED || circuit == null) return
    if (appearanceBakeCoordinator.isSsaEnabled) {
        // SSA grids bake server-side; trigger SSA sync without client-side compositing.
        syncAppearanceToGrid()
        return
    }
    val matchedIndices = HashSet<Int>()
    val currentRegionGen = appearanceBakeCoordinator.currentRegionGeneration()
    for ((bakeIdx, bakedId) in legacyBakeCache.snapshotBakedTexturesForRegion(currentRegionGen)) {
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
