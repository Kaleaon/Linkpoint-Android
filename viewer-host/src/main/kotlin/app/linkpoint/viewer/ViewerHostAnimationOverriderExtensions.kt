package app.linkpoint.viewer

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AnimFetcher
import app.linkpoint.core.scene.ExternalAoSource
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.tools.AoAnimEntry
import app.linkpoint.core.tools.AoLocomotionState
import app.linkpoint.core.tools.AoProfile
import app.linkpoint.core.tools.AoRuntimeState
import app.linkpoint.core.tools.AoSet
import app.linkpoint.core.tools.AoSitOverrideMode
import app.linkpoint.core.tools.AoSlot
import app.linkpoint.core.tools.AoSlotConfig
import app.linkpoint.core.tools.AoStepDirection
import app.linkpoint.core.tools.ExternalAoConflictKind
import app.linkpoint.core.tools.PoseStandStance
import app.linkpoint.core.tools.PoseStandTransition
import app.linkpoint.core.tools.ZhaoAoImportResult
import app.linkpoint.core.tools.ZhaoAoNotecardParser
import app.linkpoint.viewer.data.saveAoProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.UUID

// ---- Built-In Client-Side Animation Overrider (AO) -----------------------------------------

internal fun ViewerHost.resolveWorldAnimationSourceName(
    src: app.linkpoint.core.scene.SceneStore.WorldAnimationSource,
): String? {
    val obj = src.simObject
    if (obj != null) {
        session.objectPropertiesFor(obj.localId, obj.fullId ?: src.sourceId)
            ?.name
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }
        var cur: app.linkpoint.core.scene.SimObject = obj
        var hops = 0
        while (cur.parentId != 0L && hops++ < 8) {
            val parent = session.scene.get(cur.parentId) ?: break
            if (parent.isAvatar) break
            cur = parent
        }
        if (cur.localId != obj.localId) {
            session.objectPropertiesFor(cur.localId, cur.fullId)
                ?.name
                ?.takeIf { it.isNotBlank() }
                ?.let { return it }
        }
    }
    return session.objectProperties.value[src.sourceId]?.name?.takeIf { it.isNotBlank() }
}

internal fun ViewerHost.setMouselookActiveImpl(active: Boolean) {
    if (_aoMouselookActive.value != active) {
        _aoMouselookActive.value = active
    }
}

internal fun ViewerHost.currentAoLocomotion(): AoLocomotionState {
    val loco = session.locomotion.value
    val mouselook = loco.isMouselook || _aoMouselookActive.value
    return if (loco.isMouselook == mouselook) loco else loco.copy(isMouselook = mouselook)
}

internal fun ViewerHost.evaluateAoNow(forceNextStand: Boolean = false) {
    evaluateAoNowInternal(forceNextStand = forceNextStand, allowManualStopRestart = true)
}

internal fun ViewerHost.resolveExternalAoSourceName(source: ExternalAoSource): String? = when (source.kind) {
    ExternalAoConflictKind.HUD -> {
        val hud = source.simObject
        hud?.attachItemId
            ?.let { session.inventory.value.findItem(it)?.name }
            ?.takeIf { it.isNotBlank() }
            ?: hud?.let { session.objectPropertiesFor(it.localId, it.fullId)?.name?.takeIf(String::isNotBlank) }
            ?: "HUD AO"
    }

    ExternalAoConflictKind.BODY_ATTACHMENT -> {
        val obj = source.simObject
        obj?.attachItemId
            ?.let { session.inventory.value.findItem(it)?.name }
            ?.takeIf { it.isNotBlank() }
            ?: obj?.let { session.objectPropertiesFor(it.localId, it.fullId)?.name?.takeIf(String::isNotBlank) }
    }

    ExternalAoConflictKind.SERVER_OVERRIDE -> null
}

internal fun ViewerHost.schedulePendingExternalAoAnimDecodes(
    animFetcher: AnimFetcher,
    pendingIds: Set<UUID>,
) {
    if (pendingIds.isEmpty()) return
    for (animId in pendingIds) {
        if (animFetcher.failure(animId) != null) continue
        if (!pendingExternalAoAnimDecodes.add(animId)) continue
        val deferred = animFetcher.request(animId)
        if (deferred == null) {
            val _ = pendingExternalAoAnimDecodes.remove(animId)
            continue
        }
        val _ = scope.launch {
            try {
                val result = deferred.await()
                if (result.isSuccess && session.state.value == ConnectionState.CONNECTED) {
                    evaluateAoNowInternal(allowManualStopRestart = false)
                }
            } finally {
                val _ = pendingExternalAoAnimDecodes.remove(animId)
            }
        }
    }
}

internal fun ViewerHost.evaluateAoNowInternal(
    forceNextStand: Boolean = false,
    forceStepDirection: AoStepDirection? = null,
    selectSlot: AoSlot? = null,
    selectAssetId: UUID? = null,
    allowManualStopRestart: Boolean = true,
) {
    if (session.state.value != ConnectionState.CONNECTED) return
    val animFetcher = session.animFetcher ?: animations
    val sessionLocalAnims = session.locallyStartedAnimations()
    val aoPlayingId = synchronized(aoLock) { aoController.currentPlayingAssetId() }
    val locallyStarted = if (aoPlayingId != null && aoPlayingId !in sessionLocalAnims) {
        HashSet<UUID>(sessionLocalAnims.size + 1).apply {
            addAll(sessionLocalAnims)
            add(aoPlayingId)
        }
    } else {
        sessionLocalAnims
    }
    val worldSources = session.scene.activeWorldAnimationSources(session.selfId)
    val worldSourceIds = if (worldSources.isEmpty()) {
        emptySet()
    } else {
        worldSources.mapTo(HashSet(worldSources.size)) { it.sourceId }
    }
    val externalAoDetection = session.scene.activeExternalAoSources(
        avatarFullId = session.selfId,
        peekAnimation = animFetcher::peek,
        locallyStartedAnimations = locallyStarted,
        activeWorldSourceIds = worldSourceIds,
    )
    schedulePendingExternalAoAnimDecodes(animFetcher, externalAoDetection.pendingAnimationIds)
    val primaryExternalAo = externalAoDetection.primarySource
    val externalConflict = primaryExternalAo != null
    val externalSourceName = primaryExternalAo?.let { resolveExternalAoSourceName(it) }
    val externalConflictKind = primaryExternalAo?.kind
    val worldSourceActive = worldSources.isNotEmpty()
    val worldSourceName = worldSources.firstOrNull()?.let { resolveWorldAnimationSourceName(it) }
    val simulatorActiveAnimations = session.selfActiveAnimations.value
    val updates = synchronized(aoLock) {
        if (session.state.value != ConnectionState.CONNECTED) return
        val (pendingUpdates, runtime) = aoController.evaluate(
            profile = aoProfile.value,
            locomotion = currentAoLocomotion(),
            nowMs = System.currentTimeMillis(),
            forceNextStand = forceNextStand,
            hudAoConflictDetected = externalConflict,
            hudAoConflictSourceName = externalSourceName,
            worldAnimationSourceActive = worldSourceActive,
            worldAnimationSourceName = worldSourceName,
            forceStepDirection = forceStepDirection,
            selectSlot = selectSlot,
            selectAssetId = selectAssetId,
            simulatorActiveAnimations = simulatorActiveAnimations,
            allowManualStopRestart = allowManualStopRestart,
            externalAoConflictKind = externalConflictKind,
        )
        aoRuntime.value = runtime
        pendingUpdates
    }
    if (updates.isNotEmpty() && session.state.value == ConnectionState.CONNECTED) {
        session.sendAnimations(updates)
    }
}

internal fun ViewerHost.updateAoProfile(transform: (AoProfile) -> AoProfile) {
    val updated = transform(aoProfile.value)
    aoProfile.value = updated
    prefs.saveAoProfile(activeAccountKey(), updated, legacyActiveAccountKey())
    if (session.state.value == ConnectionState.CONNECTED) {
        evaluateAoNow()
    } else {
        synchronized(aoLock) {
            aoRuntime.value = AoRuntimeState(
                enabled = updated.enabled,
                activeSetId = updated.activeSet().id,
                activeSetName = updated.activeSet().name,
            )
        }
    }
}

internal fun ViewerHost.setAoEnabledImpl(enabled: Boolean) {
    synchronized(poseStandLock) {
        val transition = poseStandController.onManualAoChanged(enabled)
        _poseStandState.value = transition.state
    }
    updateAoProfile { it.copy(enabled = enabled) }
}

// ---- Built-in Client-Side Pose Stand -------------------------------------------------------

internal fun ViewerHost.activeSelfAvatarAnimations(): List<UUID> {
    val selfId = session.selfId ?: return emptyList()
    return session.scene.avatarAppearance(selfId)?.animations.orEmpty()
}

internal fun ViewerHost.applyPoseStandTransition(transition: PoseStandTransition) {
    _poseStandState.value = transition.state
    transition.aoEnabledChange?.let { targetAoEnabled ->
        updateAoProfile { it.copy(enabled = targetAoEnabled) }
    }
    if (transition.animationUpdates.isNotEmpty() && session.state.value == ConnectionState.CONNECTED) {
        session.sendAnimations(transition.animationUpdates)
    }
    val selfId = session.selfId
    if (selfId != null) {
        val previewId = transition.localPreviewAnimationId
        when {
            previewId != null -> {
                session.scene.setLocalPreviewAnimation(selfId, previewId)
            }

            transition.clearLocalPreview -> {
                session.scene.clearLocalPreviewAnimation(selfId)
            }
        }
    }
}

internal fun ViewerHost.setPoseStandEnabledImpl(enabled: Boolean) {
    val connected = session.state.value == ConnectionState.CONNECTED
    val transition = synchronized(poseStandLock) {
        if (enabled) {
            poseStandController.activate(
                stance = poseStandController.state.selectedStance,
                currentAoEnabled = aoProfile.value.enabled,
                activeAvatarAnimations = activeSelfAvatarAnimations(),
                connected = connected,
            )
        } else {
            poseStandController.deactivate(connected = connected)
        }
    }
    applyPoseStandTransition(transition)
}

internal fun ViewerHost.togglePoseStandImpl() {
    setPoseStandEnabled(!poseStandState.value.active)
}

internal fun ViewerHost.selectPoseStandStanceImpl(stance: PoseStandStance) {
    prefs.poseStandSelectedStance = stance.id
    val connected = session.state.value == ConnectionState.CONNECTED
    val transition = synchronized(poseStandLock) {
        poseStandController.selectStance(stance = stance, connected = connected)
    }
    applyPoseStandTransition(transition)
}

internal fun ViewerHost.setPoseStandAutoStandImpl(enabled: Boolean) {
    prefs.poseStandAutoStand = enabled
    val transition = synchronized(poseStandLock) {
        poseStandController.setAutoStand(enabled)
    }
    _poseStandState.value = transition.state
}

internal fun ViewerHost.onBodyShapeStudioOpenedImpl() {
    val connected = session.state.value == ConnectionState.CONNECTED
    val transition = synchronized(poseStandLock) {
        poseStandController.onBodyShapeStudioOpened(
            currentAoEnabled = aoProfile.value.enabled,
            activeAvatarAnimations = activeSelfAvatarAnimations(),
            connected = connected,
        )
    }
    applyPoseStandTransition(transition)
}

internal fun ViewerHost.onBodyShapeStudioClosedImpl() {
    val connected = session.state.value == ConnectionState.CONNECTED
    val transition = synchronized(poseStandLock) {
        poseStandController.onBodyShapeStudioClosed(connected = connected)
    }
    applyPoseStandTransition(transition)
}

internal fun ViewerHost.handlePoseStandRegionChanged() {
    val connected = session.state.value == ConnectionState.CONNECTED
    val transition = synchronized(poseStandLock) {
        poseStandController.onRegionChanged(connected = connected)
    }
    applyPoseStandTransition(transition)
}

internal fun ViewerHost.handlePoseStandDisconnected() {
    val transition = synchronized(poseStandLock) {
        poseStandController.onDisconnected()
    }
    applyPoseStandTransition(transition)
}

// ---- Avatar Health Recovery ----------------------------------------------------------------

internal fun ViewerHost.stopAvatarAnimationsForRecoveryImpl(): app.linkpoint.core.AvatarHealthActionResult {
    if (aoProfile.value.enabled) {
        setAoEnabled(false)
    }
    return session.stopAvatarAnimations()
}

internal fun ViewerHost.stopAnimationsAndRevokeForRecoveryImpl(): app.linkpoint.core.AvatarHealthActionResult {
    if (aoProfile.value.enabled) {
        setAoEnabled(false)
    }
    return session.stopAnimationsAndRevokePermissions()
}

internal fun ViewerHost.fullAvatarResetForRecoveryImpl(onResetSkeleton: () -> Unit): app.linkpoint.core.AvatarHealthActionResult {
    if (aoProfile.value.enabled) {
        setAoEnabled(false)
    }
    return session.fullAvatarReset(onResetSkeleton = onResetSkeleton)
}

internal suspend fun ViewerHost.runCharacterTestForRecoveryImpl(
    gender: app.linkpoint.core.model.CharacterTestGender,
    saveBackup: Boolean,
    onResetSkeleton: () -> Unit,
): app.linkpoint.core.AvatarHealthActionResult {
    if (session.state.value == ConnectionState.CONNECTED && aoProfile.value.enabled) {
        setAoEnabled(false)
    }
    return session.runCharacterTest(
        gender = gender,
        saveBackup = saveBackup,
        onResetSkeleton = onResetSkeleton,
    )
}

// ---- Animation Explorer --------------------------------------------------------------------

internal fun ViewerHost.clearAoPlayingAssetIfMatched(animationId: UUID) {
    synchronized(aoLock) {
        if (aoController.clearPlayingAsset(animationId)) {
            aoRuntime.value = aoRuntime.value.copy(
                playingAssetId = null,
                playingName = null,
                nextReconciliationAtMs = null,
            )
        }
    }
}

internal fun ViewerHost.stopSingleAnimationForExplorerImpl(animationId: UUID): app.linkpoint.core.AvatarHealthActionResult {
    val result = session.stopSingleAnimation(animationId)
    if (result.success) {
        clearAoPlayingAssetIfMatched(animationId)
    }
    return result
}

internal fun ViewerHost.stopAndRevokeAnimationSourceForExplorerImpl(
    animationId: UUID,
    sourceObjectId: UUID?,
): app.linkpoint.core.AvatarHealthActionResult {
    val result = session.stopAndRevokeAnimationSource(animationId, sourceObjectId)
    if (result.success) {
        clearAoPlayingAssetIfMatched(animationId)
    }
    return result
}

internal fun ViewerHost.toggleLocalPreviewAnimationImpl(animationId: UUID): Boolean {
    val selfId = session.selfId ?: return false
    if (selfId == Messages.NULL_UUID || animationId == Messages.NULL_UUID) {
        return false
    }
    val current = session.scene.localPreviewAnimation(selfId)
    return if (current == animationId) {
        session.scene.clearLocalPreviewAnimation(selfId)
        false
    } else {
        session.scene.setLocalPreviewAnimation(selfId, animationId)
        true
    }
}

internal fun ViewerHost.clearLocalPreviewAnimationForSelfImpl() {
    val selfId = session.selfId ?: return
    if (selfId != Messages.NULL_UUID) {
        session.scene.clearLocalPreviewAnimation(selfId)
    }
}

internal fun ViewerHost.selectAoSetImpl(setId: String) = updateAoProfile { profile ->
    if (profile.sets.any { it.id == setId }) profile.copy(activeSetId = setId) else profile
}

internal fun ViewerHost.createAoSetImpl(name: String) {
    val clean = name.trim().ifBlank { "AO Set ${aoProfile.value.sets.size + 1}" }.take(40)
    val newSet = AoSet(name = clean)
    updateAoProfile { it.copy(activeSetId = newSet.id, sets = it.sets + newSet) }
}

internal fun ViewerHost.renameAoSetImpl(setId: String, newName: String) {
    val clean = newName.trim().take(40)
    if (clean.isEmpty()) return
    updateAoProfile { profile ->
        profile.copy(sets = profile.sets.map { if (it.id == setId) it.copy(name = clean) else it })
    }
}

internal fun ViewerHost.deleteAoSetImpl(setId: String) = updateAoProfile { profile ->
    if (profile.sets.size <= 1) return@updateAoProfile profile
    val remaining = profile.sets.filterNot { it.id == setId }
    val nextActive = if (profile.activeSetId == setId) remaining.first().id else profile.activeSetId
    profile.copy(activeSetId = nextActive, sets = remaining)
}

internal fun ViewerHost.updateAoSetOptionsImpl(
    setId: String,
    standCycleSeconds: Int? = null,
    randomizeStands: Boolean? = null,
    sitOverrideMode: AoSitOverrideMode? = null,
    yieldToHudAo: Boolean? = null,
    mouselookStandDisable: Boolean? = null,
) = updateAoProfile { profile ->
    profile.copy(
        sets = profile.sets.map { set ->
            if (set.id != setId) {
                set
            } else {
                var updated = set.copy(
                    sitOverrideMode = sitOverrideMode ?: set.sitOverrideMode,
                    yieldToHudAo = yieldToHudAo ?: set.yieldToHudAo,
                    mouselookStandDisable = mouselookStandDisable ?: set.mouselookStandDisable,
                )
                if (standCycleSeconds != null || randomizeStands != null) {
                    val currentStand = updated.slotConfigFor(AoSlot.STAND)
                    updated = updated.withSlotConfig(
                        AoSlot.STAND,
                        currentStand.copy(
                            cycleSeconds = (standCycleSeconds ?: currentStand.cycleSeconds)
                                .coerceIn(AoSlotConfig.MIN_CYCLE_SECONDS, AoSlotConfig.MAX_CYCLE_SECONDS),
                            randomize = randomizeStands ?: currentStand.randomize,
                        ),
                    )
                }
                updated
            }
        },
    )
}

internal fun ViewerHost.updateAoSlotConfigImpl(
    setId: String,
    slot: AoSlot,
    cycleEnabled: Boolean? = null,
    randomize: Boolean? = null,
    cycleSeconds: Int? = null,
) = updateAoProfile { profile ->
    profile.copy(
        sets = profile.sets.map { set ->
            if (set.id != setId) {
                set
            } else {
                val current = set.slotConfigFor(slot)
                set.withSlotConfig(
                    slot,
                    current.copy(
                        cycleEnabled = cycleEnabled ?: current.cycleEnabled,
                        randomize = randomize ?: current.randomize,
                        cycleSeconds = (cycleSeconds ?: current.cycleSeconds)
                            .coerceIn(AoSlotConfig.MIN_CYCLE_SECONDS, AoSlotConfig.MAX_CYCLE_SECONDS),
                    ),
                )
            }
        },
    )
}

internal fun ViewerHost.addAnimationToAoImpl(slot: AoSlot, item: InventoryItem) {
    val assetId = item.assetId ?: item.id
    val entry = AoAnimEntry(itemId = item.id, assetId = assetId, name = item.name.ifBlank { "Animation" })
    updateAoProfile { profile ->
        val activeId = profile.activeSet().id
        profile.copy(
            sets = profile.sets.map { set ->
                if (set.id == activeId) set.withAnimationAdded(slot, entry) else set
            },
        )
    }
}

internal fun ViewerHost.removeAnimationFromAoImpl(slot: AoSlot, assetId: UUID) = updateAoProfile { profile ->
    val activeId = profile.activeSet().id
    profile.copy(
        sets = profile.sets.map { set ->
            if (set.id == activeId) set.withAnimationRemoved(slot, assetId) else set
        },
    )
}

internal fun ViewerHost.moveAoAnimationImpl(slot: AoSlot, fromIndex: Int, toIndex: Int) = updateAoProfile { profile ->
    val activeId = profile.activeSet().id
    profile.copy(
        sets = profile.sets.map { set ->
            if (set.id == activeId) set.withAnimationMoved(slot, fromIndex, toIndex) else set
        },
    )
}

internal fun ViewerHost.stepAoSlotNowImpl(direction: AoStepDirection) {
    if (session.state.value == ConnectionState.CONNECTED && aoProfile.value.enabled) {
        evaluateAoNowInternal(forceStepDirection = direction)
    }
}

internal fun ViewerHost.selectAoSlotAnimationImpl(slot: AoSlot, assetId: UUID) {
    val selected = synchronized(aoLock) {
        aoController.selectSlotIndex(aoProfile.value.activeSet(), slot, assetId, System.currentTimeMillis())
    }
    if (selected && session.state.value == ConnectionState.CONNECTED && aoProfile.value.enabled) {
        evaluateAoNowInternal(selectSlot = slot, selectAssetId = assetId)
    }
}

internal fun ViewerHost.selectedAoIndexForSlotImpl(slot: AoSlot): Int = synchronized(aoLock) {
    aoController.selectedIndexForSlot(slot)
}

internal suspend fun ViewerHost.importZhaoAoNotecardImpl(
    notecard: InventoryItem,
    targetSetId: String? = null,
): ZhaoAoImportResult {
    val text = session.fetchNotecardText(notecard)
    val parsed = ZhaoAoNotecardParser.parse(text)
    val parentFolderId = notecard.parentId
    if (parentFolderId !in session.inventory.value.loaded) {
        try {
            session.fetchInventoryFolder(parentFolderId)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            // Best-effort sibling folder fetch; fall back to currently loaded inventory.
        }
    }
    val inv = session.inventory.value
    val siblings = inv.items[parentFolderId].orEmpty()
    val allLoaded = inv.items.values.flatten()
    val existingTarget = targetSetId?.let { id -> aoProfile.value.sets.firstOrNull { it.id == id } }
    val resolvedSetName = existingTarget?.name
        ?: notecard.name.trim().ifBlank { "AO Set ${aoProfile.value.sets.size + 1}" }.take(40)
    val resolution = ZhaoAoNotecardParser.resolve(
        parsed = parsed,
        preferredAnimations = siblings,
        fallbackAnimations = allLoaded,
        setName = resolvedSetName,
    )
    if (resolution.importedCount == 0) {
        return resolution
    }
    var resultSetId: String? = null
    updateAoProfile { profile ->
        val target = targetSetId?.let { id -> profile.sets.firstOrNull { it.id == id } }
        if (target != null) {
            var merged: AoSet = target
            for ((slot, entries) in resolution.resolvedSlots) {
                for (entry in entries) {
                    merged = merged.withAnimationAdded(slot, entry)
                }
            }
            resultSetId = merged.id
            profile.copy(
                activeSetId = merged.id,
                sets = profile.sets.map { if (it.id == merged.id) merged else it },
            )
        } else {
            val newSet = AoSet(
                name = resolvedSetName,
                slots = resolution.resolvedSlots,
            )
            resultSetId = newSet.id
            profile.copy(
                activeSetId = newSet.id,
                sets = profile.sets + newSet,
            )
        }
    }
    return resolution.copy(setId = resultSetId, setName = resolvedSetName)
}
