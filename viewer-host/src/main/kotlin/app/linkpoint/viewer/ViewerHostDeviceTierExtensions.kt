package app.linkpoint.viewer

import app.linkpoint.core.DeviceTierDefaults

internal fun ViewerHost.applyRuntimeDeviceTierStoreAndControllerLimits(
    nextDefaults: DeviceTierDefaults,
) {
    webViewStorage.updateMaxProfiles(nextDefaults.maxWebViewProfiles)
    chatLogStore.updateMaxLogBytes(
        newMaxLogBytes = nextDefaults.chatLogMaxBytes,
        newMaxGlobalLogBytes = nextDefaults.chatLogGlobalMaxBytes,
    )
    outfitLookbookStore.updateLimits(
        maxTotalBytes = nextDefaults.outfitLookbookMaxBytes,
        maxFilesPerAccount = nextDefaults.outfitLookbookMaxFilesPerAccount,
    )
    snapshotJournalStore.updateLimits(
        maxTotalBytes = nextDefaults.snapshotJournalMaxBytes,
        maxEntriesPerAccount = nextDefaults.snapshotJournalMaxEntriesPerAccount,
    )
    lindenLedgerStore.updateLimits(
        maxRecords = nextDefaults.lindenLedgerMaxRecordsPerAccount,
        maxTotalBytes = nextDefaults.lindenLedgerMaxBytes,
    )
    notecardDraftStore.updateLimits(
        maxDraftsPerAccount = nextDefaults.notecardDraftMaxDraftsPerAccount,
        maxTotalBytes = nextDefaults.notecardDraftMaxBytes,
    )
    studioBuildSyncManifestStore.updateLimits(
        maxTotalBytes = nextDefaults.studioBuildSyncManifestMaxBytes,
    )
    offlineInventorySnapshotStore.updateLimits(
        maxBytesPerAccount = nextDefaults.inventorySnapshotMaxBytesPerAccount,
        maxTotalBytes = nextDefaults.inventorySnapshotMaxTotalBytes,
        maxItemsPerAccount = nextDefaults.inventorySnapshotMaxItemsPerAccount,
    )
    bugReporter.updateMaxReportsDirBytes(nextDefaults.bugReportsMaxBytes)
    chatIntelligenceController.updateMaxTrackedThreads(nextDefaults.chatAiMaxTrackedThreads)
    if (!nextDefaults.chatAiNativeMlKitEnabled) {
        chatIntelligenceController.onNativeMlKitDisabled()
    }
    chatTranslationController.updateLimits(
        maxLiveTranslators = nextDefaults.maxLiveTranslators,
        translationCacheMaxEntries = nextDefaults.translationCacheMaxEntries,
        maxMessageStates = nextDefaults.maxTranslationMessageStates,
    )
    companionSessionManager.enforceSessionLimit()
}
