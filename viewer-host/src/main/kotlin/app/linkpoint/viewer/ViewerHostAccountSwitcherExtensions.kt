package app.linkpoint.viewer

import android.provider.Settings
import app.linkpoint.core.audio.MediaFilterRules
import app.linkpoint.core.chat.DefaultAutoReplaceLists
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.SessionActionResult
import app.linkpoint.core.scene.StudioBuildConflictResolution
import app.linkpoint.core.scene.StudioBuildManifestProvenance
import app.linkpoint.core.scene.StudioPlanCodec
import app.linkpoint.core.scene.StudioPlanPreflightBlocker
import app.linkpoint.core.scene.StudioPlanRezCoordinator
import app.linkpoint.core.scene.StudioPlanRezOutcome
import app.linkpoint.core.scene.ViewerSessionStudioPlanAdapter
import app.linkpoint.core.sendInstantMessageResult
import app.linkpoint.core.tools.AoProfile
import app.linkpoint.core.tools.AoRuntimeState
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.viewer.data.OfflineOutboxItem
import app.linkpoint.viewer.data.OfflineOutboxLoadResult
import app.linkpoint.viewer.data.OfflineOutboxPayload
import app.linkpoint.viewer.data.OfflineOutboxResult
import app.linkpoint.viewer.data.OfflineOutboxSyncCoordinator
import app.linkpoint.viewer.data.OfflineOutboxSyncException
import app.linkpoint.viewer.data.OfflineOutboxSyncFailureCode
import app.linkpoint.viewer.data.OfflineOutboxSyncGateway
import app.linkpoint.viewer.data.OfflineOutboxSyncReport
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.StudioBuildSyncGatewayResult
import app.linkpoint.viewer.data.accountNotificationChannelRevisions
import app.linkpoint.viewer.data.clearMfaHash
import app.linkpoint.viewer.data.clearRecentPeople
import app.linkpoint.viewer.data.clearSavedPassword
import app.linkpoint.viewer.data.loadSavedAccounts
import app.linkpoint.viewer.data.mfaHash
import app.linkpoint.viewer.data.removeSavedAccount
import app.linkpoint.viewer.data.savedPassword
import app.linkpoint.viewer.data.savedPasswordCount
import app.linkpoint.viewer.data.tosAccepted
import app.linkpoint.viewer.data.updateSavedAccountIdentity
import app.linkpoint.viewer.data.upsertSavedAccount
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostPluralKey
import app.linkpoint.viewer.host.ViewerHostStringKey
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

// ---- Multi-Account Alt Switcher ------------------------------------------------------------

internal fun ViewerHost.saveAccountProfileImpl(
    grid: Grid,
    residentName: String,
    startLocation: String = "last",
): SavedAccountProfile? {
    val cleanName = residentName.trim()
    if (cleanName.isEmpty()) return null
    val normalizedStart = startLocation.trim().ifBlank { "last" }
    val targetIdentity = SavedAccountProfile(
        gridKey = grid.key,
        gridLabel = grid.label,
        residentName = cleanName,
    ).normalizedIdentity()
    val existing = prefs.loadSavedAccounts()
        .firstOrNull { it.normalizedIdentity() == targetIdentity }
    val profile = SavedAccountProfile(
        gridKey = grid.key,
        gridLabel = grid.label,
        residentName = cleanName,
        startLocation = normalizedStart,
        lastLoginMs = existing?.lastLoginMs ?: 0L,
        accentColorKey = existing?.accentColorKey,
        roleBadge = existing?.roleBadge,
        notificationToneUri = existing?.notificationToneUri,
        useDistinctNotificationGroup = existing?.useDistinctNotificationGroup ?: true,
    )
    savedAccounts.value = prefs.upsertSavedAccount(profile)
    syncAccountNotificationGroupsImpl()
    return profile
}

internal fun buildAccountNotificationGroupSpecs(
    prefs: Prefs,
    profiles: List<SavedAccountProfile> = prefs.loadSavedAccounts(),
): List<AccountNotificationGroupSpec> = profiles.map { profile ->
    val scope = prefs.canonicalAccountScope(profile.gridKey, profile.residentName)
    val badge = profile.sanitizedRoleBadge()
    val displayName = if (badge != null) "${profile.residentName} ($badge)" else profile.residentName
    val storedRevisions = prefs.accountNotificationChannelRevisions(scope)
    val channelRevisions = BackgroundNotificationChannel.ACCOUNT_SCOPED_CHANNELS.associateWith { ch ->
        storedRevisions[ch.channelId] ?: 1
    }
    AccountNotificationGroupSpec(
        accountScope = scope,
        displayName = displayName,
        toneUri = profile.notificationToneUri,
        useDistinctGroup = profile.useDistinctNotificationGroup,
        channelRevisions = channelRevisions,
    )
}

internal fun ViewerHost.syncAccountNotificationGroupsImpl() {
    backgroundNotifications.syncAccountNotificationGroups(
        buildAccountNotificationGroupSpecs(prefs, savedAccounts.value),
    )
}

internal fun ViewerHost.teardownAccountAndGridSideEffects(
    accountScopes: Collection<String> = emptyList(),
    accountIdentities: Collection<String> = emptyList(),
    gridCacheKey: String? = null,
    clearRecentPeople: Boolean = true,
    syncNotificationGroups: Boolean = false,
) {
    val cleanScopes = accountScopes.asSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .toCollection(LinkedHashSet())
    for (accountScope in cleanScopes) {
        if (clearRecentPeople) {
            prefs.clearRecentPeople(accountScope)
        }
        backgroundNotifications.retireAccountNotificationGroup(accountScope)
    }
    val cleanGridCacheKey = gridCacheKey?.trim()?.takeIf { it.isNotEmpty() }
    val cleanIdentities = accountIdentities.asSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .toCollection(LinkedHashSet())
    if (cleanGridCacheKey != null || cleanIdentities.isNotEmpty()) {
        companionAlertFilterPolicy.invalidateGrid(
            gridScope = cleanGridCacheKey,
            accountIdentities = cleanIdentities,
        )
    }
    if (syncNotificationGroups) {
        syncAccountNotificationGroupsImpl()
    }
}

internal fun ViewerHost.updateSavedAccountIdentityImpl(
    profile: SavedAccountProfile,
    accentColorKey: String? = profile.accentColorKey,
    roleBadge: String? = profile.roleBadge,
    notificationToneUri: String? = profile.notificationToneUri,
    useDistinctNotificationGroup: Boolean = profile.useDistinctNotificationGroup,
) {
    val targetIdentity = profile.normalizedIdentity()
    val previous = savedAccounts.value.firstOrNull { it.normalizedIdentity() == targetIdentity } ?: profile
    val normalizedTone = normalizeNotificationToneUri(
        toneUri = notificationToneUri,
        systemDefaultUri = Settings.System.DEFAULT_NOTIFICATION_URI?.toString(),
    )
    val updatedList = prefs.updateSavedAccountIdentity(
        gridKey = profile.gridKey,
        residentName = profile.residentName,
        accentColorKey = accentColorKey,
        roleBadge = roleBadge,
        notificationToneUri = normalizedTone,
        useDistinctNotificationGroup = useDistinctNotificationGroup,
    )
    savedAccounts.value = updatedList
    val updatedProfile = updatedList.firstOrNull { it.normalizedIdentity() == targetIdentity } ?: return
    val accountScope = prefs.canonicalAccountScope(updatedProfile.gridKey, updatedProfile.residentName)
    val badge = updatedProfile.sanitizedRoleBadge()
    val displayName = if (badge != null) "${updatedProfile.residentName} ($badge)" else updatedProfile.residentName
    val toneChanged = previous.notificationToneUri != updatedProfile.notificationToneUri
    toneRequestCoordinator.enqueueAccountIdentityToneSync(
        accountScope = accountScope,
        updatedProfile = updatedProfile,
        displayName = displayName,
        previousToneUri = previous.notificationToneUri,
        toneChanged = toneChanged,
    )
}

internal fun ViewerHost.removeSavedAccountImpl(profile: SavedAccountProfile, alsoClearPassword: Boolean = true) {
    val companionScope = profile.normalizedIdentity()
    if (companionSessionManager.isMonitoring(companionScope)) {
        val _ = scope.launch { companionSessionManager.disconnectCompanion(companionScope) }
    }
    if (alsoClearPassword) {
        prefs.clearSavedPassword(profile.gridKey, profile.residentName)
        savedPasswordCount.value = prefs.savedPasswordCount()
    }
    prefs.clearMfaHash(profile.gridKey, profile.residentName)
    val removedScope = prefs.canonicalAccountScope(profile.gridKey, profile.residentName)
    val cleanGrid = profile.gridKey.trim()
    val cleanName = profile.residentName.trim()
    val legacyAccountKey = if (cleanGrid.isNotEmpty() && cleanName.isNotEmpty()) {
        "${cleanGrid}_$cleanName"
    } else {
        null
    }
    cancelPendingLookbookWritesForAccount(removedScope)
    val _ = snapshotJournalStore.clearAccount(removedScope)
    val _ = virtualTourStore.clearAccount(removedScope)
    val _ = explorationPassportStore.clearAccount(removedScope)
    val _ = imInboxTriage.clearAccount(removedScope)
    val _ = spatialPinStore.clearAccount(removedScope)
    val _ = incidentEvidenceLockerStore.clearAccount(removedScope)
    val _ = scriptDialogShortcutsStore.clearAccount(removedScope)
    val _ = gestureSoundboardStore.clearAccount(removedScope)
    val _ = trackJournalStore.clearAccount(removedScope)
    parcelAudio.clearInMemoryTrackJournalIfAccountMatches(removedScope)
    val _ = offlineOutboxStore.clearAccount(removedScope)
    lindenLedger.evictAccountInMemory(removedScope)
    merchantReplyTemplates.clearAccount(removedScope)
    imInboxTriage.evictAccountInMemory(removedScope)
    performanceDeckController.clearAccount(removedScope)
    val evictedWatchdogLeases = landWatchdog.evictAccountInMemory(removedScope)
    notecardDraftStore.clearAccount(removedScope)
    scriptRevisionStore.clearAccount(removedScope)
    hopItineraryController.evictAccountInMemory(removedScope)
    regionTrackerController.evictAccountInMemory(removedScope)
    groupTitleRegionCoordinator.evictAccountInMemory(removedScope)
    hypergridPassportController.evictAccountInMemory(removedScope)
    shoppingWishlistController.evictAccountInMemory(removedScope)
    inventoryOrganizationController.evictAccountInMemory(removedScope)
    studioBuildSyncManifestStore.clearAccount(removedScope)
    cancelPendingInventorySnapshotWritesForAccount(removedScope)
    cancelPendingGroupNoticeDigestWritesForAccount(removedScope)
    val _ = groupNoticeDigestCacheStore.clearAccount(removedScope)
    clearInMemoryGroupNoticeDigestIfAccountMatches(removedScope)
    cancelScheduledGroupNoticesForAccount(removedScope)
    val _ = groupNoticeComposerStore.clearAccount(removedScope)
    scheduleAppSearchClearAccount(removedScope)
    savedAccounts.value = prefs.removeSavedAccount(profile.gridKey, profile.residentName)
    val survivingScopes = savedAccounts.value.mapTo(LinkedHashSet()) { surviving ->
        prefs.canonicalAccountScope(surviving.gridKey, surviving.residentName)
    }
    teardownAccountAndGridSideEffects(
        accountScopes = if (removedScope in survivingScopes) emptyList() else listOf(removedScope),
        accountIdentities = listOf(profile.normalizedIdentity()),
        gridCacheKey = null,
        clearRecentPeople = true,
        syncNotificationGroups = false,
    )
    cachedFavoritesRevision.value += 1L
    val cleanupJob = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
        gridCacheMutex.withLock {
            val _ = advanceCacheTopologyEpoch()
            cancelPendingLookbookWritesForAccount(removedScope)
            val _ = outfitLookbookStore.clearAccount(removedScope)
            cancelPendingInventorySnapshotWritesForAccount(removedScope)
            offlineInventorySnapshotStore.clearAccount(removedScope)
            val _ = imInboxTriage.clearAccount(removedScope)
        }
        lindenLedger.clearAccountAndAwait(removedScope)
        landWatchdog.clearAccountAndAwait(removedScope, preEvictedLeases = evictedWatchdogLeases)
        hopItineraryController.clearAccountAndAwait(removedScope)
        regionTrackerController.clearAccountAndAwait(removedScope)
        groupTitleRegionCoordinator.clearAccountAndAwait(removedScope)
        hypergridPassportController.clearAccountAndAwait(removedScope)
        shoppingWishlistController.clearAccountAndAwait(removedScope)
        inventoryOrganizationController.clearAccountAndAwait(removedScope)
        chatLogStore.clear(removedScope, legacyAccountKey)
        refreshOutfitLookbookState()
        val _ = runCatching { publishCacheOverview(caches.overview()) }
    }
    lastAccountCleanupJob = cleanupJob
    trackGridCacheJob(cleanupJob)
    val _ = cleanupJob.start()
    if (removedScope == activeAccountKey()) {
        clearConnectedOutboxUiState()
        vipFriendIds.value = emptySet()
        session.setVipFriendIds(emptySet())
        session.setUserProtectedFolderIds(emptySet())
        contactSetState.value = ContactSetState.EMPTY
        avatarMarkColors.value = emptyMap()
        clearInMemoryRecentPeopleForPurgedStorage()
        aoProfile.value = AoProfile()
        synchronized(aoLock) {
            aoController.reset()
            aoRuntime.value = AoRuntimeState()
        }
        danceDeckController.reset()
        assetBlacklistStore.loadPermanent(
            entries = emptyList(),
            clearTemporary = false,
            selfAvatarId = session.selfId,
        )
        mediaDomainFilterStore.loadPermanent(
            rules = MediaFilterRules.EMPTY,
            clearSession = false,
        )
        roleplayController.resetSessionState()
        keywordAlertConfig.value = KeywordAlertConfig()
        companionAlertFilterPolicy.invalidateKeywordMatcher()
        chatAutoReplaceEnabled.value = false
        chatAutoReplaceLists.value = DefaultAutoReplaceLists.defaults()
    }
}

internal fun ViewerHost.clearConnectedOutboxUiStateImpl() {
    outboxLoadJob?.cancel()
    outboxLoadJob = null
    outboxSyncJob?.cancel()
    outboxSyncJob = null
    pendingOutboxItems.value = emptyList()
    outboxReviewBannerVisible.value = false
    outboxReviewSheetOpen.value = false
    outboxSyncing.value = false
    outboxSyncNotice.value = null
}

internal fun ViewerHost.loadPendingOutboxOnConnectImpl(accountScope: String) {
    outboxLoadJob?.cancel()
    outboxLoadJob = scope.launch(Dispatchers.IO) {
        val loaded = when (val result = offlineOutboxStore.recoverInterruptedSyncingItems(accountScope)) {
            is OfflineOutboxLoadResult.Ok -> result.items
            OfflineOutboxLoadResult.EncryptionUnavailable -> emptyList()
        }
        if (session.state.value != ConnectionState.CONNECTED || activeAccountKey() != accountScope) {
            return@launch
        }
        pendingOutboxItems.value = loaded
        outboxReviewBannerVisible.value = loaded.isNotEmpty()
        if (loaded.isEmpty()) {
            outboxReviewSheetOpen.value = false
        }
    }
}

internal fun ViewerHost.openOutboxReviewSheetImpl() {
    outboxSyncNotice.value = null
    outboxReviewSheetOpen.value = true
}

internal fun ViewerHost.dismissOutboxReviewBannerImpl() {
    outboxReviewBannerVisible.value = false
}

internal fun ViewerHost.dismissOutboxReviewSheetImpl() {
    outboxReviewSheetOpen.value = false
}

internal fun ViewerHost.discardPendingOutboxItemImpl(itemId: String) {
    val accountScope = activeAccountKey()
    scope.launch(Dispatchers.IO) {
        val _ = offlineOutboxStore.removeItem(accountScope, itemId)
        val remaining = offlineOutboxStore.loadItems(accountScope)
        if (activeAccountKey() == accountScope) {
            pendingOutboxItems.value = remaining
            if (remaining.isEmpty()) {
                outboxReviewBannerVisible.value = false
                outboxReviewSheetOpen.value = false
            }
        }
    }
}

internal fun ViewerHost.updatePendingOutboxImReplyImpl(itemId: String, newBody: String): OfflineOutboxResult<OfflineOutboxItem> {
    val accountScope = activeAccountKey()
    val result = offlineOutboxStore.updateImReply(accountScope, itemId, newBody)
    if (result is OfflineOutboxResult.Ok) {
        pendingOutboxItems.value = offlineOutboxStore.loadItems(accountScope)
    }
    return result
}

internal fun ViewerHost.updatePendingOutboxNotecardImpl(
    itemId: String,
    title: String,
    description: String,
    bodyText: String,
): OfflineOutboxResult<OfflineOutboxItem> {
    val accountScope = activeAccountKey()
    val result = offlineOutboxStore.updateNotecardDraft(accountScope, itemId, title, description, bodyText)
    if (result is OfflineOutboxResult.Ok) {
        pendingOutboxItems.value = offlineOutboxStore.loadItems(accountScope)
    }
    return result
}

internal fun ViewerHost.updatePendingOutboxOutfitModeImpl(itemId: String, replace: Boolean): OfflineOutboxResult<OfflineOutboxItem> {
    val accountScope = activeAccountKey()
    val result = offlineOutboxStore.updateOutfitEquipMode(accountScope, itemId, replace)
    if (result is OfflineOutboxResult.Ok) {
        pendingOutboxItems.value = offlineOutboxStore.loadItems(accountScope)
    }
    return result
}

internal fun ViewerHost.queueOfflineStudioBuildSyncImpl(
    projectId: String,
    projectName: String,
    pfsFilePath: String,
    targetRegionName: String? = null,
    targetRegionHandle: Long? = null,
    targetParcelName: String? = null,
    uploadBundledAssets: Boolean = true,
    approvedUploadFeeLinden: Int? = null,
    conflictResolution: StudioBuildConflictResolution = StudioBuildConflictResolution.PAUSE_ON_CONFLICT,
    manifestProvenanceToken: String? = null,
    allowInPlaceUpdates: Boolean = false,
    replaceExistingItemId: String? = null,
): OfflineOutboxResult<OfflineOutboxItem> {
    val accountScope = activeAccountKey()
    val result = offlineOutboxStore.enqueueStudioBuildSync(
        accountScope = accountScope,
        projectId = projectId,
        projectName = projectName,
        pfsFilePath = pfsFilePath,
        targetRegionName = targetRegionName,
        targetRegionHandle = targetRegionHandle,
        targetParcelName = targetParcelName,
        uploadBundledAssets = uploadBundledAssets,
        approvedUploadFeeLinden = approvedUploadFeeLinden,
        conflictResolution = conflictResolution,
        manifestProvenanceToken = manifestProvenanceToken,
        allowInPlaceUpdates = allowInPlaceUpdates,
        replaceExistingItemId = replaceExistingItemId,
    )
    if (result is OfflineOutboxResult.Ok) {
        pendingOutboxItems.value = offlineOutboxStore.loadItems(accountScope)
    }
    return result
}

internal fun ViewerHost.queueOfflineStudioBuildSyncImpl(
    projectId: String,
    projectName: String,
    enqueueId: String = UUID.randomUUID().toString(),
    targetRegionName: String? = null,
    targetRegionHandle: Long? = null,
    targetParcelName: String? = null,
    uploadBundledAssets: Boolean = true,
    approvedUploadFeeLinden: Int? = null,
    conflictResolution: StudioBuildConflictResolution = StudioBuildConflictResolution.PAUSE_ON_CONFLICT,
    manifestProvenanceToken: String? = null,
    allowInPlaceUpdates: Boolean = false,
    replaceExistingItemId: String? = null,
    writeArchive: (FileOutputStream) -> Unit,
): OfflineOutboxResult<OfflineOutboxItem> {
    val accountScope = activeAccountKey()
    val result = offlineOutboxStore.stageAndEnqueueStudioBuild(
        accountScope = accountScope,
        projectId = projectId,
        projectName = projectName,
        enqueueId = enqueueId,
        targetRegionName = targetRegionName,
        targetRegionHandle = targetRegionHandle,
        targetParcelName = targetParcelName,
        uploadBundledAssets = uploadBundledAssets,
        approvedUploadFeeLinden = approvedUploadFeeLinden,
        conflictResolution = conflictResolution,
        manifestProvenanceToken = manifestProvenanceToken,
        allowInPlaceUpdates = allowInPlaceUpdates,
        replaceExistingItemId = replaceExistingItemId,
        writeArchive = writeArchive,
    )
    if (result is OfflineOutboxResult.Ok) {
        pendingOutboxItems.value = offlineOutboxStore.loadItems(accountScope)
    }
    return result
}

internal fun ViewerHost.updatePendingOutboxStudioBuildImpl(
    itemId: String,
    uploadBundledAssets: Boolean,
    approvedUploadFeeLinden: Int?,
    conflictResolution: StudioBuildConflictResolution,
    targetRegionName: String? = null,
    updateTargetRegion: Boolean = false,
    allowInPlaceUpdates: Boolean? = null,
): OfflineOutboxResult<OfflineOutboxItem> {
    val accountScope = activeAccountKey()
    val result = if (updateTargetRegion) {
        offlineOutboxStore.updateStudioBuildSync(
            accountScope = accountScope,
            itemId = itemId,
            uploadBundledAssets = uploadBundledAssets,
            approvedUploadFeeLinden = approvedUploadFeeLinden,
            conflictResolution = conflictResolution,
            targetRegionName = targetRegionName,
            allowInPlaceUpdates = allowInPlaceUpdates,
        )
    } else {
        offlineOutboxStore.updateStudioBuildSync(
            accountScope = accountScope,
            itemId = itemId,
            uploadBundledAssets = uploadBundledAssets,
            approvedUploadFeeLinden = approvedUploadFeeLinden,
            conflictResolution = conflictResolution,
            allowInPlaceUpdates = allowInPlaceUpdates,
        )
    }
    if (result is OfflineOutboxResult.Ok) {
        pendingOutboxItems.value = offlineOutboxStore.loadItems(accountScope)
    }
    return result
}

internal fun ViewerHost.syncApprovedOutboxItemsImpl(
    approvedIds: Set<String>,
    onComplete: ((OfflineOutboxSyncReport) -> Unit)? = null,
) {
    if (outboxSyncing.value || approvedIds.isEmpty()) return
    val accountScope = activeAccountKey()
    val gateway = offlineOutboxGatewayOverride ?: createLiveOutboxSyncGateway()
    if (!gateway.isConnected()) return
    outboxSyncJob?.cancel()
    outboxSyncJob = scope.launch(Dispatchers.IO) {
        outboxSyncing.value = true
        outboxSyncNotice.value = null
        try {
            val coordinator = OfflineOutboxSyncCoordinator(
                store = offlineOutboxStore,
                gateway = gateway,
            )
            val report = coordinator.syncApproved(
                accountScope = accountScope,
                approvedIds = approvedIds,
                onProgress = { remaining ->
                    if (activeAccountKey() == accountScope) {
                        pendingOutboxItems.value = remaining
                    }
                },
            )
            val remaining = offlineOutboxStore.loadItems(accountScope)
            if (activeAccountKey() == accountScope) {
                pendingOutboxItems.value = remaining
                if (remaining.isEmpty()) {
                    outboxReviewBannerVisible.value = false
                    outboxReviewSheetOpen.value = false
                }
                val localizedApp = LocalizedContextProvider.wrap(app)
                outboxSyncNotice.value = when {
                    report.failedCount > 0 && report.succeededCount > 0 -> {
                        val syncedPart = localizedApp.resources.getQuantityString(
                            ViewerHostBridge.pluralRes(ViewerHostPluralKey.OFFLINE_OUTBOX_SYNC_NOTICE_PARTIAL_SYNCED),
                            report.succeededCount,
                            report.succeededCount,
                        )
                        val failedPart = localizedApp.resources.getQuantityString(
                            ViewerHostBridge.pluralRes(ViewerHostPluralKey.OFFLINE_OUTBOX_SYNC_NOTICE_PARTIAL_FAILED),
                            report.failedCount,
                            report.failedCount,
                        )
                        localizedApp.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.OFFLINE_OUTBOX_SYNC_NOTICE_PARTIAL), syncedPart, failedPart)
                    }

                    report.failedCount > 0 -> localizedApp.resources.getQuantityString(
                        ViewerHostBridge.pluralRes(ViewerHostPluralKey.OFFLINE_OUTBOX_SYNC_NOTICE_FAILED),
                        report.failedCount,
                        report.failedCount,
                    )

                    report.succeededCount > 0 -> localizedApp.resources.getQuantityString(
                        ViewerHostBridge.pluralRes(ViewerHostPluralKey.OFFLINE_OUTBOX_SYNC_NOTICE_SUCCEEDED),
                        report.succeededCount,
                        report.succeededCount,
                    )

                    else -> null
                }
            }
            onComplete?.invoke(report)
        } finally {
            outboxSyncing.value = false
        }
    }
}

internal fun ViewerHost.createLiveOutboxSyncGateway(): OfflineOutboxSyncGateway = object : OfflineOutboxSyncGateway {
    override fun isConnected(): Boolean = session.state.value == ConnectionState.CONNECTED

    override fun currentAccountScope(): String = activeAccountKey()

    override suspend fun sendInstantMessage(
        peerId: UUID,
        messageBody: String,
        peerDisplayName: String,
    ): SessionActionResult = session.sendInstantMessageResult(
        toId = peerId,
        text = messageBody,
        peerName = peerDisplayName,
    )

    override suspend fun createNotecard(title: String, description: String, bodyText: String) {
        val inv = session.inventory.value
        val folderId = inv.personalSystemFolderId(7)
            ?: inv.rootId
            ?: throw OfflineOutboxSyncException(OfflineOutboxSyncFailureCode.INVENTORY_NOT_READY)
        val _ = session.createNotecardAsync(
            folderId = folderId,
            name = title,
            bodyText = bodyText,
            description = description,
        )
    }

    override suspend fun wearOutfitFolder(folderId: UUID, replace: Boolean): OutfitActionResult = session.wearOutfitFolderResult(folderId = folderId, replace = replace)

    override suspend fun syncStudioBuild(
        payload: OfflineOutboxPayload.DeferredStudioBuildSync,
    ): StudioBuildSyncGatewayResult {
        if (!isConnected()) {
            return StudioBuildSyncGatewayResult.Failed(OfflineOutboxSyncFailureCode.NOT_CONNECTED)
        }
        val pfsFile = File(payload.pfsFilePath)
        if (!pfsFile.isFile) {
            return StudioBuildSyncGatewayResult.Failed(OfflineOutboxSyncFailureCode.BUILD_FILE_UNAVAILABLE)
        }
        val parsedProject = runCatching {
            pfsFile.inputStream().use { stream ->
                StudioPlanCodec.readProject(stream, prefs.deviceTierDefaults.pfsReadLimits)
            }
        }.getOrElse {
            return StudioBuildSyncGatewayResult.Failed(OfflineOutboxSyncFailureCode.BUILD_FILE_UNAVAILABLE)
        }
        val project = if (payload.projectId.isNotBlank() && parsedProject.manifest.projectId != payload.projectId) {
            parsedProject.copy(manifest = parsedProject.manifest.copy(projectId = payload.projectId))
        } else {
            parsedProject
        }
        val currentRegion = session.region.value
        val targetMismatch = validateStudioBuildSyncTarget(
            payload = payload,
            currentRegionHandle = currentRegion?.handle,
            currentRegionName = currentRegion?.name,
            currentParcelName = session.parcel.value?.name,
        )
        if (targetMismatch != null) {
            return StudioBuildSyncGatewayResult.Failed(targetMismatch)
        }
        val coordinator = StudioPlanRezCoordinator(
            session = ViewerSessionStudioPlanAdapter(session = session, materialFetcher = materials),
            manifestStore = studioBuildSyncManifestStore,
            accountScope = activeAccountKey(),
            assetBatchConcurrency = prefs.deviceTierDefaults.assetBatchConcurrency,
        )
        val manifestProvenance = payload.manifestProvenanceToken
            ?.takeIf { it.isNotBlank() }
            ?.let { StudioBuildManifestProvenance.VerifiedToken(it) }
            ?: StudioBuildManifestProvenance.UntrustedExternal
        val preflight = coordinator.evaluatePreflight(project, provenance = manifestProvenance)
        if (!preflight.canRez) {
            return StudioBuildSyncGatewayResult.Failed(
                code = mapStudioPlanPreflightBlockersToFailureCode(preflight.blockers),
            )
        }
        val quoteSummary = if (payload.uploadBundledAssets) {
            val quote = coordinator.quoteAssetUploads(project, provenance = manifestProvenance)
            val approvedCap = payload.approvedUploadFeeLinden
            if (quote.totalUploadPrice > 0 && (approvedCap == null || quote.totalUploadPrice > approvedCap)) {
                return StudioBuildSyncGatewayResult.Failed(
                    code = OfflineOutboxSyncFailureCode.BUILD_UPLOAD_FEE_APPROVAL_REQUIRED,
                    quotedUploadFeeLinden = quote.totalUploadPrice,
                )
            }
            quote
        } else {
            null
        }
        return mapStudioPlanRezOutcomeToGatewayResult(
            coordinator.rezOrReconcileProject(
                project = project,
                uploadBundledAssets = payload.uploadBundledAssets,
                prequotedTextureUploads = quoteSummary?.quotesByLocalId.orEmpty(),
                prequotedMaterialUploads = quoteSummary?.materialQuotesByLocalId.orEmpty(),
                approvedUploadFeeLinden = payload.approvedUploadFeeLinden,
                conflictResolution = payload.conflictResolution,
                manifestProvenance = manifestProvenance,
                approveInPlaceUpdates = payload.allowInPlaceUpdates,
            ),
        )
    }
}

internal fun mapStudioPlanPreflightBlockersToFailureCode(
    blockers: List<StudioPlanPreflightBlocker>,
): OfflineOutboxSyncFailureCode = when {
    blockers.any { it is StudioPlanPreflightBlocker.LinksetLimitExceeded } ->
        OfflineOutboxSyncFailureCode.BUILD_LINKSET_LIMIT_EXCEEDED

    blockers.any { it is StudioPlanPreflightBlocker.LinksetDistanceExceeded } ->
        OfflineOutboxSyncFailureCode.BUILD_LINKSET_DISTANCE_EXCEEDED

    else -> OfflineOutboxSyncFailureCode.BUILD_PREFLIGHT_BLOCKED
}

internal fun mapStudioPlanRezOutcomeToGatewayResult(
    outcome: StudioPlanRezOutcome,
): StudioBuildSyncGatewayResult {
    val persistedProjectId = outcome.persistedManifest?.projectId?.trim()?.takeIf { it.isNotEmpty() }
    val persistedToken = outcome.persistedManifest?.provenanceToken?.trim()?.takeIf { it.isNotEmpty() }
    return when (outcome) {
        is StudioPlanRezOutcome.Completed ->
            if (outcome.hasLinksetWarnings) {
                StudioBuildSyncGatewayResult.Failed(
                    code = OfflineOutboxSyncFailureCode.BUILD_LINKSET_WARNINGS,
                    persistedProjectId = persistedProjectId,
                    persistedManifestProvenanceToken = persistedToken,
                )
            } else {
                StudioBuildSyncGatewayResult.Completed
            }

        is StudioPlanRezOutcome.Blocked -> {
            val feeBlocker = outcome.preflight.blockers
                .filterIsInstance<StudioPlanPreflightBlocker.UploadFeeApprovalRequired>()
                .firstOrNull()
            val inPlaceBlocker = outcome.preflight.blockers
                .filterIsInstance<StudioPlanPreflightBlocker.InPlaceUpdateApprovalRequired>()
                .firstOrNull()
            when {
                feeBlocker != null -> StudioBuildSyncGatewayResult.Failed(
                    code = OfflineOutboxSyncFailureCode.BUILD_UPLOAD_FEE_APPROVAL_REQUIRED,
                    quotedUploadFeeLinden = feeBlocker.quotedUploadFeeLinden,
                    persistedProjectId = persistedProjectId,
                    persistedManifestProvenanceToken = persistedToken,
                )

                inPlaceBlocker != null -> StudioBuildSyncGatewayResult.Failed(
                    code = OfflineOutboxSyncFailureCode.BUILD_IN_PLACE_UPDATE_APPROVAL_REQUIRED,
                    persistedProjectId = persistedProjectId,
                    persistedManifestProvenanceToken = persistedToken,
                )

                else -> StudioBuildSyncGatewayResult.Failed(
                    code = mapStudioPlanPreflightBlockersToFailureCode(outcome.preflight.blockers),
                    persistedProjectId = persistedProjectId,
                    persistedManifestProvenanceToken = persistedToken,
                )
            }
        }

        is StudioPlanRezOutcome.ConflictDetected ->
            StudioBuildSyncGatewayResult.Failed(
                code = OfflineOutboxSyncFailureCode.BUILD_CONFLICT_DETECTED,
                persistedProjectId = persistedProjectId,
                persistedManifestProvenanceToken = persistedToken,
            )

        is StudioPlanRezOutcome.Interrupted,
        is StudioPlanRezOutcome.Cancelled,
        -> StudioBuildSyncGatewayResult.Failed(
            code = OfflineOutboxSyncFailureCode.BUILD_SYNC_INTERRUPTED,
            persistedProjectId = persistedProjectId,
            persistedManifestProvenanceToken = persistedToken,
        )

        is StudioPlanRezOutcome.Failed ->
            StudioBuildSyncGatewayResult.Failed(
                code = OfflineOutboxSyncFailureCode.SYNC_FAILED,
                persistedProjectId = persistedProjectId,
                persistedManifestProvenanceToken = persistedToken,
            )
    }
}

internal fun ViewerHost.openAltMonitorSheetImpl(accountScope: String? = null) {
    val active = companionSessionManager.companionAlts.value
    val targetScope = accountScope?.takeIf { key -> active.any { it.accountScope == key } }
        ?: selectedCompanionAccountScope.value?.takeIf { key -> active.any { it.accountScope == key } }
        ?: active.firstOrNull()?.accountScope
    selectedCompanionAccountScope.value = targetScope
    if (targetScope != null) {
        companionSessionManager.markAltRead(targetScope)
        backgroundNotifications.clearCompanionNotifications(targetScope)
    }
    altMonitorSheetOpen.value = true
}

internal fun ViewerHost.closeAltMonitorSheetImpl() {
    altMonitorSheetOpen.value = false
}

internal fun ViewerHost.selectCompanionAltImpl(accountScope: String) {
    selectedCompanionAccountScope.value = accountScope
    companionSessionManager.markAltRead(accountScope)
    backgroundNotifications.clearCompanionNotifications(accountScope)
}

internal fun ViewerHost.startCompanionAccountImpl(profile: SavedAccountProfile): CompanionStartResult {
    val targetGrid = Grid.byKey(profile.gridKey, customGrids.value)
    val pwd = prefs.savedPassword(profile.gridKey, profile.residentName)
    val mfaHash = prefs.mfaHash(profile.gridKey, profile.residentName)
    val result = companionSessionManager.startCompanion(
        profile = profile,
        grid = targetGrid,
        password = pwd,
        mfaHash = mfaHash,
        tosAccepted = prefs.tosAccepted(targetGrid.key),
    )
    when (result) {
        is CompanionStartResult.Started -> {
            selectedCompanionAccountScope.value = result.accountScope
            altMonitorSheetOpen.value = true
            connectivityObserver?.start()
            syncForegroundService()
        }

        is CompanionStartResult.AlreadyActive -> {
            selectedCompanionAccountScope.value = result.accountScope
            altMonitorSheetOpen.value = true
            connectivityObserver?.start()
            syncForegroundService()
        }

        is CompanionStartResult.LimitReached,
        CompanionStartResult.MissingSavedPassword,
        CompanionStartResult.TermsNotAccepted,
        CompanionStartResult.MatchesPrimaryAccount,
        -> Unit
    }
    return result
}

internal fun ViewerHost.reconnectCompanionAccountImpl(profile: SavedAccountProfile): CompanionStartResult {
    val targetGrid = Grid.byKey(profile.gridKey, customGrids.value)
    val pwd = prefs.savedPassword(profile.gridKey, profile.residentName)
    val mfaHash = prefs.mfaHash(profile.gridKey, profile.residentName)
    val result = companionSessionManager.reconnectCompanion(
        profile = profile,
        grid = targetGrid,
        password = pwd,
        mfaHash = mfaHash,
        tosAccepted = prefs.tosAccepted(targetGrid.key),
    )
    when (result) {
        is CompanionStartResult.Started -> {
            selectedCompanionAccountScope.value = result.accountScope
            connectivityObserver?.start()
            syncForegroundService()
        }

        is CompanionStartResult.AlreadyActive -> {
            selectedCompanionAccountScope.value = result.accountScope
            connectivityObserver?.start()
            syncForegroundService()
        }

        is CompanionStartResult.LimitReached,
        CompanionStartResult.MissingSavedPassword,
        CompanionStartResult.TermsNotAccepted,
        CompanionStartResult.MatchesPrimaryAccount,
        -> Unit
    }
    return result
}

internal fun ViewerHost.disconnectCompanionAccountImpl(accountScope: String) {
    val _ = scope.launch {
        companionSessionManager.disconnectCompanion(accountScope)
        if (companionSessionManager.companionAlts.value.isEmpty()) {
            altMonitorSheetOpen.value = false
        }
    }
}

internal fun ViewerHost.promoteCompanionToPrimaryImpl(
    profile: SavedAccountProfile,
    biometricVerified: Boolean = false,
) {
    altMonitorSheetOpen.value = false
    val accountScope = profile.normalizedIdentity()
    val _ = scope.launch {
        companionSessionManager.disconnectCompanion(accountScope)
        switchToSavedAccount(profile, biometricVerified = biometricVerified)
    }
}

internal fun ViewerHost.selectCompanionReplyTargetImpl(
    accountScope: String,
    peerId: UUID,
    peerName: String,
) {
    companionSessionManager.selectReplyTarget(accountScope, peerId, peerName)
}

internal fun ViewerHost.sendCompanionInstantMessageImpl(
    accountScope: String,
    peerId: UUID,
    text: String,
    peerName: String? = null,
): Boolean = companionSessionManager.sendInstantMessage(
    accountScope = accountScope,
    peerId = peerId,
    text = text,
    peerName = peerName,
)

internal fun ViewerHost.switchToSavedAccountImpl(
    profile: SavedAccountProfile,
    biometricVerified: Boolean = false,
) {
    val previousScope = activeAccountKey()
    val targetScope = prefs.canonicalAccountScope(profile.gridKey, profile.residentName)
    if (previousScope != targetScope) {
        scheduleAppSearchClearAccount(previousScope)
    }
    userWantsConnected = false
    retainedGrid = null
    retainedSecret = ""
    retainedRemember = false
    autoReconnectController.cancel()
    loginJob?.cancel()
    loginJob = null
    loginUi.value = LoginUi.Idle
    val _ = worldTransitionEpoch.incrementAndGet()
    if (worldSession.value != null) {
        worldSession.value?.leave()
        worldSession.value = null
        activeWorldGrid = null
    }
    clearSessionTransientStateBridge(userInitiated = true)
    ViewerHostBridge.clearScheduledGroupNoticeSession()
    invalidateSessionPersistenceScope()
    if (session.state.value == ConnectionState.DISCONNECTED) {
        retainedGrid = null
        prefs.rememberedName = profile.residentName
        prefs.startLocation = profile.startLocation
        prefs.remember = true
        prefs.gridKey = profile.gridKey
        reloadAccountScopedPreferencesFromStore()
        val allowSavedPasswordRelease = !biometricSavedAccountUnlockEnabled.value || biometricVerified
        val pwd = if (allowSavedPasswordRelease) {
            prefs.savedPassword(profile.gridKey, profile.residentName)
        } else {
            ""
        }
        val targetGrid = Grid.byKey(profile.gridKey, customGrids.value)
        if (pwd.isNotEmpty() && prefs.tosAccepted(targetGrid.key)) {
            val _ = syncActiveGridStateInMemory()
            login(
                grid = targetGrid,
                name = profile.residentName,
                password = pwd,
                remember = true,
                start = profile.startLocation,
                mfaToken = "",
                savePassword = true,
                tosAccepted = true,
            )
        } else {
            selectActiveGrid(profile.gridKey)
        }
        return
    }
    // Reflect the target grid immediately, even while the old session is
    // still logging out in the coroutine below; otherwise activeGrid
    // keeps resolving to the previous prefs.gridKey until activateGrid.
    prefs.gridKey = profile.gridKey
    val _ = syncActiveGridStateInMemory()
    scope.launch {
        session.logout()
        stopSessionForegroundService()
        repeat(40) {
            if (session.state.value == ConnectionState.DISCONNECTED) return@repeat
            delay(100L)
        }
        retainedGrid = null
        prefs.gridKey = profile.gridKey
        prefs.rememberedName = profile.residentName
        prefs.startLocation = profile.startLocation
        prefs.remember = true
        reloadAccountScopedPreferencesFromStore()
        val allowSavedPasswordRelease = !biometricSavedAccountUnlockEnabled.value || biometricVerified
        val pwd = if (allowSavedPasswordRelease) {
            prefs.savedPassword(profile.gridKey, profile.residentName)
        } else {
            ""
        }
        val targetGrid = Grid.byKey(profile.gridKey, customGrids.value)
        if (pwd.isNotEmpty() && prefs.tosAccepted(targetGrid.key)) {
            val _ = syncActiveGridStateInMemory()
            login(
                grid = targetGrid,
                name = profile.residentName,
                password = pwd,
                remember = true,
                start = profile.startLocation,
                mfaToken = "",
                savePassword = true,
                tosAccepted = true,
            )
        } else {
            activateGrid(profile.gridKey)
        }
    }
}
