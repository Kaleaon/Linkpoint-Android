package app.linkpoint.viewer

import androidx.annotation.StringRes
import app.linkpoint.core.OutboundChatQueue
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.GridInfoClient
import app.linkpoint.core.mcp.McpAuditActor
import app.linkpoint.core.mcp.McpRoutineTriggerSource
import app.linkpoint.core.mcp.QuickRoutineRunner
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.tools.PairingPayload
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.core.tools.ViewerAgentVerb
import app.linkpoint.core.tools.ViewerUriAction
import app.linkpoint.viewer.ViewerHost.CrossGridReminderTeleportPrompt
import app.linkpoint.viewer.calendar.EventReminderStore
import app.linkpoint.viewer.calendar.ScheduledEventReminder
import app.linkpoint.viewer.data.CachedFavoriteLandmark
import app.linkpoint.viewer.data.hasSavedPassword
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.ui.LocalizedQuickRoutines
import app.linkpoint.viewer.ui.PaymentTarget
import app.linkpoint.viewer.ui.PlacesTab
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

internal fun ViewerHost.createViewerUriRouter(): ViewerUriRouter = ViewerUriRouter(
    object : ViewerUriRouteTarget {
        override val isConnected: Boolean
            get() = isViewerUriRouterConnected(session.state.value)

        override val customGrids: List<Grid>
            get() = this@createViewerUriRouter.customGrids.value

        override fun onDisconnectedTeleport(destination: SlurlDestination, resolvedGridKey: String?) {
            retainedGrid = null
            if (resolvedGridKey != null) {
                selectActiveGrid(resolvedGridKey)
            } else {
                syncActiveGridSelection()
            }
            prefs.startLocation = destination.toStartLocationUri()
            pendingLoginDestination.value = destination
        }

        override fun onConfirmTeleport(destination: SlurlDestination) {
            pendingTeleportPrompt.value = destination
        }

        override fun onOpenWorldMap(destination: SlurlDestination) {
            openLocationOnMap(destination)
        }

        override fun onOpenProfile(agentId: UUID) {
            openProfile(agentId, session.knownName(agentId).orEmpty())
        }

        override fun onOpenIm(agentId: UUID) {
            val label = session.knownName(agentId)?.takeIf { it.isNotBlank() } ?: "Resident"
            imTarget.value = agentId to label
        }

        override fun onOpenGroupProfile(groupId: UUID) {
            openGroupInspector(groupId)
        }

        override fun onOpenGroupChat(groupId: UUID) {
            val label = session.groups.value.firstOrNull { it.id == groupId }?.name?.takeIf { it.isNotBlank() } ?: "Group"
            groupTarget.value = groupId to label
        }

        override fun onOpenParcelInfo(parcelId: UUID) {
            openParcelInspector(parcelId)
        }

        override fun onConfirmChatCommand(channel: Int, message: String) {
            pendingChatCommandPrompt.value = PendingChatCommand(channel = channel, message = message)
        }

        override fun onConfirmAgentAction(
            agentId: UUID,
            verb: ViewerAgentVerb,
            sourceLabel: String?,
        ) {
            if (session.knownName(agentId).isNullOrBlank()) {
                session.requestAvatarNames(listOf(agentId))
            }
            pendingAgentActionPrompt.value = PendingUriAgentAction(
                agentId = agentId,
                verb = verb,
                sourceLabel = sourceLabel,
            )
        }

        override fun onOpenObjectIm(
            action: ViewerUriAction.ObjectIm,
            sourceLabel: String?,
        ) {
            val ownerId = action.ownerId
            if (ownerId != null) {
                if (action.groupOwned) {
                    session.requestGroupNamesForUi(listOf(ownerId))
                } else if (session.knownName(ownerId).isNullOrBlank()) {
                    session.requestAvatarNames(listOf(ownerId))
                }
            }
            pendingObjectImInfo.value = PendingObjectImInfo(
                objectId = action.objectId,
                name = action.name,
                ownerId = action.ownerId,
                slurl = action.slurl,
                rawSlurl = action.rawSlurl,
                groupOwned = action.groupOwned,
                sourceLabel = sourceLabel,
            )
        }

        override fun onSelectInventoryItem(itemId: UUID) {
            requestInventoryReveal(itemId)
        }

        override fun onOpenExperienceProfile(experienceId: UUID) {
            openExperienceInspector(experienceId)
        }

        override fun onOpenClassified(classifiedId: UUID) {
            openClassifiedInspector(classifiedId)
        }

        override fun onOpenEvent(eventId: Long) {
            openEventInspector(eventId)
        }

        override fun onUnsupportedAppCommand(command: String) {
            pendingUnsupportedUriNotice.value = command
        }

        override fun onOpenWebUrlCaution(url: String, host: String, sourceLabel: String?) {
            val record = NotificationRecord(
                id = "uri-web-${System.currentTimeMillis()}",
                category = NotificationCategory.LINKS,
                kind = NotificationKind.WEB_LINK,
                title = localizedHostString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIFICATION_EXTERNAL_WEB_LINK)),
                subtitle = sourceLabel.orEmpty(),
                body = "",
                timestampMs = System.currentTimeMillis(),
                requiresCaution = true,
                modal = true,
                url = url,
                host = host,
            )
            openWebLinkCaution(record)
        }

        override fun onLocalRegionPairing(payload: PairingPayload.LocalRegion) {
            pendingLocalRegionPairing.value = payload
        }

        override fun onRunRoutineTrigger(
            payload: PairingPayload.RoutineTrigger,
            triggerSource: TriggerSource,
        ) {
            val cleanId = payload.routineId.trim()
            val matched = allRoutinesState.value.firstOrNull { it.id.equals(cleanId, ignoreCase = true) }
            pendingRoutineTrigger.value = PendingRoutineTrigger(
                routineId = matched?.id ?: cleanId,
                triggerSource = triggerSource,
                routineName = matched?.name,
                routineSummary = matched?.summary,
                stepSummaries = matched?.steps?.map { it.label }.orEmpty(),
                isBuiltIn = matched?.isBuiltIn == true,
            )
        }

        override fun onImportHopTour(payload: PairingPayload.HopTour) {
            val result = hopItineraryController.importTourWithResult(payload.tour)
            if (!result.stagedForNextLogin) {
                hopItineraryController.startItinerary(result.itinerary.id)
                openPlacesDrawer(PlacesTab.ITINERARIES)
            }
        }

        override fun onImportSpatialPins(
            action: ViewerUriAction.SpatialPinPack,
            sourceLabel: String?,
        ) {
            pendingSpatialPinImport.value = PendingSpatialPinImport(
                pins = action.pins,
                packTitle = action.packTitle,
                sourceLabel = sourceLabel,
                accountScope = resolveActiveAccountScopeOrNull(),
                gridScope = activeSpatialPinGridKey(),
            )
        }

        override fun onOpenResidentPass(payload: PairingPayload.ResidentPass) {
            val label = payload.displayName?.takeIf { it.isNotBlank() }
                ?: session.knownName(payload.agentId).orEmpty()
            openProfile(payload.agentId, label)
        }

        override fun onOpenGroupInvite(payload: PairingPayload.GroupInvite) {
            openGroupInspector(payload.groupId)
        }

        override fun onOpenPaymentRequest(payload: PairingPayload.PaymentRequest) {
            val label = session.knownName(payload.recipientId).orEmpty()
            openPaymentModal(
                PaymentTarget.Resident(
                    id = payload.recipientId,
                    name = label,
                    prefilledAmountLinden = payload.amountLinden,
                    prefilledMemo = payload.memo,
                    requiresResolvedName = true,
                ),
            )
        }

        override fun onDisconnectedPassOrPayment(payload: PairingPayload) {
            pendingDisconnectedPassPayload.value = payload
        }

        override fun onRecordBreadcrumb(category: String, message: String) {
            bugReporter.recordBreadcrumb(category, message)
        }
    },
)

internal fun ViewerHost.handleNotificationDeepLinkImpl(deepLink: NotificationDeepLink) {
    val currentAccountScope = activeAccountKey().trim().takeIf { it.isNotEmpty() }
    val targetAccountScope = deepLink.accountScope?.trim()?.takeIf { it.isNotEmpty() }
    val isCrossAccount = targetAccountScope != null &&
        currentAccountScope != null &&
        !targetAccountScope.equals(currentAccountScope, ignoreCase = true)
    applyNotificationDeepLink(
        deepLink = deepLink,
        knownName = session::knownName,
        knownGroupName = { gid -> session.groups.value.firstOrNull { it.id == gid }?.name },
        knownConferenceName = { sid -> session.conferenceSessions.value[sid]?.title },
        openPrivateIm = { targetId, label ->
            imTarget.value = targetId to label
            backgroundNotifications.clearPrivateIm(targetId)
        },
        openConferenceChat = { sessionId, label ->
            conferenceTarget.value = sessionId to label
            backgroundNotifications.clearConferenceChat(sessionId)
        },
        openGroupChat = { groupId, label, showNotices ->
            if (showNotices) {
                groupNoticeTarget.value = groupId
            }
            groupTarget.value = groupId to label
            backgroundNotifications.clearGroupChat(groupId)
        },
        openLocalChat = {
            chatTabTarget.value = (++chatNavSeq) to 0
            requestAppNavigation(tab = "CHAT")
            backgroundNotifications.clearLocalChat()
        },
        openChatTab = { tabMode ->
            chatTabTarget.value = (++chatNavSeq) to tabMode
            requestAppNavigation(tab = "CHAT")
        },
        openWorldAlerts = { openNotificationDrawer() },
        openMcpControlCenter = {
            if (session.state.value == ConnectionState.DISCONNECTED) {
                requestAppNavigation(startupOverlay = "MCP_AGENT")
            } else {
                requestAppNavigation(tab = "MORE", moreScreen = "MCP_AGENT")
            }
        },
        openAltMonitor = { openAltMonitorSheet() },
        openTransactions = {
            requestAppNavigation(tab = "MORE", moreScreen = "TRANSACTIONS")
            backgroundNotifications.clearLindenSales()
        },
        residentFallback = ViewerHostBridge.getString(LocalizedContextProvider.wrap(app), ViewerHostStringKey.NOTIF_FALLBACK_RESIDENT),
        conferenceFallback = ViewerHostBridge.getString(LocalizedContextProvider.wrap(app), ViewerHostStringKey.NOTIF_FALLBACK_CONFERENCE),
        groupFallback = ViewerHostBridge.getString(LocalizedContextProvider.wrap(app), ViewerHostStringKey.NOTIF_FALLBACK_GROUP),
        activeAccountScope = currentAccountScope,
        openAccountSwitcher = { targetScope -> openAltMonitorSheet(targetScope) },
    )
    if (deepLink.reconnect && !isCrossAccount) {
        when (session.state.value) {
            ConnectionState.RECONNECTING -> retryActiveRecovery()

            ConnectionState.DISCONNECTED -> {
                userWantsConnected = true
                autoReconnectController.resetIfExhausted()
                scheduleAutoReconnect()
            }

            else -> Unit
        }
    }
}

internal fun ViewerHost.handleScannedPairingPayloadImpl(payload: PairingPayload): Boolean {
    val rawUri = when (payload) {
        is PairingPayload.Slurl -> payload.rawUrl

        is PairingPayload.LocalRegion ->
            PairingPayloadCodec.encodeLocalRegion(
                loginUrl = payload.loginUrl,
                inviteCode = payload.inviteCode,
                label = payload.label,
                tlsFingerprintSha256 = payload.tlsFingerprintSha256,
            )

        is PairingPayload.McpClient -> null

        is PairingPayload.RoutineTrigger ->
            PairingPayloadCodec.encodeRoutineTrigger(payload.routineId)

        is PairingPayload.RoutineRecipe -> payload.rawPayload

        is PairingPayload.HopTour -> payload.rawPayload

        is PairingPayload.ResidentPass ->
            PairingPayloadCodec.encodeResidentPass(
                agentId = payload.agentId,
                displayName = payload.displayName,
            )

        is PairingPayload.GroupInvite ->
            PairingPayloadCodec.encodeGroupInvite(
                groupId = payload.groupId,
                groupName = payload.groupName,
            )

        is PairingPayload.PaymentRequest ->
            PairingPayloadCodec.encodePaymentRequest(
                recipientId = payload.recipientId,
                amountLinden = payload.amountLinden,
                recipientName = payload.recipientName,
                memo = payload.memo,
            )
    } ?: return false
    return uriRouter.route(
        rawUri = rawUri,
        sourceLabel = "QR",
        triggerSource = TriggerSource.Qr(),
    )
}

internal fun ViewerHost.handleReminderSlurlImpl(
    rawUri: String,
    reminderGridScope: String,
    reminderId: String? = null,
): Boolean {
    val trimmedUri = rawUri.trim()
    val cleanReminderId = reminderId?.trim()?.takeIf { it.isNotEmpty() }
    if (trimmedUri.isEmpty() && cleanReminderId == null) return false
    val persistedReminder = cleanReminderId?.let { id ->
        EventReminderStore.findById(app, id)
    }
    val effectiveScope = reminderGridScope.trim().ifEmpty {
        persistedReminder?.gridScope.orEmpty().trim()
    }
    val normalizedReminderScope = effectiveScope.takeIf { it.isNotEmpty() }?.let(prefs::resolveGridScope).orEmpty()
    val currentScope = prefs.resolveGridScope(activeGridCacheKey.value)
    if (normalizedReminderScope.isNotEmpty() && !normalizedReminderScope.equals(currentScope, ignoreCase = true)) {
        pendingCrossGridReminderTeleport.value = CrossGridReminderTeleportPrompt(
            slurl = trimmedUri.ifEmpty { persistedReminder?.slurl.orEmpty() },
            reminderGridScope = normalizedReminderScope,
            activeGridScope = currentScope,
            reminderId = cleanReminderId,
        )
        return true
    }
    return dispatchReminderAction(
        slurl = trimmedUri.ifEmpty { persistedReminder?.slurl.orEmpty() },
        reminder = persistedReminder,
        expectedGridScopeOverride = normalizedReminderScope.ifEmpty { null },
    )
}

internal fun ViewerHost.confirmCrossGridReminderTeleportImpl() {
    val prompt = pendingCrossGridReminderTeleport.value ?: return
    pendingCrossGridReminderTeleport.value = null
    val persistedReminder = prompt.reminderId?.let { id ->
        EventReminderStore.findById(app, id)
    }
    val _ = dispatchReminderAction(
        slurl = prompt.slurl,
        reminder = persistedReminder,
        expectedGridScopeOverride = prompt.activeGridScope,
    )
}

private fun ViewerHost.dispatchReminderAction(
    slurl: String,
    reminder: ScheduledEventReminder?,
    expectedGridScopeOverride: String? = null,
): Boolean {
    if (reminder != null && reminder.hasReadyKit) {
        val _ = eventReadyKitCoordinator.launch(
            reminder = reminder,
            slurlOverride = slurl.takeIf { it.isNotBlank() },
            expectedGridScope = expectedGridScopeOverride,
        )
        return true
    }
    if (slurl.isBlank()) return false
    return handleExternalSlurl(slurl)
}

internal fun ViewerHost.cleanupStagedPendingUploadImpl(upload: PendingInboundUpload?) {
    when (upload) {
        is PendingInboundUpload.StagedImage -> {
            val _ = runCatching { File(upload.filePath).delete() }
        }

        is PendingInboundUpload.StagedImageBatch -> {
            val _ = InboundShareStager.deleteBatchDirectory(upload.batchDirPath)
        }

        else -> Unit
    }
}

internal fun ViewerHost.handleInboundSharedImageImpl(
    filePath: String,
    displayName: String,
    sourceAppLabel: String? = null,
) {
    bugReporter.recordBreadcrumb("share", "Inbound shared image queued: $displayName")
    cleanupStagedPendingUpload(pendingInboundUpload.value)
    pendingInboundUpload.value =
        PendingInboundUpload.StagedImage(
            filePath = filePath,
            displayName = displayName,
            sourceAppLabel = sourceAppLabel,
        )
    if (session.state.value == ConnectionState.CONNECTED) {
        requestAppNavigation(tab = "MORE", moreScreen = "ASSET_UPLOAD")
    }
}

internal fun ViewerHost.handleInboundSharedImageBatchImpl(
    batchDirPath: String,
    items: List<PendingInboundUpload.StagedImageItem>,
    sourceAppLabel: String? = null,
) {
    if (items.isEmpty()) return
    bugReporter.recordBreadcrumb("share", "Inbound shared image batch queued: ${items.size} items")
    cleanupStagedPendingUpload(pendingInboundUpload.value)
    pendingInboundUpload.value =
        PendingInboundUpload.StagedImageBatch(
            batchDirPath = batchDirPath,
            items = items,
            sourceAppLabel = sourceAppLabel,
        )
    if (session.state.value == ConnectionState.CONNECTED) {
        requestAppNavigation(tab = "MORE", moreScreen = "ASSET_UPLOAD")
    }
}

internal fun ViewerHost.handleInboundSharedTextImpl(
    text: String,
    subject: String? = null,
    sourceAppLabel: String? = null,
) {
    val clean = text.trim()
    if (clean.isEmpty()) return
    bugReporter.recordBreadcrumb("share", "Inbound shared text queued for destination sheet")
    val sessionGridScope = activeChatSessionGridKey()
        .takeIf { session.state.value == ConnectionState.CONNECTED || canQueueOutboundChat() }
    pendingInboundTextShare.value =
        PendingInboundTextShare(
            text = clean,
            subject = subject,
            sourceAppLabel = sourceAppLabel,
            directShareTarget = null,
            gridScope = sessionGridScope,
        )
}

internal fun ViewerHost.handleDirectShareTextImpl(
    target: DirectShareTarget,
    text: String,
    subject: String? = null,
    sourceAppLabel: String? = null,
) {
    val clean = text.trim()
    if (clean.isEmpty()) return
    bugReporter.recordBreadcrumb("share", "Direct Share text routed to $target")
    if (session.state.value == ConnectionState.CONNECTED) {
        applyDirectShareText(target = target, text = clean)
    } else {
        pendingInboundTextShare.value =
            PendingInboundTextShare(
                text = clean,
                subject = subject,
                sourceAppLabel = sourceAppLabel,
                directShareTarget = target,
                gridScope = activeChatSessionGridKey(),
            )
    }
}

private fun ViewerHost.applyDirectShareText(
    target: DirectShareTarget,
    text: String,
) {
    when (target) {
        is DirectShareTarget.PrivateIm -> {
            val label = session.knownName(target.peerId)?.takeIf { it.isNotBlank() } ?: "Resident"
            chatDrafts.setDraft(ChatDraftKey.Im(target.peerId), text)
            imTarget.value = target.peerId to label
            requestAppNavigation(tab = "CHAT")
        }

        is DirectShareTarget.GroupChat -> {
            val label = session.groups.value.firstOrNull { it.id == target.groupId }?.name?.takeIf { it.isNotBlank() }
                ?: "Group"
            chatDrafts.setDraft(ChatDraftKey.Group(target.groupId), text)
            groupTarget.value = target.groupId to label
            requestAppNavigation(tab = "CHAT")
        }
    }
}

internal fun ViewerHost.routePendingShareToLocalChatImpl() {
    val share = pendingInboundTextShare.value ?: return
    pendingInboundTextShare.value = null
    chatDrafts.setDraft(ChatDraftKey.Local, share.text)
    chatTabTarget.value = (++chatNavSeq) to 0
    requestAppNavigation(tab = "CHAT")
}

internal fun ViewerHost.routePendingShareToImImpl(
    peerId: UUID,
    displayName: String,
) {
    val share = pendingInboundTextShare.value ?: return
    pendingInboundTextShare.value = null
    chatDrafts.setDraft(ChatDraftKey.Im(peerId), share.text)
    imTarget.value = peerId to displayName
    requestAppNavigation(tab = "CHAT")
}

internal fun ViewerHost.routePendingShareToGroupImpl(
    groupId: UUID,
    groupName: String,
) {
    val share = pendingInboundTextShare.value ?: return
    pendingInboundTextShare.value = null
    chatDrafts.setDraft(ChatDraftKey.Group(groupId), share.text)
    groupTarget.value = groupId to groupName
    requestAppNavigation(tab = "CHAT")
}

internal fun ViewerHost.routePendingShareToNotecardImpl() {
    val share = pendingInboundTextShare.value ?: return
    pendingInboundTextShare.value = null
    cleanupStagedPendingUpload(pendingInboundUpload.value)
    pendingInboundUpload.value =
        PendingInboundUpload.SharedText(
            text = share.text,
            subject = share.subject,
        )
    if (session.state.value == ConnectionState.CONNECTED) {
        requestAppNavigation(tab = "MORE", moreScreen = "ASSET_UPLOAD")
    }
}

internal fun ViewerHost.handleLauncherShortcutImpl(action: LauncherShortcutAction) {
    when (action) {
        LauncherShortcutAction.TeleportHome -> {
            bugReporter.recordBreadcrumb("shortcut", "Launcher shortcut: Teleport Home")
            if (session.state.value == ConnectionState.CONNECTED) {
                session.teleportHome()
                requestAppNavigation(tab = "WORLD")
            } else {
                prefs.startLocation = "home"
                pendingShortcutAction.value = PendingShortcutAction.TeleportHome
            }
        }

        LauncherShortcutAction.UploadTexture -> {
            bugReporter.recordBreadcrumb("shortcut", "Launcher shortcut: Upload Texture")
            pendingInboundUpload.value = PendingInboundUpload.OpenTextureMode
            if (session.state.value == ConnectionState.CONNECTED) {
                requestAppNavigation(tab = "MORE", moreScreen = "ASSET_UPLOAD")
            }
        }

        LauncherShortcutAction.ToggleVoiceMute -> {
            bugReporter.recordBreadcrumb("shortcut", "Launcher shortcut: Toggle Voice Mute")
            if (session.state.value == ConnectionState.CONNECTED) {
                toggleVoiceMute()
                val _ = requestAppNavigation(tab = "WORLD")
            } else {
                pendingShortcutAction.value = PendingShortcutAction.ToggleVoiceMute
            }
        }

        LauncherShortcutAction.OpenOnlineFriends -> {
            bugReporter.recordBreadcrumb("shortcut", "Launcher shortcut: Open Online Friends")
            if (session.state.value == ConnectionState.CONNECTED) {
                subViews.select(ScreenSubViewRegistry.SCREEN_PEOPLE, "online")
                val _ = requestAppNavigation(tab = "PEOPLE")
            } else {
                pendingShortcutAction.value = PendingShortcutAction.OpenOnlineFriends
            }
        }

        is LauncherShortcutAction.SwitchAccount -> {
            bugReporter.recordBreadcrumb("shortcut", "Launcher shortcut: Switch Account (${action.gridKey})")
            val matched =
                savedAccounts.value.firstOrNull { profile ->
                    profile.gridKey.equals(action.gridKey, ignoreCase = true) &&
                        profile.residentName.equals(action.residentName, ignoreCase = true)
                }
            if (matched != null) {
                if (biometricSavedAccountUnlockEnabled.value &&
                    prefs.hasSavedPassword(matched.gridKey, matched.residentName)
                ) {
                    pendingBiometricAccountSwitch.value = matched
                } else {
                    switchToSavedAccount(matched)
                }
            }
        }

        is LauncherShortcutAction.TeleportLandmark -> {
            bugReporter.recordBreadcrumb("shortcut", "Launcher shortcut: Teleport Landmark (${action.landmarkName})")
            if (session.state.value == ConnectionState.CONNECTED) {
                session.teleportToLandmark(action.assetId, action.landmarkName)
                requestAppNavigation(tab = "WORLD")
            } else {
                pendingShortcutAction.value =
                    PendingShortcutAction.TeleportLandmark(
                        assetId = action.assetId,
                        landmarkName = action.landmarkName,
                    )
            }
        }

        is LauncherShortcutAction.TeleportLocation -> {
            bugReporter.recordBreadcrumb("shortcut", "Launcher shortcut: Teleport Location (${action.landmarkName})")
            if (session.state.value == ConnectionState.CONNECTED) {
                scope.launch {
                    session.teleport(
                        regionName = action.regionName,
                        x = action.x.toFloat(),
                        y = action.y.toFloat(),
                        z = action.z.toFloat(),
                    )
                }
                requestAppNavigation(tab = "WORLD")
            } else {
                runCatching {
                    CachedFavoriteLandmark(
                        name = action.landmarkName,
                        regionName = action.regionName,
                        x = action.x,
                        y = action.y,
                        z = action.z,
                    ).toStartLocationUri()
                }.getOrNull()?.let { uri ->
                    prefs.startLocation = uri
                }
                pendingShortcutAction.value =
                    PendingShortcutAction.TeleportLocation(
                        regionName = action.regionName,
                        x = action.x,
                        y = action.y,
                        z = action.z,
                        landmarkName = action.landmarkName,
                    )
            }
        }

        is LauncherShortcutAction.EquipOutfit -> {
            bugReporter.recordBreadcrumb("shortcut", "Launcher shortcut: Equip Outfit (${action.outfitName})")
            if (session.state.value == ConnectionState.CONNECTED) {
                if (isRlvaInventoryLocked()) {
                    shortcutOutfitEquipCoordinator.cancelPending()
                    postRlvaInventoryLockedNotice()
                } else {
                    val _ = shortcutOutfitEquipCoordinator.launchEquip(
                        folderId = action.folderId,
                        awaitWearablesSync = false,
                    )
                }
                requestAppNavigation(tab = "WORLD")
            } else {
                shortcutOutfitEquipCoordinator.cancelPending()
                pendingShortcutAction.value =
                    PendingShortcutAction.EquipOutfit(
                        folderId = action.folderId,
                        outfitName = action.outfitName,
                    )
            }
        }

        is LauncherShortcutAction.OpenFriendIm -> {
            bugReporter.recordBreadcrumb("shortcut", "Launcher shortcut: Open Friend IM (${action.friendName})")
            if (session.state.value == ConnectionState.CONNECTED) {
                val label = action.friendName.ifBlank { session.knownName(action.agentId) ?: "Resident" }
                imTarget.value = action.agentId to label
                requestAppNavigation(tab = "CHAT")
            } else {
                pendingShortcutAction.value =
                    PendingShortcutAction.OpenFriendIm(
                        agentId = action.agentId,
                        friendName = action.friendName,
                    )
            }
        }

        is LauncherShortcutAction.OpenFriendProfile -> {
            bugReporter.recordBreadcrumb("shortcut", "Launcher shortcut: Open Friend Profile (${action.friendName})")
            if (session.state.value == ConnectionState.CONNECTED) {
                openProfile(action.agentId, action.friendName)
            } else {
                pendingShortcutAction.value =
                    PendingShortcutAction.OpenFriendProfile(
                        agentId = action.agentId,
                        friendName = action.friendName,
                    )
            }
        }

        is LauncherShortcutAction.RunRoutine -> {
            bugReporter.recordBreadcrumb("shortcut", "Launcher shortcut: Run Routine (${action.routineId})")
            val triggerSourceLabel = if (action.viaVoiceAssistant) "Voice Assistant" else "Launcher Shortcut"
            if (mcpPolicy.killSwitchEngaged.value) {
                val _ = runRoutineFromTrigger(action.routineId, triggerSource = triggerSourceLabel)
            } else if (action.viaVoiceAssistant && voiceShortcutsConfirmRoutines.value) {
                val cleanId = action.routineId.trim()
                val matched = allRoutinesState.value.firstOrNull { it.id.equals(cleanId, ignoreCase = true) }
                val hasDisallowedTool = matched?.steps?.any { !QuickRoutineRunner.isToolAllowedInRoutine(it.toolName) } == true
                if (hasDisallowedTool) {
                    val _ = runRoutineFromTrigger(cleanId, triggerSource = triggerSourceLabel)
                } else {
                    pendingRoutineTrigger.value = PendingRoutineTrigger(
                        routineId = matched?.id ?: cleanId,
                        triggerSource = TriggerSource.VoiceAssistant,
                        routineName = matched?.name,
                        routineSummary = matched?.summary,
                        stepSummaries = matched?.steps?.map { it.label }.orEmpty(),
                        isBuiltIn = matched?.isBuiltIn == true,
                    )
                }
            } else {
                val _ = runRoutineFromTrigger(action.routineId, triggerSource = triggerSourceLabel)
            }
        }

        is LauncherShortcutAction.GetThing -> {
            bugReporter.recordBreadcrumb("shortcut", "Launcher shortcut: Get Thing (${action.query})")
            handleGetThingShortcut(action.query, queueIfUnresolvedOffline = true)
        }
    }
}

private fun ViewerHost.handleGetThingShortcut(
    query: String,
    queueIfUnresolvedOffline: Boolean,
) {
    val cleanQuery = query.trim()
    if (cleanQuery.isEmpty()) return

    val matchedLandmark = session.favoriteLandmarks.value.firstOrNull { item ->
        val assetId = item.assetId
        assetId != null &&
            (assetId.mostSignificantBits != 0L || assetId.leastSignificantBits != 0L) &&
            item.name.trim().equals(cleanQuery, ignoreCase = true)
    }
    if (matchedLandmark != null) {
        handleLauncherShortcutImpl(
            LauncherShortcutAction.TeleportLandmark(
                assetId = matchedLandmark.assetId!!,
                landmarkName = matchedLandmark.name.trim(),
            ),
        )
        return
    }

    val localizedContext = resolveLocalizedContext(languageTag = appLanguageTag.value, forceTarget = false)
    val matchedRoutine = allRoutinesState.value.firstOrNull { routine ->
        routine.id.equals(cleanQuery, ignoreCase = true) ||
            routine.name.trim().equals(cleanQuery, ignoreCase = true) ||
            LocalizedQuickRoutines.localizedName(localizedContext, routine).trim().equals(cleanQuery, ignoreCase = true)
    }
    if (matchedRoutine != null) {
        handleLauncherShortcutImpl(
            LauncherShortcutAction.RunRoutine(
                routineId = matchedRoutine.id,
                routineName = matchedRoutine.name,
                viaVoiceAssistant = true,
            ),
        )
        return
    }

    val matchedFriend = session.friends.value.firstOrNull { friend ->
        val name = friend.name?.trim().orEmpty().ifBlank { session.knownName(friend.id).orEmpty() }
        name.equals(cleanQuery, ignoreCase = true)
    }
    if (matchedFriend != null) {
        val label = matchedFriend.name?.trim().orEmpty().ifBlank { session.knownName(matchedFriend.id) ?: cleanQuery }
        handleLauncherShortcutImpl(
            LauncherShortcutAction.OpenFriendIm(
                agentId = matchedFriend.id,
                friendName = label,
            ),
        )
        return
    }

    val matchedOutfit = session.outfitsInventorySnapshot.value.savedOutfitFolders.firstOrNull { folder ->
        folder.name.trim().equals(cleanQuery, ignoreCase = true)
    }
    if (matchedOutfit != null) {
        handleLauncherShortcutImpl(
            LauncherShortcutAction.EquipOutfit(
                folderId = matchedOutfit.id,
                outfitName = matchedOutfit.name.trim(),
            ),
        )
        return
    }

    if (queueIfUnresolvedOffline && session.state.value != ConnectionState.CONNECTED) {
        pendingShortcutAction.value = PendingShortcutAction.GetThing(cleanQuery)
    }
}

internal fun ViewerHost.flushPendingInboundActionsOnConnect() {
    val pendingText = pendingInboundTextShare.value
    val directTarget = pendingText?.directShareTarget
    val connectedGridScope = activeChatSessionGridKey()
    if (pendingText != null && directTarget != null) {
        pendingInboundTextShare.value = null
        val shareGridScope = OutboundChatQueue.normalizeGridKey(pendingText.gridScope)
        if (shareGridScope != null && connectedGridScope != null && shareGridScope == connectedGridScope) {
            applyDirectShareText(target = directTarget, text = pendingText.text)
        } else {
            bugReporter.recordBreadcrumb(
                "share",
                "Discarded Direct Share target on connect due to grid mismatch " +
                    "(queued=${shareGridScope ?: "none"}, connected=${connectedGridScope ?: "none"})",
            )
        }
    } else if (pendingText != null && !pendingText.gridScope.isNullOrBlank()) {
        val shareGridScope = OutboundChatQueue.normalizeGridKey(pendingText.gridScope)
        if (shareGridScope != null && connectedGridScope != null && shareGridScope != connectedGridScope) {
            pendingInboundTextShare.value = null
        }
    }
    val pendingPass = pendingDisconnectedPassPayload.value
    if (pendingPass != null) {
        pendingDisconnectedPassPayload.value = null
        val _ = handleScannedPairingPayload(pendingPass)
    }
    if (pendingInboundUpload.value != null) {
        requestAppNavigation(tab = "MORE", moreScreen = "ASSET_UPLOAD")
    }
    val _ = eventReadyKitCoordinator.onConnected()
    val shortcut = pendingShortcutAction.value ?: return
    pendingShortcutAction.value = null
    when (shortcut) {
        PendingShortcutAction.TeleportHome -> {
            // Login startLocation was already set to "home" when queued disconnected.
            requestAppNavigation(tab = "WORLD")
        }

        is PendingShortcutAction.TeleportLandmark -> {
            session.teleportToLandmark(shortcut.assetId, shortcut.landmarkName)
            requestAppNavigation(tab = "WORLD")
        }

        is PendingShortcutAction.TeleportLocation -> {
            scope.launch {
                session.teleport(
                    regionName = shortcut.regionName,
                    x = shortcut.x.toFloat(),
                    y = shortcut.y.toFloat(),
                    z = shortcut.z.toFloat(),
                )
            }
            requestAppNavigation(tab = "WORLD")
        }

        is PendingShortcutAction.EquipOutfit -> {
            requestAppNavigation(tab = "WORLD")
            if (isRlvaInventoryLocked()) {
                shortcutOutfitEquipCoordinator.cancelPending()
                postRlvaInventoryLockedNotice()
            } else {
                val _ = shortcutOutfitEquipCoordinator.launchEquip(
                    folderId = shortcut.folderId,
                    awaitWearablesSync = true,
                )
            }
        }

        is PendingShortcutAction.OpenFriendIm -> {
            val label = shortcut.friendName.ifBlank { session.knownName(shortcut.agentId) ?: "Resident" }
            imTarget.value = shortcut.agentId to label
            requestAppNavigation(tab = "CHAT")
        }

        is PendingShortcutAction.OpenFriendProfile -> {
            openProfile(shortcut.agentId, shortcut.friendName)
        }

        PendingShortcutAction.ToggleVoiceMute -> {
            toggleVoiceMute()
            val _ = requestAppNavigation(tab = "WORLD")
        }

        PendingShortcutAction.OpenOnlineFriends -> {
            subViews.select(ScreenSubViewRegistry.SCREEN_PEOPLE, "online")
            val _ = requestAppNavigation(tab = "PEOPLE")
        }

        is PendingShortcutAction.GetThing -> {
            handleGetThingShortcut(shortcut.query, queueIfUnresolvedOffline = false)
        }
    }
}

private fun ViewerHost.isRlvaInventoryLocked(): Boolean = rlvaEnabled.value && !session.rlva.canOpenInventory()

private fun ViewerHost.postRlvaInventoryLockedNotice() {
    session.postErrorNotice(
        message = localizedHostString(
            ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_RLVA_INVENTORY_LOCKED_MESSAGE),
        ),
        expectedUserError = true,
    )
}

internal fun <T, S> ViewerHost.launchUriInspectorLoadImpl(
    priorJob: Job?,
    stateFlow: MutableStateFlow<S?>,
    loadingState: S,
    @StringRes fallbackErrorResId: Int,
    logTag: String,
    load: suspend () -> T?,
    onLoaded: (T) -> S,
    onError: (String) -> S,
): Job {
    priorJob?.cancel()
    stateFlow.value = loadingState
    return scope.launch {
        val result = runCatching { load() }
        val failure = result.exceptionOrNull()
        if (failure is kotlinx.coroutines.CancellationException) throw failure
        val loaded = result.getOrNull()
        stateFlow.value = if (loaded != null) {
            onLoaded(loaded)
        } else {
            val localizedContext = resolveLocalizedContext(
                languageTag = appLanguageTag.value,
                forceTarget = false,
            )
            val fallbackMessage = localizedContext.getString(fallbackErrorResId)
            val message = (failure as? Exception)?.let { ex ->
                ViewerHostBridge.formatExceptionUserFacing(
                    context = localizedContext,
                    error = ex,
                    fallbackMessage = fallbackMessage,
                )
            } ?: fallbackMessage
            onError(message)
        }
    }
}

internal fun ViewerHost.openGroupInspectorImpl(groupId: UUID) {
    groupInspectorJob = launchUriInspectorLoad(
        priorJob = groupInspectorJob,
        stateFlow = groupInspectorState,
        loadingState = UriGroupInspectorState.Loading(groupId),
        fallbackErrorResId = ViewerHostBridge.stringRes(ViewerHostStringKey.URI_GROUP_INSPECTOR_UNAVAILABLE),
        logTag = "UriGroupInspector",
        load = { session.requestGroupProfileAsync(groupId) },
        onLoaded = { profile -> UriGroupInspectorState.Loaded(profile) },
        onError = { message ->
            UriGroupInspectorState.Error(
                groupId = groupId,
                message = message,
            )
        },
    )
}

internal fun ViewerHost.openParcelInspectorImpl(parcelId: UUID) {
    parcelInspectorJob = launchUriInspectorLoad(
        priorJob = parcelInspectorJob,
        stateFlow = parcelInspectorState,
        loadingState = UriParcelInspectorState.Loading(parcelId),
        fallbackErrorResId = ViewerHostBridge.stringRes(ViewerHostStringKey.URI_PARCEL_INSPECTOR_UNAVAILABLE),
        logTag = "UriParcelInspector",
        load = { session.requestParcelInfo(parcelId) },
        onLoaded = { info -> UriParcelInspectorState.Loaded(info) },
        onError = { message ->
            UriParcelInspectorState.Error(
                parcelId = parcelId,
                message = message,
            )
        },
    )
}

internal fun ViewerHost.confirmPendingAgentActionImpl() {
    val pending = pendingAgentActionPrompt.value ?: return
    pendingAgentActionPrompt.value = null
    val resolvedName = session.avatarNames.value[pending.agentId]?.format(session.displayNameFormat.value)
        ?.takeIf { it.isNotBlank() }
        ?: session.knownName(pending.agentId)?.takeIf { it.isNotBlank() }
        ?: "Resident"
    when (pending.verb) {
        ViewerAgentVerb.PAY -> {
            openPaymentModal(PaymentTarget.Resident(id = pending.agentId, name = resolvedName))
        }

        ViewerAgentVerb.OFFER_TELEPORT -> {
            if (session.state.value == ConnectionState.CONNECTED) {
                session.offerTeleport(pending.agentId)
            }
        }

        ViewerAgentVerb.REQUEST_FRIEND -> {
            if (session.state.value == ConnectionState.CONNECTED) {
                session.sendFriendRequest(pending.agentId)
            }
        }

        ViewerAgentVerb.REMOVE_FRIEND -> {
            if (session.state.value == ConnectionState.CONNECTED) {
                session.removeFriend(pending.agentId)
            }
        }

        ViewerAgentVerb.MUTE -> {
            if (session.state.value == ConnectionState.CONNECTED) {
                session.muteEntity(id = pending.agentId, name = resolvedName)
            }
        }

        ViewerAgentVerb.UNMUTE -> {
            if (session.state.value == ConnectionState.CONNECTED) {
                session.unmuteEntity(id = pending.agentId, name = resolvedName)
            }
        }

        else -> Unit
    }
}

internal fun ViewerHost.openExperienceInspectorImpl(experienceId: UUID) {
    experienceInspectorJob = launchUriInspectorLoad(
        priorJob = experienceInspectorJob,
        stateFlow = experienceInspectorState,
        loadingState = UriExperienceInspectorState.Loading(experienceId),
        fallbackErrorResId = ViewerHostBridge.stringRes(ViewerHostStringKey.URI_EXPERIENCE_INSPECTOR_UNAVAILABLE),
        logTag = "UriExperienceInspector",
        load = { session.requestExperienceSummary(experienceId) },
        onLoaded = { summary -> UriExperienceInspectorState.Loaded(summary) },
        onError = { message ->
            UriExperienceInspectorState.Error(
                experienceId = experienceId,
                message = message,
            )
        },
    )
}

internal fun ViewerHost.openClassifiedInspectorImpl(classifiedId: UUID) {
    classifiedInspectorJob = launchUriInspectorLoad(
        priorJob = classifiedInspectorJob,
        stateFlow = classifiedInspectorState,
        loadingState = UriClassifiedInspectorState.Loading(classifiedId),
        fallbackErrorResId = ViewerHostBridge.stringRes(ViewerHostStringKey.URI_CLASSIFIED_INSPECTOR_UNAVAILABLE),
        logTag = "UriClassifiedInspector",
        load = { session.requestClassifiedDetail(classifiedId) },
        onLoaded = { detail -> UriClassifiedInspectorState.Loaded(detail) },
        onError = { message ->
            UriClassifiedInspectorState.Error(
                classifiedId = classifiedId,
                message = message,
            )
        },
    )
}

internal fun ViewerHost.openEventInspectorImpl(eventId: Long) {
    eventInspectorJob = launchUriInspectorLoad(
        priorJob = eventInspectorJob,
        stateFlow = eventInspectorState,
        loadingState = UriEventInspectorState.Loading(eventId),
        fallbackErrorResId = ViewerHostBridge.stringRes(ViewerHostStringKey.URI_EVENT_INSPECTOR_UNAVAILABLE),
        logTag = "UriEventInspector",
        load = { session.requestEventInfo(eventId) },
        onLoaded = { info -> UriEventInspectorState.Loaded(info) },
        onError = { message ->
            UriEventInspectorState.Error(
                eventId = eventId,
                message = message,
            )
        },
    )
}

internal fun ViewerHost.confirmPendingRoutineTriggerImpl() {
    val pending = pendingRoutineTrigger.value ?: return
    pendingRoutineTrigger.value = null
    val localizedContext = resolveLocalizedContext(
        languageTag = appLanguageTag.value,
        forceTarget = false,
    )
    val localizedTriggerSource = LocalizedQuickRoutines.localizedTriggerSource(
        context = localizedContext,
        source = pending.triggerSource,
    )
    val routineActor = when (pending.triggerSource) {
        TriggerSource.Nfc -> McpAuditActor.RoutineTrigger(McpRoutineTriggerSource.NFC)
        TriggerSource.Uri -> McpAuditActor.RoutineTrigger(McpRoutineTriggerSource.URI)
        TriggerSource.VoiceAssistant -> McpAuditActor.RoutineTrigger(McpRoutineTriggerSource.VOICE_ASSISTANT)
        is TriggerSource.Qr -> McpAuditActor.RoutineTrigger(McpRoutineTriggerSource.URI)
        is TriggerSource.Custom -> McpAuditActor.fromClientName(localizedTriggerSource)
    }
    val _ = runRoutineFromTrigger(
        routineId = pending.routineId,
        triggerSource = localizedTriggerSource,
        userInitiated = true,
        actor = routineActor,
    )
}

internal fun ViewerHost.confirmPendingTeleportImpl() {
    val dest = pendingTeleportPrompt.value ?: return
    if (session.state.value != ConnectionState.CONNECTED) return
    if (rlvaEnabled.value && !session.rlva.canTeleportLocation()) return
    pendingTeleportPrompt.value = null
    val currentGrid = activeGrid.value
    val isCrossGrid = !GridInfoClient.isSecondLifeGrid(currentGrid) &&
        SlurlParser.isCrossGridDestination(
            destination = dest,
            activeLoginUrl = currentGrid.loginUrl,
            activeGridInfoUrl = currentGrid.gridInfoUrl,
        )
    pendingCrossGridTeleportTarget.value = if (isCrossGrid) dest else null
    preTeleportReadinessCoordinator.requestTeleport(
        PreTeleportRequest(
            displayTitle = dest.region,
            regionName = dest.region,
            x = dest.x,
            y = dest.y,
            z = dest.z,
            origin = PreTeleportOrigin.EXTERNAL_CONFIRM,
            executeTeleport = {
                session.teleport(dest.region, dest.x.toFloat(), dest.y.toFloat(), dest.z.toFloat())
            },
        ),
    )
}
