package app.linkpoint.viewer

import android.content.Context
import android.graphics.Bitmap
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.RecentPeopleTracker
import app.linkpoint.core.RecentPerson
import app.linkpoint.core.chat.SupportedTranslationLanguages
import app.linkpoint.core.chat.UnreadSliceCapture
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.SpendCategory
import app.linkpoint.core.scene.MiniMapMarkColor
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.core.tools.ContactSets
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.tools.ResolvedContactSetInfo
import app.linkpoint.viewer.data.ChatHistoryHydrator
import app.linkpoint.viewer.data.ChatLogAccountScope
import app.linkpoint.viewer.data.ChatLogExportRequest
import app.linkpoint.viewer.data.ChatLogStore
import app.linkpoint.viewer.data.ChatLogWindow
import app.linkpoint.viewer.data.GroupNotificationDeliveryMode
import app.linkpoint.viewer.data.GroupNotificationRule
import app.linkpoint.viewer.data.GroupNotificationRulesState
import app.linkpoint.viewer.data.GroupSilenceDuration
import app.linkpoint.viewer.data.LindenSpendGuardrailConfig
import app.linkpoint.viewer.data.OutfitAppearanceSnapshot
import app.linkpoint.viewer.data.OutfitColorPalette
import app.linkpoint.viewer.data.OutfitLookbookStore
import app.linkpoint.viewer.data.OutfitTag
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.autoAcceptFriendTpForAccount
import app.linkpoint.viewer.data.autoAwayOnBackgroundForAccount
import app.linkpoint.viewer.data.autoAwayTimeoutSecondsForAccount
import app.linkpoint.viewer.data.autoResponseEnabledForAccount
import app.linkpoint.viewer.data.autoResponseMessage
import app.linkpoint.viewer.data.autoResponseMessageForAccount
import app.linkpoint.viewer.data.autoResponseMutedEnabledForAccount
import app.linkpoint.viewer.data.autoResponseMutedMessage
import app.linkpoint.viewer.data.autoResponseMutedMessageForAccount
import app.linkpoint.viewer.data.autoResponseNonFriendsEnabledForAccount
import app.linkpoint.viewer.data.autoResponseNonFriendsMessage
import app.linkpoint.viewer.data.autoResponseNonFriendsMessageForAccount
import app.linkpoint.viewer.data.awayMessage
import app.linkpoint.viewer.data.awayMessageForAccount
import app.linkpoint.viewer.data.busyAutoDeclineInventoryForAccount
import app.linkpoint.viewer.data.busyAutoDeclineTpForAccount
import app.linkpoint.viewer.data.busyExemptFriendsFromTpDeclineForAccount
import app.linkpoint.viewer.data.busyMessage
import app.linkpoint.viewer.data.busyMessageForAccount
import app.linkpoint.viewer.data.chatAiDigestEnabled
import app.linkpoint.viewer.data.chatAiDigestUnreadThreshold
import app.linkpoint.viewer.data.chatAiOptOutThreadIds
import app.linkpoint.viewer.data.chatAiSmartReplyAutoSend
import app.linkpoint.viewer.data.chatAiSmartReplyEnabled
import app.linkpoint.viewer.data.chatAiWifiOnly
import app.linkpoint.viewer.data.chatLogsEnabled
import app.linkpoint.viewer.data.chatTranslationAutoThreadIds
import app.linkpoint.viewer.data.chatTranslationLocalAuto
import app.linkpoint.viewer.data.chatTranslationTargetLanguage
import app.linkpoint.viewer.data.chatTranslationWifiOnly
import app.linkpoint.viewer.data.clearChatTranslationTargetLanguageOverride
import app.linkpoint.viewer.data.clearRecentPeople
import app.linkpoint.viewer.data.loadContactSets
import app.linkpoint.viewer.data.loadFavoriteLandmarkOrder
import app.linkpoint.viewer.data.loadGroupNotificationRules
import app.linkpoint.viewer.data.loadProtectedFolderIds
import app.linkpoint.viewer.data.loadRecentPeople
import app.linkpoint.viewer.data.loadVipFriendIds
import app.linkpoint.viewer.data.resetKeywordAlertSettingsForAccount
import app.linkpoint.viewer.data.resetPresenceSettingsForAccount
import app.linkpoint.viewer.data.resetRlvaSettingsForAccount
import app.linkpoint.viewer.data.resolveChatTranslationTargetLanguage
import app.linkpoint.viewer.data.saveContactSets
import app.linkpoint.viewer.data.saveFavoriteLandmarkOrder
import app.linkpoint.viewer.data.saveGroupNotificationRules
import app.linkpoint.viewer.data.saveProtectedFolderIds
import app.linkpoint.viewer.data.saveRecentPeople
import app.linkpoint.viewer.data.saveVipFriendIds
import app.linkpoint.viewer.data.serverDmHistorySyncEnabled
import app.linkpoint.viewer.data.setAutoAcceptFriendTpForAccount
import app.linkpoint.viewer.data.setAutoAwayOnBackgroundForAccount
import app.linkpoint.viewer.data.setAutoAwayTimeoutSecondsForAccount
import app.linkpoint.viewer.data.setAutoResponseEnabledForAccount
import app.linkpoint.viewer.data.setAutoResponseMessageForAccount
import app.linkpoint.viewer.data.setAutoResponseMutedEnabledForAccount
import app.linkpoint.viewer.data.setAutoResponseMutedMessageForAccount
import app.linkpoint.viewer.data.setAutoResponseNonFriendsEnabledForAccount
import app.linkpoint.viewer.data.setAutoResponseNonFriendsMessageForAccount
import app.linkpoint.viewer.data.setAwayMessageForAccount
import app.linkpoint.viewer.data.setBusyAutoDeclineInventoryForAccount
import app.linkpoint.viewer.data.setBusyAutoDeclineTpForAccount
import app.linkpoint.viewer.data.setBusyExemptFriendsFromTpDeclineForAccount
import app.linkpoint.viewer.data.setBusyMessageForAccount
import app.linkpoint.viewer.data.setSyncAndroidDndToBusyForAccount
import app.linkpoint.viewer.data.setVipFriendsSkipAutoReplyForAccount
import app.linkpoint.viewer.data.syncAndroidDndToBusyForAccount
import app.linkpoint.viewer.data.vipFriendsSkipAutoReplyForAccount
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.ui.FormattedOutfitActionOutcome
import app.linkpoint.viewer.ui.InventoryActionLogic
import app.linkpoint.viewer.ui.PlacesFavoriteReorderLogic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.WeakHashMap

// ---- Presence (Online / Away / Busy & Auto-Response) ---------------------------------------

internal fun ViewerHost.setPresenceStatusImpl(status: PresenceStatus) {
    dndPresenceSyncController.onManualPresenceSelected(status)
    session.setPresence(status)
}

internal fun ViewerHost.setSyncAndroidDndToBusyImpl(enabled: Boolean) {
    prefs.setSyncAndroidDndToBusyForAccount(activeAccountKey(), enabled)
    syncAndroidDndToBusy.value = enabled
    syncSystemAudioPolicyObservation(dndPresenceSyncEnabled = enabled)
}

internal fun ViewerHost.reloadVipFriendIdsImpl() {
    val loaded = prefs.loadVipFriendIds(activeAccountKey())
    vipFriendIds.value = loaded
    session.setVipFriendIds(loaded)
    companionAlertFilterPolicy.invalidateVipFriends()
}

internal fun ViewerHost.setVipFriendImpl(friendId: UUID, isVip: Boolean) {
    val current = vipFriendIds.value
    val updated = if (isVip) current + friendId else current - friendId
    if (updated == current) return
    vipFriendIds.value = updated
    prefs.saveVipFriendIds(activeAccountKey(), updated)
    session.setVipFriendIds(updated)
    companionAlertFilterPolicy.invalidateVipFriends()
}

internal fun ViewerHost.toggleVipFriendImpl(friendId: UUID) {
    setVipFriend(friendId, friendId !in vipFriendIds.value)
}

internal fun ViewerHost.recordUserActivityImpl() {
    session.recordUserActivity()
}

internal fun ViewerHost.refreshPresenceConfigForLocaleImpl(refreshContext: Context = app) {
    val accountScope = activeAccountKey()
    session.updatePresenceConfig(
        session.presenceConfig.value.copy(
            awayMessage = prefs.awayMessage(refreshContext, accountScope),
            busyMessage = prefs.busyMessage(refreshContext, accountScope),
            autoResponseMessage = prefs.autoResponseMessage(refreshContext, accountScope),
            autoResponseNonFriendsMessage = prefs.autoResponseNonFriendsMessage(refreshContext, accountScope),
            autoResponseMutedMessage = prefs.autoResponseMutedMessage(refreshContext, accountScope),
        ),
    )
}

internal fun ViewerHost.setAutoResponseEnabledImpl(enabled: Boolean) {
    val accountScope = activeAccountKey()
    prefs.setAutoResponseEnabledForAccount(accountScope, enabled)
    session.updatePresenceConfig(
        session.presenceConfig.value.copy(
            autoResponseEnabled = prefs.autoResponseEnabledForAccount(accountScope),
        ),
    )
}

internal fun ViewerHost.updateFriendTeleportPolicyImpl(
    autoAcceptFriendTp: Boolean = prefs.autoAcceptFriendTpForAccount(activeAccountKey()),
    busyExemptFriendsFromTpDecline: Boolean = prefs.busyExemptFriendsFromTpDeclineForAccount(activeAccountKey()),
) {
    val accountScope = activeAccountKey()
    prefs.setAutoAcceptFriendTpForAccount(accountScope, autoAcceptFriendTp)
    prefs.setBusyExemptFriendsFromTpDeclineForAccount(accountScope, busyExemptFriendsFromTpDecline)
    session.updatePresenceConfig(
        session.presenceConfig.value.copy(
            autoAcceptFriendTp = prefs.autoAcceptFriendTpForAccount(accountScope),
            busyExemptFriendsFromTpDecline = prefs.busyExemptFriendsFromTpDeclineForAccount(accountScope),
        ),
    )
}

internal fun ViewerHost.updatePresenceSettingsImpl(
    awayMessage: String,
    busyMessage: String,
    busyAutoDeclineTp: Boolean,
    busyAutoDeclineInventory: Boolean = prefs.busyAutoDeclineInventoryForAccount(activeAccountKey()),
    autoAwayTimeoutSeconds: Int = prefs.autoAwayTimeoutSecondsForAccount(activeAccountKey()),
    autoAwayOnBackground: Boolean = prefs.autoAwayOnBackgroundForAccount(activeAccountKey()),
    autoResponseEnabled: Boolean = prefs.autoResponseEnabledForAccount(activeAccountKey()),
    autoResponseMessage: String = prefs.autoResponseMessageForAccount(activeAccountKey()),
    autoResponseNonFriendsEnabled: Boolean = prefs.autoResponseNonFriendsEnabledForAccount(activeAccountKey()),
    autoResponseNonFriendsMessage: String = prefs.autoResponseNonFriendsMessageForAccount(activeAccountKey()),
    autoResponseMutedEnabled: Boolean = prefs.autoResponseMutedEnabledForAccount(activeAccountKey()),
    autoResponseMutedMessage: String = prefs.autoResponseMutedMessageForAccount(activeAccountKey()),
    autoAcceptFriendTp: Boolean = prefs.autoAcceptFriendTpForAccount(activeAccountKey()),
    busyExemptFriendsFromTpDecline: Boolean = prefs.busyExemptFriendsFromTpDeclineForAccount(activeAccountKey()),
    syncAndroidDndToBusy: Boolean = prefs.syncAndroidDndToBusyForAccount(activeAccountKey()),
    vipFriendsSkipAutoReply: Boolean = prefs.vipFriendsSkipAutoReplyForAccount(activeAccountKey()),
) {
    val accountScope = activeAccountKey()
    prefs.setAwayMessageForAccount(accountScope, awayMessage)
    prefs.setBusyMessageForAccount(accountScope, busyMessage)
    prefs.setBusyAutoDeclineTpForAccount(accountScope, busyAutoDeclineTp)
    prefs.setAutoAcceptFriendTpForAccount(accountScope, autoAcceptFriendTp)
    prefs.setBusyExemptFriendsFromTpDeclineForAccount(accountScope, busyExemptFriendsFromTpDecline)
    prefs.setBusyAutoDeclineInventoryForAccount(accountScope, busyAutoDeclineInventory)
    prefs.setAutoAwayTimeoutSecondsForAccount(accountScope, autoAwayTimeoutSeconds)
    prefs.setAutoAwayOnBackgroundForAccount(accountScope, autoAwayOnBackground)
    prefs.setAutoResponseEnabledForAccount(accountScope, autoResponseEnabled)
    prefs.setAutoResponseMessageForAccount(accountScope, autoResponseMessage)
    prefs.setAutoResponseNonFriendsEnabledForAccount(accountScope, autoResponseNonFriendsEnabled)
    prefs.setAutoResponseNonFriendsMessageForAccount(accountScope, autoResponseNonFriendsMessage)
    prefs.setAutoResponseMutedEnabledForAccount(accountScope, autoResponseMutedEnabled)
    prefs.setAutoResponseMutedMessageForAccount(accountScope, autoResponseMutedMessage)
    prefs.setVipFriendsSkipAutoReplyForAccount(accountScope, vipFriendsSkipAutoReply)
    setSyncAndroidDndToBusy(syncAndroidDndToBusy)
    session.updatePresenceConfig(
        session.presenceConfig.value.copy(
            awayMessage = prefs.awayMessageForAccount(accountScope),
            busyMessage = prefs.busyMessageForAccount(accountScope),
            busyAutoDeclineTp = prefs.busyAutoDeclineTpForAccount(accountScope),
            autoAcceptFriendTp = prefs.autoAcceptFriendTpForAccount(accountScope),
            busyExemptFriendsFromTpDecline = prefs.busyExemptFriendsFromTpDeclineForAccount(accountScope),
            busyAutoDeclineInventory = prefs.busyAutoDeclineInventoryForAccount(accountScope),
            autoAwayTimeoutSeconds = prefs.autoAwayTimeoutSecondsForAccount(accountScope),
            autoAwayOnBackground = prefs.autoAwayOnBackgroundForAccount(accountScope),
            autoResponseEnabled = prefs.autoResponseEnabledForAccount(accountScope),
            autoResponseMessage = prefs.autoResponseMessageForAccount(accountScope),
            autoResponseNonFriendsEnabled = prefs.autoResponseNonFriendsEnabledForAccount(accountScope),
            autoResponseNonFriendsMessage = prefs.autoResponseNonFriendsMessageForAccount(accountScope),
            autoResponseMutedEnabled = prefs.autoResponseMutedEnabledForAccount(accountScope),
            autoResponseMutedMessage = prefs.autoResponseMutedMessageForAccount(accountScope),
            vipFriendsSkipAutoReply = prefs.vipFriendsSkipAutoReplyForAccount(accountScope),
        ),
    )
}

fun ViewerHost.resetPresenceSettingsForActiveAccount() {
    val accountScope = activeAccountKey()
    prefs.resetPresenceSettingsForAccount(accountScope)
    reloadAccountScopedSocialAndRlvaPrefs(accountScope)
}

fun ViewerHost.resetKeywordAlertSettingsForActiveAccount() {
    val accountScope = activeAccountKey()
    prefs.resetKeywordAlertSettingsForAccount(accountScope)
    reloadAccountScopedSocialAndRlvaPrefs(accountScope)
    companionAlertFilterPolicy.invalidateKeywordMatcher()
}

fun ViewerHost.resetRlvaSettingsForActiveAccount() {
    val accountScope = activeAccountKey()
    prefs.resetRlvaSettingsForAccount(accountScope)
    reloadAccountScopedSocialAndRlvaPrefs(accountScope)
}

// ---- Per-Account Chat & IM Logs (Zero-Permission App-Private Storage) ----------------------

internal fun ViewerHost.connectedSelfName(): String? = if (session.state.value == ConnectionState.CONNECTED) {
    session.selfName?.takeIf { it.isNotBlank() }
} else {
    null
}

internal fun ViewerHost.activeGridAndResidentImpl(): Pair<String, String> {
    val connectedOrConnecting = session.state.value != ConnectionState.DISCONNECTED
    val grid = if (connectedOrConnecting && activeSessionGridKey.isNotBlank()) {
        activeSessionGridKey.trim()
    } else {
        prefs.gridKey.ifBlank { Grid.AGNI.key }
    }
    val name = connectedSelfName()
        ?: (if (connectedOrConnecting) activeSessionResidentName.trim().takeIf { it.isNotEmpty() } else null)
        ?: prefs.rememberedName.ifBlank { "resident" }
    return grid to name
}

internal fun ViewerHost.activeAccountKeyImpl(): String {
    val (grid, name) = activeGridAndResident()
    return prefs.canonicalAccountScope(grid, name)
}

internal fun ViewerHost.activePrimaryCompanionScopeImpl(): String {
    val connectedOrConnecting = session.state.value != ConnectionState.DISCONNECTED
    val loggingIn = loginUi.value is LoginUi.Working
    if (!connectedOrConnecting && !loggingIn) {
        return ""
    }
    val grid = if (connectedOrConnecting) {
        activeSessionGridKey.trim().takeIf { it.isNotEmpty() }
            ?: retainedGrid?.key?.trim()?.takeIf { it.isNotEmpty() }
            ?: prefs.gridKey.trim().ifBlank { Grid.AGNI.key }
    } else {
        retainedGrid?.key?.trim()?.takeIf { it.isNotEmpty() }
            ?: activeSessionGridKey.trim().takeIf { it.isNotEmpty() }
            ?: prefs.gridKey.trim().ifBlank { Grid.AGNI.key }
    }
    val name = if (connectedOrConnecting) {
        activeSessionResidentName.trim().takeIf { it.isNotEmpty() }
            ?: connectedSelfName()
            ?: retainedName.trim().takeIf { it.isNotEmpty() }
    } else {
        retainedName.trim().takeIf { it.isNotEmpty() }
            ?: connectedSelfName()
            ?: activeSessionResidentName.trim().takeIf { it.isNotEmpty() }
    } ?: return ""
    return SavedAccountProfile.normalizedIdentity(grid, name)
}

internal fun ViewerHost.activePrimaryCanonicalCompanionScopeImpl(): String {
    if (!isLindenSessionActiveOrReconnecting()) {
        return ""
    }
    val connectedOrConnecting = session.state.value != ConnectionState.DISCONNECTED
    val activeKey = activeSessionGridKey.trim()
    val primaryGrid = if (connectedOrConnecting) {
        retainedGrid?.takeIf { activeKey.isEmpty() || it.key.equals(activeKey, ignoreCase = true) }
            ?: activeKey.takeIf { it.isNotEmpty() }?.let { Grid.byKey(it, customGrids.value) }
            ?: retainedGrid
            ?: resolveActiveGrid()
    } else {
        retainedGrid
            ?: activeKey.takeIf { it.isNotEmpty() }?.let { Grid.byKey(it, customGrids.value) }
            ?: resolveActiveGrid()
    }
    val primaryName = if (connectedOrConnecting) {
        activeSessionResidentName.trim().takeIf { it.isNotEmpty() }
            ?: connectedSelfName()
            ?: retainedName.trim().takeIf { it.isNotEmpty() }
    } else {
        retainedName.trim().takeIf { it.isNotEmpty() }
            ?: connectedSelfName()
            ?: activeSessionResidentName.trim().takeIf { it.isNotEmpty() }
    } ?: return ""
    return companionCanonicalAccountScope(primaryGrid, primaryName)
}

internal fun ViewerHost.syncFavoriteLandmarkOrderFromPrefsImpl() {
    val (grid, name) = activeGridAndResident()
    val persisted = prefs.loadFavoriteLandmarkOrder(grid, name)
    session.setFavoriteLandmarkOrder(persisted)
}

internal fun ViewerHost.syncUserProtectedFoldersFromPrefsImpl() {
    val accountScope = activeAccountKey()
    val persisted = prefs.loadProtectedFolderIds(accountScope)
    session.setUserProtectedFolderIds(persisted)
}

internal fun ViewerHost.setFolderProtectedImpl(folderId: UUID, protected: Boolean): Boolean {
    val inv = session.inventory.value
    if (protected && !inv.canToggleUserProtection(folderId)) {
        return inv.isUserProtectedFolder(folderId)
    }
    val accountScope = activeAccountKey()
    val updated = LinkedHashSet(prefs.loadProtectedFolderIds(accountScope))
    if (protected) {
        val _ = updated.add(folderId)
    } else {
        val _ = updated.remove(folderId)
    }
    val normalized = updated.filterTo(LinkedHashSet()) { id ->
        !inv.isSystemProtectedFolder(id)
    }
    prefs.saveProtectedFolderIds(accountScope, normalized)
    session.setUserProtectedFolderIds(normalized)
    return folderId in normalized
}

internal fun ViewerHost.saveFavoriteLandmarkOrderImpl(orderedIds: List<UUID>) {
    val (grid, name) = activeGridAndResident()
    val normalized = orderedIds.distinct()
    prefs.saveFavoriteLandmarkOrder(grid, name, normalized)
    session.setFavoriteLandmarkOrder(normalized)
}

internal fun ViewerHost.moveFavoriteLandmarkImpl(itemId: UUID, delta: Int): Boolean {
    val currentIds = session.favoriteLandmarks.value.map { it.id }
    val updated = PlacesFavoriteReorderLogic.reorderFavoriteIds(currentIds, itemId, delta)
    if (updated == currentIds) return false
    saveFavoriteLandmarkOrder(updated)
    return true
}

internal fun ViewerHost.refreshOutfitLookbookStateImpl(syncAppSearch: Boolean = true) {
    val accountScope = activeAccountKey()
    pinnedOutfitIds.value = outfitLookbookStore.loadPinnedIds(accountScope)
    outfitTagsByFolder.value = outfitLookbookStore.loadOutfitTags(accountScope)
    outfitColorsByFolder.value = outfitLookbookStore.loadOutfitDominantColors(accountScope)
    outfitWearHistoryByFolder.value = outfitLookbookStore.loadOutfitWearHistory(accountScope)
    outfitThumbnailRevision.value += 1L
    if (syncAppSearch) {
        scheduleAppSearchOutfitsSync(accountScope)
    }
}

internal fun ViewerHost.togglePinnedOutfitImpl(folderId: UUID): Boolean {
    val accountScope = activeAccountKey()
    val updated = outfitLookbookStore.togglePinned(accountScope, folderId)
    pinnedOutfitIds.value = updated
    scheduleAppSearchOutfitsSync(accountScope)
    return folderId in updated
}

internal fun ViewerHost.saveOutfitTagsImpl(
    folderId: UUID,
    tags: List<OutfitTag>,
    fallbackName: String? = null,
) {
    val accountScope = activeAccountKey()
    val saved = outfitLookbookStore.saveOutfitTags(
        accountScope = accountScope,
        folderId = folderId,
        tags = tags,
        fallbackName = fallbackName,
    )
    outfitTagsByFolder.value = if (saved.isEmpty()) {
        outfitTagsByFolder.value - folderId
    } else {
        outfitTagsByFolder.value + (folderId to saved)
    }
    scheduleAppSearchOutfitsSync(accountScope)
}

internal fun ViewerHost.updateOutfitDominantColorsInMemoryImpl(
    folderId: UUID,
    colors: List<Int>,
) {
    val normalized = OutfitColorPalette.normalizeSwatches(colors)
    if (normalized.isEmpty()) return
    if (outfitColorsByFolder.value[folderId] == normalized) return
    outfitColorsByFolder.value = outfitColorsByFolder.value + (folderId to normalized)
}

internal fun ViewerHost.recordOutfitWearImpl(
    folderId: UUID,
    fallbackName: String? = null,
    wornAtMs: Long = System.currentTimeMillis(),
) {
    val accountScope = activeAccountKey()
    val resolvedName = fallbackName?.trim()?.takeIf { it.isNotEmpty() }
        ?: session.inventory.value.folders[folderId]?.name
    val updated = outfitLookbookStore.recordOutfitWear(
        accountScope = accountScope,
        folderId = folderId,
        fallbackName = resolvedName,
        wornAtMs = wornAtMs,
    )
    outfitWearHistoryByFolder.value = outfitWearHistoryByFolder.value + (folderId to updated)
}

internal fun ViewerHost.formatOutfitActionOutcome(
    result: OutfitActionResult,
    context: Context = app,
): FormattedOutfitActionOutcome {
    val localizedContext = LocalizedContextProvider.wrap(context)
    return InventoryActionLogic.formatOutfitActionOutcome(
        context = localizedContext,
        result = result,
        fallbackErrorMessage = ViewerHostBridge.getString(
            localizedContext,
            ViewerHostStringKey.OUTFITS_ACTION_FAILED,
        ),
    ) { ok -> ok.toUserMessage() }
}

internal suspend fun ViewerHost.wearOutfitFolderWithHistory(
    folderId: UUID,
    replace: Boolean,
    wearOutfit: suspend (UUID, Boolean) -> OutfitActionResult = { id, shouldReplace ->
        session.wearOutfitFolderResult(folderId = id, replace = shouldReplace)
    },
): OutfitActionResult {
    val result = wearOutfit(folderId, replace)
    if (result.isSuccess) {
        recordOutfitWear(
            folderId = folderId,
            fallbackName = session.inventory.value.folders[folderId]?.name,
        )
    }
    return result
}

internal suspend fun ViewerHost.wearOutfitFolderAndHandleOutcome(
    folderId: UUID,
    replace: Boolean,
    context: Context = app,
    wearOutfit: suspend (UUID, Boolean) -> OutfitActionResult = { id, shouldReplace ->
        session.wearOutfitFolderResult(folderId = id, replace = shouldReplace)
    },
): OutfitActionResult {
    val result = wearOutfitFolderWithHistory(
        folderId = folderId,
        replace = replace,
        wearOutfit = wearOutfit,
    )
    currentCoroutineContext().ensureActive()
    if (!result.isSuccess && !result.noticeAlreadyEmitted) {
        val outcome = formatOutfitActionOutcome(result = result, context = context)
        if (outcome.isError && outcome.message.isNotBlank()) {
            session.postErrorNotice(
                message = outcome.message,
                expectedUserError = true,
            )
        }
    }
    return result
}

internal fun ViewerHost.saveOutfitThumbnailImpl(
    folderId: UUID,
    bitmap: android.graphics.Bitmap,
    overriddenRemoteAssetId: UUID? = null,
): Boolean {
    val accountScope = activeAccountKey()
    val fallbackName = session.inventory.value.folders[folderId]?.name
    val ok = outfitLookbookStore.saveThumbnail(
        accountScope = accountScope,
        folderId = folderId,
        source = bitmap,
        overriddenRemoteAssetId = overriddenRemoteAssetId,
        fallbackName = fallbackName,
    )
    if (ok) {
        val colors = outfitLookbookStore.loadOutfitDominantColors(accountScope)[folderId]
        if (!colors.isNullOrEmpty()) {
            outfitColorsByFolder.value = outfitColorsByFolder.value + (folderId to colors)
        }
        outfitThumbnailRevision.value += 1L
    }
    return ok
}

internal fun ViewerHost.saveSyncedOutfitThumbnailImpl(
    folderId: UUID,
    assetId: UUID,
    bitmap: android.graphics.Bitmap,
): Boolean {
    val accountScope = activeAccountKey()
    val fallbackName = session.inventory.value.folders[folderId]?.name
    val ok = outfitLookbookStore.saveSyncedThumbnail(
        accountScope = accountScope,
        folderId = folderId,
        assetId = assetId,
        source = bitmap,
        fallbackName = fallbackName,
    )
    if (ok) {
        val colors = outfitLookbookStore.loadOutfitDominantColors(accountScope)[folderId]
        if (!colors.isNullOrEmpty()) {
            outfitColorsByFolder.value = outfitColorsByFolder.value + (folderId to colors)
        }
        outfitThumbnailRevision.value += 1L
    }
    return ok
}

internal fun ViewerHost.deleteOutfitThumbnailImpl(folderId: UUID): Boolean {
    val deleted = outfitLookbookStore.deleteThumbnail(activeAccountKey(), folderId)
    outfitThumbnailRevision.value += 1L
    return deleted
}

internal fun ViewerHost.captureOutfitAppearanceSnapshotImpl(
    folderId: UUID,
    accountScope: String? = null,
    canonicalGridKey: String? = null,
    expectedEpoch: OutfitLookbookStore.WriteEpoch? = null,
): Boolean {
    val selfId = session.selfId ?: return false
    val selfAvatar = session.scene.findByFullId(selfId) ?: return false
    val appearance = session.scene.avatarAppearance(selfId)
    val resolvedScope: String
    val resolvedGridKey: String
    val explicitScope = accountScope?.trim()?.takeIf { it.isNotEmpty() }
    val explicitGridKey = canonicalGridKey?.trim()?.takeIf { it.isNotEmpty() }
    if (explicitScope != null && explicitGridKey != null) {
        resolvedScope = explicitScope
        resolvedGridKey = explicitGridKey
    } else {
        val activeScope = resolveActiveLookbookScopeOrNull() ?: return false
        resolvedScope = explicitScope ?: activeScope.first
        resolvedGridKey = explicitGridKey ?: activeScope.second
    }
    val snapshot = OutfitAppearanceSnapshot.captureFromScene(
        folderId = folderId,
        gridKey = resolvedGridKey,
        selfAvatar = selfAvatar,
        appearance = appearance,
        scene = session.scene,
        legacyMaterialLookup = legacyMaterials::peek,
    ) ?: return false
    val ok = outfitLookbookStore.saveAppearanceSnapshot(
        accountScope = resolvedScope,
        snapshot = snapshot,
        expectedEpoch = expectedEpoch,
    )
    if (ok) {
        outfitThumbnailRevision.value += 1L
    }
    return ok
}

internal fun ViewerHost.deleteOutfitLookbookEntryImpl(folderId: UUID) {
    val accountScope = activeAccountKey()
    pinnedOutfitIds.value = outfitLookbookStore.deleteOutfit(accountScope, folderId)
    outfitTagsByFolder.value = outfitTagsByFolder.value - folderId
    outfitColorsByFolder.value = outfitColorsByFolder.value - folderId
    outfitWearHistoryByFolder.value = outfitWearHistoryByFolder.value - folderId
    outfitThumbnailRevision.value += 1L
    scheduleAppSearchOutfitsSync(accountScope)
}

internal suspend fun ViewerHost.deleteOutfitLookbookEntriesAsyncImpl(folderIds: Collection<UUID>) {
    val targetIds = if (folderIds is Set<UUID>) folderIds else folderIds.toSet()
    if (targetIds.isEmpty()) return
    val accountScope = activeAccountKey()
    val updatedPinned = withContext(persistenceIoDispatcher) {
        outfitLookbookStore.deleteOutfits(accountScope, targetIds)
    }
    if (activeAccountKey() != accountScope) {
        return
    }
    pinnedOutfitIds.value = updatedPinned
    outfitTagsByFolder.value = outfitTagsByFolder.value - targetIds
    outfitColorsByFolder.value = outfitColorsByFolder.value - targetIds
    outfitWearHistoryByFolder.value = outfitWearHistoryByFolder.value - targetIds
    outfitThumbnailRevision.value += 1L
    scheduleAppSearchOutfitsSync(accountScope)
}

internal fun ViewerHost.scheduleAppSearchLandmarksSync(
    accountScope: String = activeAccountKey(),
    gridKey: String = activeGridAndResident().first,
    residentName: String = activeGridAndResident().second,
    persistenceScope: SessionPersistenceScope?,
) = appSearchSyncController.scheduleLandmarksSync(
    accountScope = accountScope,
    gridKey = gridKey,
    residentName = residentName,
    persistenceScope = persistenceScope,
)

internal fun ViewerHost.scheduleAppSearchFriendsSync(
    accountScope: String = activeAccountKey(),
    friends: List<app.linkpoint.core.model.Friend> = session.friends.value,
    persistenceScope: SessionPersistenceScope?,
) = appSearchSyncController.scheduleFriendsSync(
    accountScope = accountScope,
    friends = friends,
    persistenceScope = persistenceScope,
)

internal fun ViewerHost.scheduleAppSearchFullAccountSync() = appSearchSyncController.scheduleFullAccountSync()

internal fun ViewerHost.cancelAppSearchFriendsSync(resetCache: Boolean) = appSearchSyncController.cancelAll(resetCache)

internal suspend fun ViewerHost.cancelAllPendingAppSearchSyncsAndJoin() = appSearchSyncController.cancelAllAndJoin()

internal suspend fun ViewerHost.cancelPendingAppSearchSyncsForGrid(gridCacheKey: String) = appSearchSyncController.cancelForGrid(gridCacheKey)

internal suspend fun ViewerHost.cancelPendingAppSearchSyncsForAccount(accountScope: String) = appSearchSyncController.cancelForAccount(accountScope)

internal fun ViewerHost.scheduleAppSearchClearAccount(accountScope: String) = appSearchSyncController.scheduleClearAccount(accountScope)

internal fun ViewerHost.reloadContactSetsImpl() {
    contactSetState.value = prefs.loadContactSets(activeAccountKey())
}

internal fun ViewerHost.setAvatarMarkColorImpl(avatarId: UUID, color: MiniMapMarkColor) {
    avatarMarkColors.value = avatarMarkColors.value + (avatarId to color)
}

internal fun ViewerHost.clearAvatarMarkColorImpl(avatarId: UUID) {
    if (avatarId !in avatarMarkColors.value) return
    avatarMarkColors.value = avatarMarkColors.value - avatarId
}

internal fun ViewerHost.clearAllAvatarMarkColorsImpl() {
    if (avatarMarkColors.value.isEmpty()) return
    avatarMarkColors.value = emptyMap()
}

internal fun ViewerHost.restoreAvatarMarkColorsImpl(snapshot: Map<UUID, MiniMapMarkColor>) {
    if (snapshot.isEmpty()) return
    avatarMarkColors.value = snapshot + avatarMarkColors.value
}

private class RecentPeopleLifecycleState {
    var hydratedAccountScope: String? = null
    var hydratingAccountScope: String? = null
    var hydrationJob: Job? = null
    var openPanelCount: Int = 0
}

private val recentPeopleLifecycleStatesLock = Any()
private val recentPeopleLifecycleStates = WeakHashMap<ViewerHost, RecentPeopleLifecycleState>()

private fun ViewerHost.recentPeopleLifecycleState(): RecentPeopleLifecycleState = synchronized(recentPeopleLifecycleStatesLock) {
    recentPeopleLifecycleStates.getOrPut(this) { RecentPeopleLifecycleState() }
}

internal fun ViewerHost.bindRecentPeopleAccount(accountScope: String) {
    val normalized = accountScope.trim()
    val lifecycle = recentPeopleLifecycleState()
    val changed = synchronized(recentPeoplePersistenceLock) {
        val accountChanged = recentPeopleBoundAccountScope != normalized
        recentPeopleBoundAccountScope = normalized.ifEmpty { null }
        lifecycle.hydrationJob?.cancel()
        lifecycle.hydrationJob = null
        lifecycle.hydratingAccountScope = null
        if (accountChanged || normalized.isEmpty()) {
            lifecycle.hydratedAccountScope = null
            lastPersistedRecentAccountScope = null
            lastPersistedRecentPeople = null
            true
        } else {
            false
        }
    }
    if (changed) {
        session.clearRecentPeople()
    }
}

internal fun ViewerHost.ensureRecentPeopleHydratedImpl(accountScope: String = activeAccountKey()) {
    val normalized = accountScope.trim()
    val lifecycle = recentPeopleLifecycleState()
    synchronized(recentPeoplePersistenceLock) {
        val targetScope = normalized.ifEmpty { recentPeopleBoundAccountScope.orEmpty() }
        if (targetScope.isEmpty()) return
        if (recentPeopleBoundAccountScope == null) {
            recentPeopleBoundAccountScope = targetScope
        }
        if (recentPeopleBoundAccountScope != targetScope) return
        if (lifecycle.hydratedAccountScope == targetScope) return
        if (lifecycle.hydrationJob?.isActive == true && lifecycle.hydratingAccountScope == targetScope) return
        lifecycle.hydrationJob?.cancel()
        lifecycle.hydratingAccountScope = targetScope
        lifecycle.hydrationJob = scope.launch(persistenceIoDispatcher) {
            val loaded = prefs.loadRecentPeople(targetScope)
            val merged = synchronized(recentPeoplePersistenceLock) {
                if (recentPeopleBoundAccountScope != targetScope || lifecycle.hydratingAccountScope != targetScope) {
                    null
                } else {
                    // Merge instead of replacing: entries recorded (or seeded)
                    // before this async hydration completes must not be lost
                    // when the persisted list is empty or stale. Newer
                    // lastSeenAtMs wins per id, mirroring
                    // persistRecentPeopleIfChanged's pre-hydration merge.
                    val mergedById = LinkedHashMap<UUID, RecentPerson>(loaded.size + session.recentPeople.value.size)
                    for (item in loaded) {
                        mergedById[item.id] = item
                    }
                    for (item in session.recentPeople.value) {
                        val existing = mergedById[item.id]
                        if (existing == null || item.lastSeenAtMs >= existing.lastSeenAtMs) {
                            mergedById[item.id] = item
                        }
                    }
                    val mergedEntries = mergedById.values
                        .sortedByDescending { it.lastSeenAtMs }
                        .take(RecentPeopleTracker.MAX_ENTRIES)
                    lifecycle.hydratedAccountScope = targetScope
                    lifecycle.hydratingAccountScope = null
                    lifecycle.hydrationJob = null
                    lastPersistedRecentAccountScope = targetScope
                    lastPersistedRecentPeople = mergedEntries
                    mergedEntries
                }
            }
            if (merged != null) {
                session.hydrateRecentPeople(merged)
            }
        }
    }
}

internal fun ViewerHost.onRecentPeoplePanelOpenedImpl() {
    val lifecycle = recentPeopleLifecycleState()
    synchronized(recentPeoplePersistenceLock) {
        lifecycle.openPanelCount += 1
    }
    ensureRecentPeopleHydratedImpl()
}

internal fun ViewerHost.onRecentPeoplePanelClosedImpl() {
    val lifecycle = recentPeopleLifecycleState()
    synchronized(recentPeoplePersistenceLock) {
        if (lifecycle.openPanelCount > 0) {
            lifecycle.openPanelCount -= 1
        }
    }
}

internal fun ViewerHost.trimRecentPeopleMemory(tier: MemoryTrimTier) {
    val lifecycle = recentPeopleLifecycleState()
    val shouldClearSession = synchronized(recentPeoplePersistenceLock) {
        lastPersistedRecentAccountScope = null
        lastPersistedRecentPeople = null
        if (tier.isAggressive && lifecycle.openPanelCount == 0) {
            lifecycle.hydrationJob?.cancel()
            lifecycle.hydrationJob = null
            lifecycle.hydratingAccountScope = null
            lifecycle.hydratedAccountScope = null
            true
        } else {
            false
        }
    }
    if (shouldClearSession) {
        session.clearRecentPeople()
    }
}

internal fun ViewerHost.resetRecentPeopleLifecycleState() {
    val lifecycle = recentPeopleLifecycleState()
    synchronized(recentPeoplePersistenceLock) {
        lifecycle.hydrationJob?.cancel()
        lifecycle.hydrationJob = null
        lifecycle.hydratingAccountScope = null
        lifecycle.hydratedAccountScope = null
        recentPeopleBoundAccountScope = null
        lastPersistedRecentAccountScope = null
        lastPersistedRecentPeople = null
    }
}

internal fun ViewerHost.reloadRecentPeopleImpl() {
    hydrateRecentPeopleForAccount(activeAccountKey())
}

internal fun ViewerHost.hydrateRecentPeopleForAccount(accountScope: String) {
    val normalized = accountScope.trim()
    val lifecycle = recentPeopleLifecycleState()
    val loaded = prefs.loadRecentPeople(normalized)
    synchronized(recentPeoplePersistenceLock) {
        lifecycle.hydrationJob?.cancel()
        lifecycle.hydrationJob = null
        lifecycle.hydratingAccountScope = null
        lifecycle.hydratedAccountScope = normalized
        recentPeopleBoundAccountScope = normalized
        lastPersistedRecentAccountScope = normalized
        lastPersistedRecentPeople = loaded
    }
    session.hydrateRecentPeople(loaded)
}

internal fun ViewerHost.persistRecentPeopleIfChanged(
    accountScope: String,
    entries: List<app.linkpoint.core.RecentPerson>,
) {
    if (session.state.value != ConnectionState.CONNECTED || session.isTearingDown) {
        return
    }
    val lifecycle = recentPeopleLifecycleState()
    val action = synchronized(recentPeoplePersistenceLock) {
        if (recentPeopleBoundAccountScope != accountScope) {
            0
        } else if (lifecycle.hydratedAccountScope != accountScope) {
            if (entries.isEmpty()) 0 else 2
        } else if (lastPersistedRecentAccountScope == accountScope && lastPersistedRecentPeople == entries) {
            0
        } else {
            lastPersistedRecentAccountScope = accountScope
            lastPersistedRecentPeople = entries
            1
        }
    }
    when (action) {
        1 -> prefs.saveRecentPeople(accountScope, entries)

        2 -> {
            val _ = scope.launch(persistenceIoDispatcher) {
                val persisted = prefs.loadRecentPeople(accountScope)
                val mergedById = LinkedHashMap<UUID, RecentPerson>(persisted.size + entries.size)
                for (item in persisted) {
                    mergedById[item.id] = item
                }
                for (item in entries) {
                    val existing = mergedById[item.id]
                    if (existing == null || item.lastSeenAtMs >= existing.lastSeenAtMs) {
                        mergedById[item.id] = item
                    }
                }
                val merged = mergedById.values
                    .sortedByDescending { it.lastSeenAtMs }
                    .take(RecentPeopleTracker.MAX_ENTRIES)
                val shouldSaveAndApply = synchronized(recentPeoplePersistenceLock) {
                    if (recentPeopleBoundAccountScope != accountScope) {
                        false
                    } else {
                        lifecycle.hydratedAccountScope = accountScope
                        lifecycle.hydratingAccountScope = null
                        lastPersistedRecentAccountScope = accountScope
                        lastPersistedRecentPeople = merged
                        true
                    }
                }
                if (shouldSaveAndApply) {
                    prefs.saveRecentPeople(accountScope, merged)
                    session.hydrateRecentPeople(merged)
                }
            }
        }
    }
}

internal fun ViewerHost.clearInMemoryRecentPeopleForPurgedStorage() {
    val lifecycle = recentPeopleLifecycleState()
    synchronized(recentPeoplePersistenceLock) {
        lifecycle.hydrationJob?.cancel()
        lifecycle.hydrationJob = null
        lifecycle.hydratingAccountScope = null
        val boundScope = recentPeopleBoundAccountScope
        if (boundScope != null) {
            lifecycle.hydratedAccountScope = boundScope
            lastPersistedRecentAccountScope = boundScope
            lastPersistedRecentPeople = emptyList()
        } else {
            lifecycle.hydratedAccountScope = null
            lastPersistedRecentAccountScope = null
            lastPersistedRecentPeople = null
        }
    }
    session.clearRecentPeople()
}

internal fun ViewerHost.clearRecentPeopleImpl() {
    val accountScope = activeAccountKey()
    val lifecycle = recentPeopleLifecycleState()
    synchronized(recentPeoplePersistenceLock) {
        lifecycle.hydrationJob?.cancel()
        lifecycle.hydrationJob = null
        lifecycle.hydratingAccountScope = null
        if (recentPeopleBoundAccountScope == accountScope) {
            lifecycle.hydratedAccountScope = accountScope
            lastPersistedRecentAccountScope = accountScope
            lastPersistedRecentPeople = emptyList()
        } else {
            lifecycle.hydratedAccountScope = null
            lastPersistedRecentAccountScope = null
            lastPersistedRecentPeople = null
        }
    }
    session.clearRecentPeople()
    prefs.clearRecentPeople(accountScope)
}

internal fun ViewerHost.resolveContactSetImpl(
    residentId: UUID?,
    isBlocked: Boolean = false,
): ResolvedContactSetInfo = ContactSets.resolve(
    state = contactSetState.value,
    residentId = residentId,
    isBlocked = isBlocked,
)

internal fun ViewerHost.updateContactSetsStateImpl(transform: (ContactSetState) -> ContactSetState) {
    val current = contactSetState.value
    val updated = transform(current)
    if (updated == current) return
    contactSetState.value = updated
    prefs.saveContactSets(activeAccountKey(), updated)
}

internal fun ViewerHost.createContactSetImpl(
    name: String,
    colorArgb: Long = ContactSets.DEFAULT_COLOR_ARGB,
    notifyPresence: Boolean = true,
    sortByOnline: Boolean = true,
    memberIds: Collection<UUID> = emptyList(),
) {
    updateContactSetsState { state ->
        ContactSets.createSet(
            state = state,
            name = name,
            colorArgb = colorArgb,
            notifyPresence = notifyPresence,
            sortByOnline = sortByOnline,
            memberIds = memberIds,
        )
    }
}

internal fun ViewerHost.updateContactSetImpl(
    setId: String,
    name: String,
    colorArgb: Long,
    notifyPresence: Boolean,
    sortByOnline: Boolean,
) {
    updateContactSetsState { state ->
        ContactSets.updateSet(
            state = state,
            setId = setId,
            name = name,
            colorArgb = colorArgb,
            notifyPresence = notifyPresence,
            sortByOnline = sortByOnline,
        )
    }
}

internal fun ViewerHost.deleteContactSetImpl(setId: String) {
    updateContactSetsState { state -> ContactSets.deleteSet(state, setId) }
}

internal fun ViewerHost.setContactSetMembershipImpl(
    setId: String,
    residentId: UUID,
    isMember: Boolean,
) {
    updateContactSetsState { state ->
        ContactSets.setMembership(state, setId, residentId, isMember)
    }
}

internal fun ViewerHost.setContactSetMembersImpl(
    setId: String,
    memberIds: Collection<UUID>,
) {
    updateContactSetsState { state ->
        ContactSets.setMembers(state, setId, memberIds)
    }
}

internal fun ViewerHost.setContactAliasImpl(
    residentId: UUID,
    alias: String?,
) {
    updateContactSetsState { state ->
        ContactSets.setAlias(state, residentId, alias)
    }
}

internal fun ViewerHost.startTeleportRallyImpl(
    title: String,
    onlineTargets: List<Pair<UUID, String>>,
    offlineTargets: List<Pair<UUID, String>> = emptyList(),
    message: String = "Join me",
    sendOfflineSlurl: Boolean = false,
    onComplete: ((sentCount: Int) -> Unit)? = null,
) = teleportRallyController.startTeleportRally(
    title = title,
    onlineTargets = onlineTargets,
    offlineTargets = offlineTargets,
    message = message,
    sendOfflineSlurl = sendOfflineSlurl,
    onComplete = onComplete,
)

internal suspend fun ViewerHost.captureOutfitCandidateBitmapImpl(): android.graphics.Bitmap? {
    val liveSnap = try {
        activeWorldCaptureHook?.invoke(false, true, false)?.snapshot
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        val _ = runCatching {
            android.util.Log.w(
                "ViewerHost",
                "Failed to capture live outfit candidate snapshot; falling back to cached snapshot: ${t.message ?: t::class.java.simpleName}",
                t,
            )
        }
        null
    }
    if (liveSnap != null) {
        lastCapturedSnapshot.value = liveSnap
    }
    val snapshot = liveSnap ?: lastCapturedSnapshot.value ?: return null
    return withContext(Dispatchers.Default) {
        val decoded = BoundedBitmapDecoder.decodeByteArray(
            bytes = snapshot.jpegBytes,
            maxWidthPx = OutfitLookbookStore.MAX_THUMB_WIDTH,
            maxHeightPx = OutfitLookbookStore.MAX_THUMB_HEIGHT,
            preserveMinimumResolution = true,
        ) ?: return@withContext null
        val scaled = OutfitLookbookStore.downscaleThumbnail(decoded)
        if (scaled !== decoded && !decoded.isRecycled) {
            decoded.recycle()
        }
        scaled
    }
}

internal fun ViewerHost.legacyActiveAccountKeyImpl(): String {
    val (grid, name) = activeGridAndResident()
    return "${grid}_$name"
}

internal fun ViewerHost.activeAccountLabelImpl(): String = connectedSelfName() ?: prefs.rememberedName.ifBlank { "Resident" }

internal fun ViewerHost.setChatLogsEnabledImpl(enabled: Boolean) {
    prefs.chatLogsEnabled = enabled
    chatLogsEnabled.value = enabled
}

internal fun ViewerHost.launchLocalChatHistoryHydration(
    persistenceScope: SessionPersistenceScope,
    selfId: UUID,
    includeGroupChat: Boolean = true,
) {
    val accountKey = persistenceScope.accountKey
    val legacyAccount = persistenceScope.legacyAccountKey
    chatHydrationJob?.cancel()
    chatHydrationJob = scope.launch(persistenceIoDispatcher) {
        if (session.state.value != ConnectionState.CONNECTED ||
            session.selfId != selfId ||
            !isPersistenceScopeActive(persistenceScope)
        ) {
            return@launch
        }
        chatLogStore.migrateLegacyAccountIfNeeded(accountKey, legacyAccount)
        val recent = chatLogStore.loadRecentByChannel(accountKey)
        if (session.state.value != ConnectionState.CONNECTED ||
            session.selfId != selfId ||
            !isPersistenceScopeActive(persistenceScope)
        ) {
            return@launch
        }
        if (recent.isEmpty()) {
            if (includeGroupChat) {
                groupChatHydratedForSession.set(true)
            }
            return@launch
        }
        // Pass liveEntries = emptyList() here so session.hydrateChatHistory performs the single
        // atomic one-for-one live deduplication pass inside _chat.update (avoiding double
        // consumption of repeated historical IMs within the 120s window).
        val residentFallback = ViewerHostBridge.getString(
            LocalizedContextProvider.wrap(app),
            ViewerHostStringKey.NOTIF_FALLBACK_RESIDENT,
        )
        val hydrated = ChatHistoryHydrator.hydrate(
            recordsByChannel = recent,
            selfId = selfId,
            knownNames = session.knownNames.value,
            friends = session.friends.value,
            serverDmByPeer = emptyMap(),
            liveEntries = emptyList(),
            residentFallback = residentFallback,
        )
        if (coroutineContext[Job]?.isActive != true ||
            session.state.value != ConnectionState.CONNECTED ||
            session.selfId != selfId ||
            !isPersistenceScopeActive(persistenceScope)
        ) {
            return@launch
        }
        if (hydrated.chatEntries.isNotEmpty()) {
            session.hydrateChatHistory(hydrated.chatEntries)
        }
        if (includeGroupChat && groupChatHydratedForSession.compareAndSet(false, true)) {
            if (hydrated.groupEntries.isNotEmpty()) {
                session.hydrateGroupChatHistory(hydrated.groupEntries)
            }
        }
    }
}

internal fun ViewerHost.setServerDmHistorySyncEnabledImpl(enabled: Boolean) {
    prefs.serverDmHistorySyncEnabled = enabled
    serverDmHistorySyncEnabled.value = enabled
    session.setServerDmSyncEnabled(enabled)
    if (!enabled && chatLogsEnabled.value && session.state.value == ConnectionState.CONNECTED) {
        val selfId = session.selfId
        val persistenceScope = connectedPersistenceScope()
        if (selfId != null && persistenceScope != null) {
            launchLocalChatHistoryHydration(
                persistenceScope = persistenceScope,
                selfId = selfId,
                includeGroupChat = !groupChatHydratedForSession.get(),
            )
        }
    }
}

// ---- On-Device ML Kit Chat Translation -----------------------------------------------------

internal fun ViewerHost.setChatTranslationTargetLanguageImpl(languageCode: String) {
    val normalized = SupportedTranslationLanguages.normalizeCode(languageCode) ?: "en"
    prefs.chatTranslationTargetLanguage = normalized
    chatTranslationFollowsAppLanguage.value = false
    chatTranslationTargetLanguage.value = normalized
}

internal fun ViewerHost.setChatTranslationTargetLanguageFollowAppImpl() {
    prefs.clearChatTranslationTargetLanguageOverride()
    chatTranslationFollowsAppLanguage.value = true
    chatTranslationTargetLanguage.value = prefs.resolveChatTranslationTargetLanguage(app)
}

internal fun ViewerHost.setChatTranslationLocalAutoImpl(enabled: Boolean) {
    prefs.chatTranslationLocalAuto = enabled
    chatTranslationLocalAuto.value = enabled
}

internal fun ViewerHost.setChatTranslationThreadAutoImpl(
    threadId: String,
    enabled: Boolean,
) {
    val updated = if (enabled) {
        chatTranslationAutoThreadIds.value + threadId
    } else {
        chatTranslationAutoThreadIds.value - threadId
    }
    prefs.chatTranslationAutoThreadIds = updated
    chatTranslationAutoThreadIds.value = updated
}

internal fun ViewerHost.toggleChatTranslationThreadAutoImpl(threadId: String) {
    setChatTranslationThreadAuto(threadId, threadId !in chatTranslationAutoThreadIds.value)
}

// ---- On-Device AI Catch-Up Digests & Smart Replies -----------------------------------------

internal fun ViewerHost.setChatAiDigestEnabledImpl(enabled: Boolean) {
    prefs.chatAiDigestEnabled = enabled
    chatAiDigestEnabled.value = enabled
    if (!enabled) {
        chatIntelligenceController.resetSessionState()
    }
}

internal fun ViewerHost.setChatAiSmartReplyEnabledImpl(enabled: Boolean) {
    prefs.chatAiSmartReplyEnabled = enabled
    chatAiSmartReplyEnabled.value = enabled
}

internal fun ViewerHost.setChatAiSmartReplyAutoSendImpl(autoSend: Boolean) {
    prefs.chatAiSmartReplyAutoSend = autoSend
    chatAiSmartReplyAutoSend.value = autoSend
}

internal fun ViewerHost.setChatAiDigestUnreadThresholdImpl(threshold: Int) {
    val clamped = threshold.coerceIn(
        UnreadSliceCapture.MIN_UNREAD_THRESHOLD,
        UnreadSliceCapture.MAX_UNREAD_THRESHOLD,
    )
    prefs.chatAiDigestUnreadThreshold = clamped
    chatAiDigestUnreadThreshold.value = clamped
}

internal fun ViewerHost.setChatAiWifiOnlyImpl(wifiOnly: Boolean) {
    prefs.chatAiWifiOnly = wifiOnly
    chatAiWifiOnly.value = wifiOnly
}

internal fun ViewerHost.setChatAiThreadOptOutImpl(threadKey: String, optedOut: Boolean) {
    val updated = if (optedOut) {
        chatAiOptOutThreadIds.value + threadKey
    } else {
        chatAiOptOutThreadIds.value - threadKey
    }
    prefs.chatAiOptOutThreadIds = updated
    chatAiOptOutThreadIds.value = updated
    if (optedOut) {
        chatIntelligenceController.cancelThreadJobs(threadKey, clearState = true)
    }
}

internal fun ViewerHost.toggleChatAiThreadOptOutImpl(threadKey: String) {
    setChatAiThreadOptOut(threadKey, threadKey !in chatAiOptOutThreadIds.value)
}

internal fun ViewerHost.clearAllChatAiThreadOptOutsImpl() {
    prefs.chatAiOptOutThreadIds = emptySet()
    chatAiOptOutThreadIds.value = emptySet()
}

internal fun ViewerHost.silenceGroupImpl(
    groupId: UUID,
    duration: GroupSilenceDuration,
    nowMs: Long = System.currentTimeMillis(),
) {
    synchronized(groupChatSilenceLock) {
        val pruned = _groupNotificationRules.value.pruneExpired(nowMs)
        val existing = pruned.ruleFor(groupId)
        val next = when (duration) {
            GroupSilenceDuration.UNTIL_RELOG -> {
                val updatedRule = existing.copy(
                    deliveryMode = if (existing.deliveryMode == GroupNotificationDeliveryMode.MUTED) {
                        GroupNotificationDeliveryMode.ALL
                    } else {
                        existing.deliveryMode
                    },
                    snoozedUntilMs = null,
                ).normalized(nowMs)
                val nextPersisted = if (updatedRule.isDefault()) {
                    pruned.persisted - groupId
                } else {
                    pruned.persisted + (groupId to updatedRule)
                }
                prefs.saveGroupNotificationRules(nextPersisted, nowMs = nowMs)
                GroupNotificationRulesState(
                    persisted = nextPersisted,
                    untilRelog = pruned.untilRelog + groupId,
                )
            }

            GroupSilenceDuration.INDEFINITE -> {
                val updatedRule = existing.copy(
                    deliveryMode = GroupNotificationDeliveryMode.MUTED,
                    snoozedUntilMs = null,
                ).normalized(nowMs)
                val nextPersisted = pruned.persisted + (groupId to updatedRule)
                prefs.saveGroupNotificationRules(nextPersisted, nowMs = nowMs)
                GroupNotificationRulesState(
                    persisted = nextPersisted,
                    untilRelog = pruned.untilRelog - groupId,
                )
            }

            GroupSilenceDuration.FIFTEEN_MINUTES,
            GroupSilenceDuration.ONE_HOUR,
            -> {
                val durationMs = duration.durationMs ?: 0L
                val updatedRule = existing.copy(
                    deliveryMode = if (existing.deliveryMode == GroupNotificationDeliveryMode.MUTED) {
                        GroupNotificationDeliveryMode.ALL
                    } else {
                        existing.deliveryMode
                    },
                    snoozedUntilMs = nowMs + durationMs,
                ).normalized(nowMs)
                val nextPersisted = pruned.persisted + (groupId to updatedRule)
                prefs.saveGroupNotificationRules(nextPersisted, nowMs = nowMs)
                GroupNotificationRulesState(
                    persisted = nextPersisted,
                    untilRelog = pruned.untilRelog - groupId,
                )
            }
        }
        _groupNotificationRules.value = next
        _groupChatSilence.value = next.toLegacySilenceState(nowMs)
    }
    companionAlertFilterPolicy.invalidateGroupMuteRules(prefs.resolveGridScope(activeGridCacheKey.value))
    backgroundNotifications.clearGroupChat(groupId)
    session.refreshChatUnreadState()
}

internal fun ViewerHost.unmuteGroupImpl(
    groupId: UUID,
    nowMs: Long = System.currentTimeMillis(),
) {
    synchronized(groupChatSilenceLock) {
        val pruned = _groupNotificationRules.value.pruneExpired(nowMs)
        val existing = pruned.ruleFor(groupId)
        val updatedRule = existing.copy(
            deliveryMode = if (existing.deliveryMode == GroupNotificationDeliveryMode.MUTED) {
                GroupNotificationDeliveryMode.ALL
            } else {
                existing.deliveryMode
            },
            snoozedUntilMs = null,
        ).normalized(nowMs)
        val nextPersisted = if (updatedRule.isDefault()) {
            pruned.persisted - groupId
        } else {
            pruned.persisted + (groupId to updatedRule)
        }
        prefs.saveGroupNotificationRules(nextPersisted, nowMs = nowMs)
        val next = GroupNotificationRulesState(
            persisted = nextPersisted,
            untilRelog = pruned.untilRelog - groupId,
        )
        _groupNotificationRules.value = next
        _groupChatSilence.value = next.toLegacySilenceState(nowMs)
    }
    companionAlertFilterPolicy.invalidateGroupMuteRules(prefs.resolveGridScope(activeGridCacheKey.value))
    session.refreshChatUnreadState()
}

internal fun ViewerHost.updateGroupNotificationRuleImpl(
    groupId: UUID,
    rule: GroupNotificationRule,
    nowMs: Long = System.currentTimeMillis(),
) {
    synchronized(groupChatSilenceLock) {
        val pruned = _groupNotificationRules.value.pruneExpired(nowMs)
        val normalized = rule.normalized(nowMs)
        val nextPersisted = if (normalized.isDefault()) {
            pruned.persisted - groupId
        } else {
            pruned.persisted + (groupId to normalized)
        }
        prefs.saveGroupNotificationRules(nextPersisted, nowMs = nowMs)
        val nextUntilRelog = if (normalized.deliveryMode == GroupNotificationDeliveryMode.MUTED) {
            pruned.untilRelog - groupId
        } else {
            pruned.untilRelog
        }
        val next = GroupNotificationRulesState(
            persisted = nextPersisted,
            untilRelog = nextUntilRelog,
        )
        _groupNotificationRules.value = next
        _groupChatSilence.value = next.toLegacySilenceState(nowMs)
    }
    companionAlertFilterPolicy.invalidateGroupMuteRules(prefs.resolveGridScope(activeGridCacheKey.value))
    if (rule.deliveryMode == GroupNotificationDeliveryMode.MUTED) {
        backgroundNotifications.clearGroupChat(groupId)
    }
    session.refreshChatUnreadState()
}

internal fun ViewerHost.clearUntilRelogGroupSnoozesImpl() {
    val cleared = synchronized(groupChatSilenceLock) {
        val current = _groupNotificationRules.value
        if (current.untilRelog.isEmpty()) {
            false
        } else {
            val next = current.copy(untilRelog = emptySet())
            _groupNotificationRules.value = next
            _groupChatSilence.value = next.toLegacySilenceState()
            true
        }
    }
    if (cleared) {
        session.refreshChatUnreadState()
    }
}

internal fun ViewerHost.reloadPersistedGroupChatSilenceImpl(
    gridScope: String,
    clearUntilRelog: Boolean,
    nowMs: Long = System.currentTimeMillis(),
) {
    synchronized(groupChatSilenceLock) {
        val reloaded = prefs.loadGroupNotificationRules(gridScope = gridScope, nowMs = nowMs)
        val currentUntilRelog = if (clearUntilRelog) emptySet() else _groupNotificationRules.value.untilRelog
        val next = GroupNotificationRulesState(
            persisted = reloaded,
            untilRelog = currentUntilRelog,
        )
        _groupNotificationRules.value = next
        _groupChatSilence.value = next.toLegacySilenceState(nowMs)
    }
    companionAlertFilterPolicy.invalidateGroupMuteRules(prefs.resolveGridScope(gridScope))
    session.refreshChatUnreadState()
}

internal fun ViewerHost.setChatTranslationWifiOnlyImpl(wifiOnly: Boolean) {
    prefs.chatTranslationWifiOnly = wifiOnly
    chatTranslationWifiOnly.value = wifiOnly
}

internal fun ViewerHost.defaultChatLogDisplayWindowImpl(): Int = if (deviceTier == DeviceTier.CONSTRAINED) {
    ChatLogStore.CONSTRAINED_DISPLAY_WINDOW
} else {
    ChatLogStore.DEFAULT_DISPLAY_WINDOW
}

internal fun ViewerHost.captureChatLogAccountScopeImpl(): ChatLogAccountScope {
    val (grid, name) = activeGridAndResident()
    return ChatLogAccountScope(prefs.canonicalAccountScope(grid, name), "${grid}_$name", name)
}

internal suspend fun ViewerHost.loadChatLogWindowImpl(
    query: String = "",
    channelKey: String = ChatLogStore.CHANNEL_ALL,
    limit: Int = defaultChatLogDisplayWindow(),
    icOnly: Boolean = false,
    startTimestampMs: Long? = null,
    endTimestampMs: Long? = null,
    accountScope: ChatLogAccountScope = captureChatLogAccountScope(),
): ChatLogWindow = withContext(Dispatchers.IO) {
    chatLogStore.loadWindow(
        accountKey = accountScope.accountKey,
        query = query,
        channelKey = channelKey,
        limit = limit,
        legacyAccountKey = accountScope.legacyAccountKey,
        icOnly = icOnly,
        startTimestampMs = startTimestampMs,
        endTimestampMs = endTimestampMs,
    )
}

internal suspend fun ViewerHost.exportChatLogsToStreamImpl(
    output: java.io.OutputStream,
    query: String = "",
    channelKey: String = ChatLogStore.CHANNEL_ALL,
    channelLabel: String = "All Channels",
    icOnly: Boolean = false,
    startTimestampMs: Long? = null,
    endTimestampMs: Long? = null,
): Int = withContext(Dispatchers.IO) {
    chatLogStore.exportPlainText(
        accountKey = activeAccountKey(),
        output = output,
        accountLabel = activeAccountLabel(),
        query = query,
        channelKey = channelKey,
        channelLabel = channelLabel,
        legacyAccountKey = legacyActiveAccountKey(),
        icOnly = icOnly,
        startTimestampMs = startTimestampMs,
        endTimestampMs = endTimestampMs,
    )
}

internal suspend fun ViewerHost.exportChatLogsToStreamImpl(
    output: java.io.OutputStream,
    request: ChatLogExportRequest,
): Int = withContext(Dispatchers.IO) {
    request.write(chatLogStore, output, captureChatLogAccountScope())
}

internal suspend fun ViewerHost.clearChatLogsImpl(
    accountScope: ChatLogAccountScope = captureChatLogAccountScope(),
) = withContext(Dispatchers.IO) {
    check(accountScope == captureChatLogAccountScope()) { "Chat log account changed" }
    chatHydrationJob?.cancel()
    chatHydrationJob = null
    groupChatHydratedForSession.set(false)
    chatLogStore.clear(accountScope.accountKey, accountScope.legacyAccountKey)
    if (accountScope == captureChatLogAccountScope()) session.clearHistoricalChat()
}

internal fun ViewerHost.updateLindenSpendGuardrailsImpl(config: LindenSpendGuardrailConfig) {
    lindenLedger.updateSpendGuardrails(activeAccountKey(), config)
}

internal fun ViewerHost.updateLindenTransactionCategoryImpl(
    noticeId: Long,
    category: SpendCategory?,
) {
    lindenLedger.updateCategoryOverride(activeAccountKey(), noticeId, category)
}

internal suspend fun ViewerHost.clearLindenLedgerImpl() {
    lindenLedger.clearHistory(activeAccountKey())
}
