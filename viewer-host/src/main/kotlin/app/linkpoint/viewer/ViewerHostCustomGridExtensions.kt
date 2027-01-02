package app.linkpoint.viewer

import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.DestinationKind
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.GridHealthProbeCache
import app.linkpoint.core.login.GridHealthProbeResult
import app.linkpoint.core.login.GridInfoClient
import app.linkpoint.core.login.GridLiveInfo
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.ProbedGridInfo
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.viewer.data.ExplorationPassportStore
import app.linkpoint.viewer.data.GroupNoticeComposerStore
import app.linkpoint.viewer.data.GroupNoticeDigestCacheStore
import app.linkpoint.viewer.data.GroupTitleRegionRuleStore
import app.linkpoint.viewer.data.HopItineraryStore
import app.linkpoint.viewer.data.HypergridPassportStore
import app.linkpoint.viewer.data.ImInboxTriageStore
import app.linkpoint.viewer.data.InventorySmartCollectionStore
import app.linkpoint.viewer.data.MerchantReplyTemplateStore
import app.linkpoint.viewer.data.OfflineInventorySnapshotStore
import app.linkpoint.viewer.data.OutfitLookbookStore
import app.linkpoint.viewer.data.PerformanceDeckStore
import app.linkpoint.viewer.data.RegionTrackerStore
import app.linkpoint.viewer.data.ShoppingWishlistStore
import app.linkpoint.viewer.data.TrackJournalStore
import app.linkpoint.viewer.data.addCustomGrid
import app.linkpoint.viewer.data.addPendingGridStoragePurge
import app.linkpoint.viewer.data.loadCustomGrids
import app.linkpoint.viewer.data.loadSavedAccounts
import app.linkpoint.viewer.data.purgeGridScopedPrefsAndBlobs
import app.linkpoint.viewer.data.removeCustomGrid
import app.linkpoint.viewer.data.savedPasswordCount
import app.linkpoint.viewer.data.updateCustomGrid
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.search.AppSearchNamespaces
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.URI
import java.util.Locale

internal suspend fun ViewerHost.fetchGridLiveInfoImpl(grid: Grid): GridLiveInfo {
    gridLiveInfoFetcherOverride?.let { return it(grid) }
    return withContext(Dispatchers.IO) {
        val gridHttp: Http = createPolicyScopedHttpClient(
            endpointPolicy = endpointPolicyForGrid(grid),
        )
        GridInfoClient.fetchLiveInfo(gridHttp, grid)
    }
}

internal suspend fun ViewerHost.probeAllSavedOnlineGridsImpl(
    forceRefresh: Boolean,
    cache: GridHealthProbeCache,
    snapshotsFlow: MutableStateFlow<Map<String, GridHealthProbeResult>>,
    refreshingFlow: MutableStateFlow<Boolean>,
    stateLock: Any,
    invalidationEpochs: Map<String, Long>,
): Map<String, GridHealthProbeResult> {
    val onlineGrids = buildList {
        addAll(Grid.ONLINE_PRESETS)
        addAll(customGrids.value.filter { it.kind == DestinationKind.LINDEN_GRID })
    }
    val startEpochs = synchronized(stateLock) {
        onlineGrids.associate { grid ->
            val normKey = grid.key.trim().lowercase(Locale.US)
            normKey to (invalidationEpochs[normKey] ?: 0L)
        }
    }
    refreshingFlow.value = true
    return try {
        val override = gridHealthProberOverride
        val uncachedOverrideGrids = mutableListOf<Grid>()
        val results = if (override != null) {
            if (forceRefresh) cache.invalidateAll()
            val cachedResults = LinkedHashMap<String, GridHealthProbeResult>()
            for (grid in onlineGrids) {
                val cached = if (!forceRefresh) cache.getFresh(grid) else null
                if (cached != null) {
                    cachedResults[grid.key] = cached
                } else {
                    val _ = uncachedOverrideGrids.add(grid)
                }
            }
            val probedResults = if (uncachedOverrideGrids.isEmpty()) emptyMap() else override(uncachedOverrideGrids)
            LinkedHashMap<String, GridHealthProbeResult>(cachedResults.size + probedResults.size).apply {
                putAll(cachedResults)
                putAll(probedResults)
            }
        } else {
            withContext(Dispatchers.IO) {
                GridInfoClient.probeBatch(
                    grids = onlineGrids,
                    httpForGrid = { targetGrid ->
                        createPolicyScopedHttpClient(
                            endpointPolicy = endpointPolicyForGrid(targetGrid),
                        )
                    },
                    cache = cache,
                    forceRefresh = forceRefresh,
                )
            }
        }
        synchronized(stateLock) {
            val currentOnlineKeys = buildSet {
                for (grid in Grid.ONLINE_PRESETS) {
                    val _ = add(grid.key.trim().lowercase(Locale.US))
                }
                for (grid in customGrids.value) {
                    if (grid.kind == DestinationKind.LINDEN_GRID) {
                        val _ = add(grid.key.trim().lowercase(Locale.US))
                    }
                }
            }
            val staleKeys = LinkedHashSet<String>()
            for (grid in onlineGrids) {
                val normKey = grid.key.trim().lowercase(Locale.US)
                val currentEpoch = invalidationEpochs[normKey] ?: 0L
                val startEpoch = startEpochs[normKey] ?: 0L
                if (normKey !in currentOnlineKeys || currentEpoch != startEpoch) {
                    val _ = staleKeys.add(normKey)
                }
            }
            for (staleKey in staleKeys) {
                cache.invalidate(staleKey)
            }
            val filteredResults = results.filterKeys { key ->
                val normKey = key.trim().lowercase(Locale.US)
                normKey in currentOnlineKeys && normKey !in staleKeys
            }
            if (override != null && uncachedOverrideGrids.isNotEmpty()) {
                val survivingUncached = uncachedOverrideGrids.filter { grid ->
                    val normKey = grid.key.trim().lowercase(Locale.US)
                    normKey in currentOnlineKeys && normKey !in staleKeys
                }
                cache.putAll(survivingUncached, filteredResults)
            }
            snapshotsFlow.value = filteredResults
            filteredResults
        }
    } finally {
        refreshingFlow.value = false
    }
}

private fun isTrustedLindenLoginUrl(normalizedLoginUrl: String): Boolean {
    val host = runCatching { URI(normalizedLoginUrl).host }.getOrNull()
    return EndpointPolicy.isTrustedGridHost(host)
}

internal suspend fun ViewerHost.probeCustomGridInfoImpl(
    rawUri: String,
    allowCleartextCaps: Boolean = false,
    allowInsecureTls: Boolean = false,
    tlsFingerprintSha256: String? = null,
): ProbedGridInfo = withContext(Dispatchers.IO) {
    val normalized = LoginClient.normalizeLoginUri(rawUri)
    val isTrustedHost = isTrustedLindenLoginUrl(normalized)
    require(!isTrustedHost || (!allowCleartextCaps && !allowInsecureTls)) {
        "Second Life / Linden Lab grids require verified HTTPS."
    }
    val _ = EndpointPolicy.requireHttpsOrLoopback(normalized, allowCleartext = allowCleartextCaps)
    val normalizedTlsFp = EndpointPolicy.normalizeTlsFingerprint(tlsFingerprintSha256)
    require(tlsFingerprintSha256 == null || normalizedTlsFp != null) { "Invalid TLS fingerprint." }
    require(
        normalizedTlsFp == null || (
            EndpointPolicy.isExplicitLocalUrl(normalized) && normalized.startsWith("https://", ignoreCase = true) &&
                !allowCleartextCaps && !allowInsecureTls
            ),
    ) { "Pinned grids require a local HTTPS endpoint and verified transport." }
    val probePolicy = EndpointPolicy.forGrid(
        allowsLocal = !isTrustedHost && (EndpointPolicy.isExplicitLocalUrl(normalized) || allowCleartextCaps),
        allowCleartextCaps = allowCleartextCaps,
        allowInsecureTls = allowInsecureTls,
        tlsFingerprintSha256 = normalizedTlsFp,
    )
    val probeHttp = createPolicyScopedHttpClient(endpointPolicy = probePolicy)
    val resolved = LoginClient.resolveCustomGridWithProbe(
        http = probeHttp,
        rawUri = rawUri,
        allowCleartextCaps = allowCleartextCaps,
        allowInsecureTls = allowInsecureTls,
        endpointPolicy = probePolicy,
        tlsFingerprintSha256 = normalizedTlsFp,
    )
    resolved.probedInfo ?: throw IllegalStateException("Could not fetch /get_grid_info from $normalized")
}

internal suspend fun ViewerHost.addCustomGridImpl(
    rawUri: String,
    customLabel: String = "",
    allowCleartextCaps: Boolean = false,
    allowInsecureTls: Boolean = false,
    tlsFingerprintSha256: String? = null,
): Grid = withContext(Dispatchers.IO) {
    val normalized = LoginClient.normalizeLoginUri(rawUri)
    val isTrustedHost = isTrustedLindenLoginUrl(normalized)
    require(!isTrustedHost || (!allowCleartextCaps && !allowInsecureTls)) {
        "Second Life / Linden Lab grids require verified HTTPS."
    }
    val _ = EndpointPolicy.requireHttpsOrLoopback(normalized, allowCleartext = allowCleartextCaps)
    val normalizedTlsFp = EndpointPolicy.normalizeTlsFingerprint(tlsFingerprintSha256)
    require(tlsFingerprintSha256 == null || normalizedTlsFp != null) { "Invalid TLS fingerprint." }
    require(
        normalizedTlsFp == null || (
            EndpointPolicy.isExplicitLocalUrl(normalized) && normalized.startsWith("https://", ignoreCase = true) &&
                !allowCleartextCaps && !allowInsecureTls
            ),
    ) { "Pinned grids require a local HTTPS endpoint and verified transport." }
    val savedPin = prefs.loadCustomGrids().firstOrNull {
        it.loginUrl.equals(normalized, ignoreCase = true)
    }?.tlsFingerprintSha256
    require(savedPin == null || savedPin == normalizedTlsFp) {
        "Saved grid TLS fingerprint differs. Remove the grid and pair again using a trusted QR code."
    }
    val probePolicy = EndpointPolicy.forGrid(
        allowsLocal = !isTrustedHost && (EndpointPolicy.isExplicitLocalUrl(normalized) || allowCleartextCaps),
        allowCleartextCaps = allowCleartextCaps,
        allowInsecureTls = allowInsecureTls,
        tlsFingerprintSha256 = normalizedTlsFp,
    )
    val probeHttp = createPolicyScopedHttpClient(endpointPolicy = probePolicy)
    val grid = LoginClient.resolveCustomGrid(
        probeHttp,
        rawUri,
        customLabel,
        allowCleartextCaps = allowCleartextCaps,
        allowInsecureTls = allowInsecureTls,
        endpointPolicy = probePolicy,
        tlsFingerprintSha256 = normalizedTlsFp,
    )
    val updated = prefs.addCustomGrid(grid)
    customGrids.value = updated
    if (!isLindenSessionActiveOrReconnecting()) {
        retainedGrid = null
    }
    selectActiveGrid(grid.key)
    grid
}

internal suspend fun ViewerHost.updateCustomGridImpl(
    existingKey: String,
    rawUri: String,
    customLabel: String = "",
    allowCleartextCaps: Boolean = false,
    allowInsecureTls: Boolean = false,
): Grid = withContext(Dispatchers.IO) {
    val cleanKey = existingKey.trim().lowercase(Locale.US)
    require(cleanKey.isNotEmpty()) { "Custom grid key cannot be blank." }
    require(cleanKey !in Grid.PRESET_KEYS) { "Preset grids cannot be edited." }
    val existingGrid = prefs.loadCustomGrids().firstOrNull {
        it.key.trim().lowercase(Locale.US) == cleanKey
    } ?: throw IllegalArgumentException("Custom grid not found: $existingKey")

    val normalized = LoginClient.normalizeLoginUri(rawUri)
    val isTrustedHost = isTrustedLindenLoginUrl(normalized)
    require(!isTrustedHost || (!allowCleartextCaps && !allowInsecureTls)) {
        "Second Life / Linden Lab grids require verified HTTPS."
    }
    val _ = EndpointPolicy.requireHttpsOrLoopback(normalized, allowCleartext = allowCleartextCaps)
    val preservedTlsFp = existingGrid.tlsFingerprintSha256.takeIf {
        normalized.equals(existingGrid.loginUrl, ignoreCase = true)
    }
    require(
        existingGrid.tlsFingerprintSha256 == null || (
            preservedTlsFp != null && !allowCleartextCaps && !allowInsecureTls
            ),
    ) { "Remove the pinned grid and pair again to change its endpoint or transport." }
    val probePolicy = EndpointPolicy.forGrid(
        allowsLocal = !isTrustedHost && (EndpointPolicy.isExplicitLocalUrl(normalized) || allowCleartextCaps),
        allowCleartextCaps = allowCleartextCaps,
        allowInsecureTls = allowInsecureTls,
        tlsFingerprintSha256 = preservedTlsFp,
    )
    val probeHttp = createPolicyScopedHttpClient(endpointPolicy = probePolicy)
    val resolved = LoginClient.resolveCustomGrid(
        probeHttp,
        rawUri,
        customLabel,
        allowCleartextCaps = allowCleartextCaps,
        allowInsecureTls = allowInsecureTls,
        endpointPolicy = probePolicy,
        tlsFingerprintSha256 = preservedTlsFp,
    )
    val sameLoginUrl = resolved.loginUrl.equals(existingGrid.loginUrl, ignoreCase = true)
    val probedMetadataAvailable = resolved.gridInfoUrl.isNotEmpty()
    val updatedGrid = existingGrid.copy(
        label = resolved.label,
        loginUrl = resolved.loginUrl,
        splashUrl = if (probedMetadataAvailable) {
            resolved.splashUrl
        } else if (sameLoginUrl) {
            existingGrid.splashUrl
        } else {
            ""
        },
        destinationsUrl = if (probedMetadataAvailable) {
            resolved.destinationsUrl
        } else if (sameLoginUrl) {
            existingGrid.destinationsUrl
        } else {
            ""
        },
        gridInfoUrl = if (probedMetadataAvailable) {
            resolved.gridInfoUrl
        } else if (sameLoginUrl) {
            existingGrid.gridInfoUrl
        } else {
            ""
        },
        helperUri = if (probedMetadataAvailable) {
            resolved.helperUri
        } else if (sameLoginUrl) {
            existingGrid.helperUri
        } else {
            ""
        },
        registerUrl = if (probedMetadataAvailable) {
            resolved.registerUrl
        } else if (sameLoginUrl) {
            existingGrid.registerUrl
        } else {
            ""
        },
        passwordUrl = if (probedMetadataAvailable) {
            resolved.passwordUrl
        } else if (sameLoginUrl) {
            existingGrid.passwordUrl
        } else {
            ""
        },
        helpUrl = if (probedMetadataAvailable) {
            resolved.helpUrl
        } else if (sameLoginUrl) {
            existingGrid.helpUrl
        } else {
            ""
        },
        allowCleartextCaps = resolved.allowCleartextCaps,
        allowInsecureTls = resolved.allowInsecureTls,
        tlsFingerprintSha256 = if (sameLoginUrl && !isTrustedLindenLoginUrl(resolved.loginUrl)) {
            existingGrid.tlsFingerprintSha256
        } else {
            null
        },
    )
    requireCustomGridUrlChangeAllowed(existingGrid, updatedGrid)
    val updatedList = prefs.updateCustomGrid(existingGrid.key, updatedGrid)
    finishCustomGridUpdate(
        existingGrid = existingGrid,
        updatedGrid = updatedGrid,
        updatedList = updatedList,
    )
}

internal suspend fun ViewerHost.refreshCustomGridImpl(
    existingKey: String,
    rawUri: String? = null,
    customLabel: String? = null,
    allowCleartextCaps: Boolean? = null,
    allowInsecureTls: Boolean? = null,
): Grid = withContext(Dispatchers.IO) {
    val cleanKey = existingKey.trim().lowercase(Locale.US)
    require(cleanKey.isNotEmpty()) { "Custom grid key cannot be blank." }
    require(cleanKey !in Grid.PRESET_KEYS) { "Preset grids cannot be edited." }
    val existingGrid = prefs.loadCustomGrids().firstOrNull {
        it.key.trim().lowercase(Locale.US) == cleanKey
    } ?: throw IllegalArgumentException("Custom grid not found: $existingKey")

    val effectiveUri = rawUri?.trim()?.takeIf { it.isNotEmpty() } ?: existingGrid.loginUrl
    val effectiveLabel = customLabel ?: existingGrid.label
    val effectiveCleartext = allowCleartextCaps ?: existingGrid.allowCleartextCaps
    val effectiveInsecureTls = allowInsecureTls ?: existingGrid.allowInsecureTls

    val normalized = LoginClient.normalizeLoginUri(effectiveUri)
    val isTrustedHost = isTrustedLindenLoginUrl(normalized)
    require(!isTrustedHost || (!effectiveCleartext && !effectiveInsecureTls)) {
        "Second Life / Linden Lab grids require verified HTTPS."
    }
    val _ = EndpointPolicy.requireHttpsOrLoopback(normalized, allowCleartext = effectiveCleartext)
    val preservedTlsFp = existingGrid.tlsFingerprintSha256.takeIf {
        normalized.equals(existingGrid.loginUrl, ignoreCase = true)
    }
    require(
        existingGrid.tlsFingerprintSha256 == null || (
            preservedTlsFp != null && !effectiveCleartext && !effectiveInsecureTls
            ),
    ) { "Remove the pinned grid and pair again to change its endpoint or transport." }
    val probePolicy = EndpointPolicy.forGrid(
        allowsLocal = !isTrustedHost && (EndpointPolicy.isExplicitLocalUrl(normalized) || effectiveCleartext),
        allowCleartextCaps = effectiveCleartext,
        allowInsecureTls = effectiveInsecureTls,
        tlsFingerprintSha256 = preservedTlsFp,
    )
    val probeHttp = createPolicyScopedHttpClient(endpointPolicy = probePolicy)
    val resolved = LoginClient.resolveCustomGrid(
        probeHttp,
        effectiveUri,
        effectiveLabel,
        allowCleartextCaps = effectiveCleartext,
        allowInsecureTls = effectiveInsecureTls,
        endpointPolicy = probePolicy,
        tlsFingerprintSha256 = preservedTlsFp,
    )
    if (resolved.gridInfoUrl.isEmpty()) {
        throw IllegalStateException("Could not fetch /get_grid_info from $normalized")
    }
    val refreshedGrid = existingGrid.copy(
        label = resolved.label,
        loginUrl = resolved.loginUrl,
        splashUrl = resolved.splashUrl,
        destinationsUrl = resolved.destinationsUrl,
        gridInfoUrl = resolved.gridInfoUrl,
        helperUri = resolved.helperUri,
        registerUrl = resolved.registerUrl,
        passwordUrl = resolved.passwordUrl,
        helpUrl = resolved.helpUrl,
        allowCleartextCaps = resolved.allowCleartextCaps,
        allowInsecureTls = resolved.allowInsecureTls,
        tlsFingerprintSha256 = if (
            resolved.loginUrl.equals(existingGrid.loginUrl, ignoreCase = true) &&
            !isTrustedLindenLoginUrl(resolved.loginUrl)
        ) {
            existingGrid.tlsFingerprintSha256
        } else {
            null
        },
    )
    requireCustomGridUrlChangeAllowed(existingGrid, refreshedGrid)
    val updatedList = prefs.updateCustomGrid(existingGrid.key, refreshedGrid)
    finishCustomGridUpdate(
        existingGrid = existingGrid,
        updatedGrid = refreshedGrid,
        updatedList = updatedList,
    )
}

internal suspend fun ViewerHost.purgeUnusedGridStorageLocked(
    gridCacheKey: String,
    exclusiveScopesToPurge: Set<String> = emptySet(),
    accountIdentitiesToEvict: Set<String> = emptySet(),
    legacyGridKey: String? = null,
    clearDiskCache: () -> Unit = { caches.clearGrid(gridCacheKey) },
) {
    teardownAccountAndGridSideEffects(
        accountScopes = exclusiveScopesToPurge,
        accountIdentities = accountIdentitiesToEvict,
        gridCacheKey = gridCacheKey,
        clearRecentPeople = true,
        syncNotificationGroups = false,
    )
    cancelPendingAppSearchSyncsForGrid(gridCacheKey)
    for (accountScope in exclusiveScopesToPurge) {
        if (!AppSearchNamespaces.matchesGridCacheKey(accountScope, gridCacheKey)) {
            cancelPendingAppSearchSyncsForAccount(accountScope)
        }
    }
    withContext(Dispatchers.Main) {
        webViewStorage.deleteGridStorage(gridCacheKey)
    }
    val _ = runCatching { clearDiskCache() }
    prefs.purgeGridScopedPrefsAndBlobs(gridCacheKey)
    val _ = appSearchIndexManager.clearGrid(gridCacheKey)
    for (accountScope in exclusiveScopesToPurge) {
        if (!AppSearchNamespaces.matchesGridCacheKey(accountScope, gridCacheKey)) {
            val _ = appSearchIndexManager.clearAccount(accountScope)
        }
    }
    cancelPendingLookbookWritesForGrid(gridCacheKey)
    val _ = outfitLookbookStore.clearGrid(gridCacheKey)
    for (accountScope in exclusiveScopesToPurge) {
        if (!OutfitLookbookStore.matchesGrid(accountScope, gridCacheKey)) {
            cancelPendingLookbookWritesForAccount(accountScope)
            val _ = outfitLookbookStore.clearAccount(accountScope)
        }
    }
    val _ = snapshotJournalStore.clearGrid(gridCacheKey)
    val _ = virtualTourStore.clearGrid(gridCacheKey)
    val _ = spatialPinStore.clearGrid(gridCacheKey)
    val _ = explorationPassportStore.clearGrid(gridCacheKey)
    for (accountScope in exclusiveScopesToPurge) {
        if (!ExplorationPassportStore.matchesGrid(accountScope, gridCacheKey)) {
            val _ = explorationPassportStore.clearAccount(accountScope)
        }
    }
    val _ = incidentEvidenceLockerStore.clearGrid(gridCacheKey)
    for (accountScope in exclusiveScopesToPurge) {
        val _ = incidentEvidenceLockerStore.clearAccount(accountScope)
    }
    val _ = imInboxTriage.clearGrid(gridCacheKey)
    for (accountScope in exclusiveScopesToPurge) {
        if (!ImInboxTriageStore.matchesGrid(accountScope, gridCacheKey)) {
            val _ = imInboxTriage.clearAccount(accountScope)
        }
    }
    val _ = scriptDialogShortcutsStore.clearGrid(gridCacheKey)
    for (accountScope in exclusiveScopesToPurge) {
        val _ = scriptDialogShortcutsStore.clearAccount(accountScope)
    }
    val _ = gestureSoundboardStore.clearGrid(gridCacheKey)
    for (accountScope in exclusiveScopesToPurge) {
        val _ = gestureSoundboardStore.clearAccount(accountScope)
    }
    val _ = trackJournalStore.clearGrid(gridCacheKey)
    parcelAudio.clearInMemoryTrackJournalIfGridMatches(gridCacheKey)
    for (accountScope in exclusiveScopesToPurge) {
        if (!TrackJournalStore.matchesGrid(accountScope, gridCacheKey)) {
            val _ = trackJournalStore.clearAccount(accountScope)
            parcelAudio.clearInMemoryTrackJournalIfAccountMatches(accountScope)
        }
    }
    val _ = offlineOutboxStore.clearGrid(gridCacheKey)
    refreshOutfitLookbookState()
    chatLogStore.clearGrid(gridCacheKey, legacyGridKey = legacyGridKey)
    lindenLedger.clearGridAndAwait(gridCacheKey)
    performanceDeckController.clearGrid(gridCacheKey)
    for (accountScope in exclusiveScopesToPurge) {
        if (!PerformanceDeckStore.matchesGrid(accountScope, gridCacheKey)) {
            performanceDeckController.clearAccount(accountScope)
        }
    }
    merchantReplyTemplates.clearGrid(gridCacheKey)
    for (accountScope in exclusiveScopesToPurge) {
        if (!MerchantReplyTemplateStore.matchesGrid(accountScope, gridCacheKey)) {
            merchantReplyTemplates.clearAccount(accountScope)
        }
    }
    val _ = imInboxTriage.clearGrid(gridCacheKey)
    for (accountScope in exclusiveScopesToPurge) {
        if (!ImInboxTriageStore.matchesGrid(accountScope, gridCacheKey)) {
            val _ = imInboxTriage.clearAccount(accountScope)
        }
    }
    landWatchdog.clearGridAndAwait(gridCacheKey)
    notecardDraftStore.clearGrid(gridCacheKey)
    scriptRevisionStore.clearGrid(gridCacheKey)
    studioBuildSyncManifestStore.clearGrid(gridCacheKey)
    for (accountScope in exclusiveScopesToPurge) {
        studioBuildSyncManifestStore.clearAccount(accountScope)
    }
    hopItineraryController.clearGridAndAwait(gridCacheKey)
    for (accountScope in exclusiveScopesToPurge) {
        if (!HopItineraryStore.matchesGrid(accountScope, gridCacheKey)) {
            hopItineraryController.clearAccountAndAwait(accountScope)
        }
    }
    regionTrackerController.clearGridAndAwait(gridCacheKey)
    for (accountScope in exclusiveScopesToPurge) {
        if (!RegionTrackerStore.matchesGrid(accountScope, gridCacheKey)) {
            regionTrackerController.clearAccountAndAwait(accountScope)
        }
    }
    groupTitleRegionCoordinator.clearGridAndAwait(gridCacheKey)
    for (accountScope in exclusiveScopesToPurge) {
        if (!GroupTitleRegionRuleStore.matchesGrid(accountScope, gridCacheKey)) {
            groupTitleRegionCoordinator.clearAccountAndAwait(accountScope)
        }
    }
    hypergridPassportController.clearGridAndAwait(gridCacheKey)
    for (accountScope in exclusiveScopesToPurge) {
        if (!HypergridPassportStore.matchesGrid(accountScope, gridCacheKey)) {
            hypergridPassportController.clearAccountAndAwait(accountScope)
        }
    }
    shoppingWishlistController.clearGridAndAwait(gridCacheKey)
    for (accountScope in exclusiveScopesToPurge) {
        if (!ShoppingWishlistStore.matchesGrid(accountScope, gridCacheKey)) {
            shoppingWishlistController.clearAccountAndAwait(accountScope)
        }
    }
    inventoryOrganizationController.clearGridAndAwait(gridCacheKey)
    for (accountScope in exclusiveScopesToPurge) {
        if (!InventorySmartCollectionStore.matchesGrid(accountScope, gridCacheKey)) {
            inventoryOrganizationController.clearAccountAndAwait(accountScope)
        }
    }
    cancelPendingInventorySnapshotWritesForGrid(gridCacheKey)
    offlineInventorySnapshotStore.clearGrid(gridCacheKey)
    cancelPendingGroupNoticeDigestWritesForGrid(gridCacheKey)
    val _ = groupNoticeDigestCacheStore.clearGrid(gridCacheKey)
    clearInMemoryGroupNoticeDigestIfGridMatches(gridCacheKey)
    cancelScheduledGroupNoticesForGrid(gridCacheKey)
    val _ = groupNoticeComposerStore.clearGrid(gridCacheKey)
    for (accountScope in exclusiveScopesToPurge) {
        if (!OfflineInventorySnapshotStore.matchesGrid(accountScope, gridCacheKey)) {
            cancelPendingInventorySnapshotWritesForAccount(accountScope)
            offlineInventorySnapshotStore.clearAccount(accountScope)
        }
        if (!GroupNoticeDigestCacheStore.matchesGrid(accountScope, gridCacheKey)) {
            cancelPendingGroupNoticeDigestWritesForAccount(accountScope)
            val _ = groupNoticeDigestCacheStore.clearAccount(accountScope)
            clearInMemoryGroupNoticeDigestIfAccountMatches(accountScope)
        }
        if (!GroupNoticeComposerStore.matchesGrid(accountScope, gridCacheKey)) {
            cancelScheduledGroupNoticesForAccount(accountScope)
            val _ = groupNoticeComposerStore.clearAccount(accountScope)
        }
    }
    val _ = runCatching { val _ = webViewStorage.refreshStorageSnapshot() }
}

internal fun ViewerHost.deleteCustomGridImpl(key: String) {
    val cleanKey = key.trim().lowercase(Locale.US)
    if (cleanKey.isEmpty()) return
    val existingCustomGrids = prefs.loadCustomGrids()
    val removed = existingCustomGrids.firstOrNull { it.key.trim().lowercase(Locale.US) == cleanKey }
        ?: customGrids.value.firstOrNull { it.key.trim().lowercase(Locale.US) == cleanKey }
    val removedCacheKey = if (removed != null) GridCacheKey.fromGrid(removed) else GridCacheKey.fromIdentity(cleanKey)
    requireCustomGridDeletionAllowed(cleanKey = cleanKey, removedCacheKey = removedCacheKey)
    val gridLabel = removed?.label?.takeIf { it.isNotBlank() } ?: resolveGridDisplayLabel(removedCacheKey)
    val removingLabel = cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_REMOVE_RUNNING), gridLabel)
    if (!cacheOperationCoordinator.tryBegin(removingLabel)) return

    try {
        val existingSavedAccounts = prefs.loadSavedAccounts()
        val wasSelectedGrid = prefs.gridKey.trim().lowercase(Locale.US) == cleanKey
        val currentRetained = retainedGrid
        val retainedMatchesKey = currentRetained != null &&
            currentRetained.key.trim().lowercase(Locale.ROOT) == cleanKey
        val currentSessionGridKey = activeSessionGridKey.trim().lowercase(Locale.US)
        val sessionMatchesKey = currentSessionGridKey.isNotEmpty() && currentSessionGridKey == cleanKey
        val sessionMatchesDeleted = currentSessionGridKey.isNotEmpty() && (
            sessionMatchesKey ||
                prefs.canonicalGridCacheKey(currentSessionGridKey, existingCustomGrids) == removedCacheKey
            )
        val retainedMatchesDeleted = currentRetained != null && (
            retainedMatchesKey ||
                GridCacheKey.fromGrid(currentRetained) == removedCacheKey
            )
        val wasActiveGrid = wasSelectedGrid ||
            activeGridCacheKey.value == removedCacheKey ||
            prefs.activeGridCacheKey == removedCacheKey ||
            retainedMatchesDeleted
        val updated = prefs.removeCustomGrid(key)
        val remainingSavedAccounts = prefs.loadSavedAccounts()
        val removedCacheKeyInUse = updated.any { GridCacheKey.fromGrid(it) == removedCacheKey } ||
            Grid.ALL.any { GridCacheKey.fromGrid(it) == removedCacheKey }
        val affectedScopes = LinkedHashSet<String>()
        val affectedIdentities = LinkedHashSet<String>()
        val removedAccountToneUris = LinkedHashSet<String>()
        val legacyChatKeysByScope = LinkedHashMap<String, String>()
        for (profile in existingSavedAccounts) {
            val profileGrid = profile.gridKey.trim().lowercase(Locale.US)
            val removedProfile = if (removedCacheKeyInUse) {
                profileGrid == cleanKey && cleanKey != removedCacheKey
            } else {
                profileGrid == cleanKey || prefs.canonicalGridCacheKey(profileGrid, existingCustomGrids) == removedCacheKey
            }
            if (removedProfile) {
                val accountScope = prefs.canonicalAccountScope(profile.gridKey, profile.residentName, existingCustomGrids)
                val _ = affectedScopes.add(accountScope)
                val _ = affectedIdentities.add(profile.normalizedIdentity())
                profile.notificationToneUri?.trim()?.takeIf(String::isNotEmpty)?.let { uri ->
                    val _ = removedAccountToneUris.add(uri)
                }
                val cleanGrid = profile.gridKey.trim()
                val cleanName = profile.residentName.trim()
                if (cleanGrid.isNotEmpty() && cleanName.isNotEmpty()) {
                    legacyChatKeysByScope[accountScope] = "${cleanGrid}_$cleanName"
                }
            }
        }
        val survivingScopes = remainingSavedAccounts.mapTo(LinkedHashSet()) { profile ->
            prefs.canonicalAccountScope(profile.gridKey, profile.residentName, updated)
        }
        val survivingIdentities = remainingSavedAccounts.mapTo(LinkedHashSet()) { profile ->
            profile.normalizedIdentity()
        }
        val exclusiveScopesToPurge = affectedScopes - survivingScopes
        val exclusiveIdentitiesToPurge = affectedIdentities - survivingIdentities
        if (retainedMatchesKey || (!removedCacheKeyInUse && retainedMatchesDeleted)) {
            retainedGrid = null
        }
        if (sessionMatchesKey || (!removedCacheKeyInUse && sessionMatchesDeleted)) {
            activeSessionGridKey = ""
            activeSessionResidentName = ""
        }
        cancelGridRemindersForDeletion(removedCacheKeyInUse, removedCacheKey, cleanKey)
        customGrids.value = updated
        invalidateGridHealthState(cleanKey)
        if (!removedCacheKeyInUse) {
            if (prefs.stripUnifiedPresetSkyAssetsForGridScopes(setOf(removedCacheKey))) {
                unifiedVisualPresets.value = prefs.loadUnifiedVisualPresets()
            }
        }
        savedAccounts.value = remainingSavedAccounts
        if (exclusiveScopesToPurge.isNotEmpty() || existingSavedAccounts != remainingSavedAccounts) {
            toneRequestCoordinator.reconcileAccountNotificationChannels(
                candidateRetiredAccountScopes = exclusiveScopesToPurge,
                previousAccountToneUris = removedAccountToneUris,
            )
        }
        refreshActiveGrid()
        savedPasswordCount.value = prefs.savedPasswordCount()
        cachedFavoritesRevision.value += 1L
        teardownAccountAndGridSideEffects(
            accountScopes = exclusiveScopesToPurge,
            accountIdentities = exclusiveIdentitiesToPurge,
            gridCacheKey = if (removedCacheKeyInUse) null else removedCacheKey,
            clearRecentPeople = true,
            syncNotificationGroups = true,
        )
        if (wasSelectedGrid || (!removedCacheKeyInUse && wasActiveGrid)) {
            reloadGridScopedPrefs(prefs.activeGridCacheKey, prefs.gridKey)
        }

        // Tracked (Publish #665): awaitGridCacheIdle must not return
        // before this job even starts -- an untracked launch left the
        // mutex free, so idle waiters raced the profile deletion.
        val job = scope.launch(Dispatchers.IO) {
            cacheOperationCoordinator.runAcquired(
                failureFallback =
                cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_REMOVE_FAILED), gridLabel),
            ) {
                if (!removedCacheKeyInUse || exclusiveScopesToPurge.isNotEmpty()) {
                    gridCacheMutex.withLock {
                        val _ = advanceCacheTopologyEpoch()
                        if (removedCacheKeyInUse) {
                            for (accountScope in exclusiveScopesToPurge) {
                                cancelPendingAppSearchSyncsForAccount(accountScope)
                                val _ = appSearchIndexManager.clearAccount(accountScope)
                                cancelPendingLookbookWritesForAccount(accountScope)
                                val _ = outfitLookbookStore.clearAccount(accountScope)
                                val _ = snapshotJournalStore.clearAccount(accountScope)
                                val _ = virtualTourStore.clearAccount(accountScope)
                                val _ = spatialPinStore.clearAccount(accountScope)
                                val _ = explorationPassportStore.clearAccount(accountScope)
                                val _ = incidentEvidenceLockerStore.clearAccount(accountScope)
                                val _ = imInboxTriage.clearAccount(accountScope)
                                val _ = scriptDialogShortcutsStore.clearAccount(accountScope)
                                val _ = gestureSoundboardStore.clearAccount(accountScope)
                                val _ = trackJournalStore.clearAccount(accountScope)
                                parcelAudio.clearInMemoryTrackJournalIfAccountMatches(accountScope)
                                val _ = offlineOutboxStore.clearAccount(accountScope)
                                chatLogStore.clear(accountScope, legacyChatKeysByScope[accountScope])
                                lindenLedger.clearAccountAndAwait(accountScope)
                                merchantReplyTemplates.clearAccount(accountScope)
                                val _ = imInboxTriage.clearAccount(accountScope)
                                performanceDeckController.clearAccount(accountScope)
                                landWatchdog.clearAccountAndAwait(accountScope)
                                notecardDraftStore.clearAccount(accountScope)
                                scriptRevisionStore.clearAccount(accountScope)
                                hopItineraryController.clearAccountAndAwait(accountScope)
                                regionTrackerController.clearAccountAndAwait(accountScope)
                                groupTitleRegionCoordinator.clearAccountAndAwait(accountScope)
                                hypergridPassportController.clearAccountAndAwait(accountScope)
                                shoppingWishlistController.clearAccountAndAwait(accountScope)
                                inventoryOrganizationController.clearAccountAndAwait(accountScope)
                                studioBuildSyncManifestStore.clearAccount(accountScope)
                                cancelPendingInventorySnapshotWritesForAccount(accountScope)
                                offlineInventorySnapshotStore.clearAccount(accountScope)
                                cancelPendingGroupNoticeDigestWritesForAccount(accountScope)
                                val _ = groupNoticeDigestCacheStore.clearAccount(accountScope)
                                clearInMemoryGroupNoticeDigestIfAccountMatches(accountScope)
                                cancelScheduledGroupNoticesForAccount(accountScope)
                                val _ = groupNoticeComposerStore.clearAccount(accountScope)
                            }
                            refreshOutfitLookbookState()
                        } else {
                            val isActiveCache = wasActiveGrid ||
                                removedCacheKey == caches.activeGridKey() ||
                                removedCacheKey == activeGridCacheKey.value ||
                                removedCacheKey == prefs.activeGridCacheKey
                            val primaryActive = isPrimarySessionActiveOrReconnecting()
                            val primaryUsesRemovedCache = primaryActive &&
                                (
                                    removedCacheKey == caches.activeGridKey() ||
                                        removedCacheKey == GridCacheKey.fromGrid(resolveActiveGrid())
                                    )
                            val companionUsesRemovedCache =
                                companionSessionManager.hasActiveOrReconnectingCacheKey(removedCacheKey)
                            if ((isActiveCache && primaryActive) || primaryUsesRemovedCache || companionUsesRemovedCache) {
                                prefs.addPendingGridStoragePurge(removedCacheKey)
                            } else {
                                if (isActiveCache) {
                                    switchActiveGridCacheLocked(Grid.AGNI)
                                }
                                purgeUnusedGridStorageLocked(
                                    gridCacheKey = removedCacheKey,
                                    exclusiveScopesToPurge = exclusiveScopesToPurge,
                                    accountIdentitiesToEvict = exclusiveIdentitiesToPurge,
                                    legacyGridKey = cleanKey,
                                    clearDiskCache = { caches.clearGrid(removedCacheKey) },
                                )
                            }
                        }
                        // Even after a grid switch, a sweep may have sampled the deleted
                        // grid's preserved stores during cleanup. Reject that late publication.
                        val _ = advanceCacheTopologyEpoch()
                        publishCacheOverview(caches.overview())
                    }
                }
                "Removed $gridLabel."
            }
        }
        cacheOperationCoordinator.bindCompletion(job)
        trackGridCacheJob(job)
    } catch (t: Throwable) {
        cacheOperationCoordinator.abortBegin()
        throw t
    }
}
