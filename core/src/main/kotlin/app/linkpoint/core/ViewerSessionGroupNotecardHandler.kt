package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.AT_GESTURE
import app.linkpoint.core.ViewerSession.Companion.AT_LINK
import app.linkpoint.core.ViewerSession.Companion.AT_LINK_FOLDER
import app.linkpoint.core.ViewerSession.Companion.MAX_WORN_WEARABLES
import app.linkpoint.core.ViewerSession.Companion.UDP_BULK_THROTTLE_MS
import app.linkpoint.core.ViewerSession.Companion.chunkObjectDetachIds
import app.linkpoint.core.group.GroupAdminController
import app.linkpoint.core.group.GroupLandAccountingController
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.SlurlDestination
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.put
import java.util.UUID
import app.linkpoint.core.tools.NotecardParser as ToolsNotecardParser

internal class ViewerSessionGroupNotecardHandler(
    private val session: ViewerSession,
) {
    /** Fetch & decode a Second Life notecard asset (`AssetType = 7`) via `ViewerAsset`. */
    suspend fun readNotecard(assetId: UUID): Pair<String, List<SlurlDestination>> {
        with(session) {
            if (isSentinelTextAssetId(assetId)) {
                throw java.io.IOException("This notecard has no readable asset ID.")
            }
            val cacheKey = "notecard_$assetId"
            val cached = withContext(Dispatchers.IO) { assetDiskCache?.get(cacheKey) }
            val bytes = if (cached != null) {
                cached
            } else {
                requireConnected()
                val cap = _capabilities.value["ViewerAsset"]?.takeIf { it.isNotBlank() }
                    ?: throw java.io.IOException("This region does not advertise ViewerAsset")
                val expectedDirGen = assetDiskCache?.dirGeneration()
                val url = ViewerSession.viewerAssetUrl(cap, "notecard_id", assetId)
                val r = http.get(url, mapOf("Accept" to "application/octet-stream"), 20_000)
                if (!r.ok) throw java.io.IOException("Notecard download failed (HTTP ${r.status})")
                withContext(Dispatchers.IO) {
                    assetDiskCache?.put(cacheKey, r.body, expectedDirGeneration = expectedDirGen)
                }
                r.body
            }
            val text = ToolsNotecardParser.parseText(bytes)
            onNotecardCached?.invoke(assetId)
            return text to ToolsNotecardParser.extractSlurls(text)
        }
    }

    /** Activate a group title/tag (`groupId = null` activates "none"). */
    fun activateGroup(groupId: UUID?) {
        with(session) {
            requireConnected()
            circuit!!.send(Messages.activateGroup(agentId, sessionId, groupId ?: UUID(0L, 0L)))
            _activeGroupId.value = groupId
            val label = _groups.value.firstOrNull { it.id == groupId }?.name ?: "None"
            system("Active group: $label")
        }
    }

    fun requestGroupProfile(groupId: UUID) {
        with(session) {
            requireConnected()
            circuit!!.send(Messages.groupProfileRequest(agentId, sessionId, groupId))
        }
    }

    /** Request and await a group's profile (`GroupProfileRequest` -> `GroupProfileReply`). */
    suspend fun requestGroupProfileAsync(groupId: UUID): GroupProfile? {
        with(session) {
            requireConnected()
            _groupProfiles.value[groupId]?.let { return it }
            val wait = CompletableDeferred<GroupProfile>()
            groupProfileWaits.put(groupId, wait)?.cancel()
            circuit!!.send(Messages.groupProfileRequest(agentId, sessionId, groupId))
            return try {
                withTimeoutOrNull(8_000) { wait.await() }
            } finally {
                groupProfileWaits.remove(groupId, wait)
            }
        }
    }

    /** Request to join an open-enrollment group (`JoinGroupRequest` -> `JoinGroupReply`). */
    suspend fun joinGroup(groupId: UUID): Boolean {
        with(session) {
            requireConnected()
            val wait = CompletableDeferred<Boolean>()
            joinGroupWaits.put(groupId, wait)?.cancel()
            circuit!!.send(Messages.joinGroupRequest(agentId, sessionId, groupId))
            return try {
                withTimeoutOrNull(8_000) { wait.await() } ?: false
            } finally {
                joinGroupWaits.remove(groupId, wait)
            }
        }
    }

    fun requestGroupNotices(groupId: UUID) {
        with(session) {
            requireConnected()
            circuit!!.send(Messages.groupNoticesListRequest(agentId, sessionId, groupId))
        }
    }

    /**
     * Sequentially request archived notice summaries (`GroupNoticesListRequest`) for all joined
     * groups where [GroupInfo.acceptNotices] is enabled, pacing consecutive UDP packets by at
     * least [UDP_BULK_THROTTLE_MS]. Cancels any prior in-flight digest refresh before starting
     * and stops cleanly on disconnect or cancellation.
     *
     * @return `true` when the refresh started (or completed immediately with zero eligible groups),
     *   or `false` when the session is disconnected.
     */
    fun refreshGroupNoticeDigest(throttleMs: Long = UDP_BULK_THROTTLE_MS): Boolean {
        with(session) {
            cancelGroupNoticeDigestRefresh()
            if (_state.value != ConnectionState.CONNECTED || circuit == null) {
                return false
            }
            val eligibleGroups = _groups.value.filter { it.acceptNotices }
            if (eligibleGroups.isEmpty()) {
                _groupNoticeDigestRefresh.value = GroupNoticeDigestRefreshState(
                    isRefreshing = false,
                    completedGroups = 0,
                    totalGroups = 0,
                    lastRefreshedAtMs = clock(),
                )
                return true
            }
            val pacingMs = throttleMs.coerceAtLeast(UDP_BULK_THROTTLE_MS)
            val previousTimestamp = _groupNoticeDigestRefresh.value.lastRefreshedAtMs
            _groupNoticeDigestRefresh.value = GroupNoticeDigestRefreshState(
                isRefreshing = true,
                completedGroups = 0,
                totalGroups = eligibleGroups.size,
                lastRefreshedAtMs = previousTimestamp,
            )
            lateinit var launchedJob: Job
            launchedJob = scope.launch(start = CoroutineStart.LAZY) {
                var completed = 0
                var finishedAll = false
                try {
                    for ((index, group) in eligibleGroups.withIndex()) {
                        currentCoroutineContext().ensureActive()
                        if (_state.value != ConnectionState.CONNECTED || circuit == null) {
                            break
                        }
                        if (index > 0 && pacingMs > 0L) {
                            delay(pacingMs)
                        }
                        currentCoroutineContext().ensureActive()
                        val activeCircuit = circuit
                        if (_state.value != ConnectionState.CONNECTED || activeCircuit == null) {
                            break
                        }
                        activeCircuit.send(Messages.groupNoticesListRequest(agentId, sessionId, group.id))
                        completed = index + 1
                        if (groupNoticeDigestJob.get() === launchedJob) {
                            _groupNoticeDigestRefresh.update { cur ->
                                cur.copy(
                                    isRefreshing = true,
                                    completedGroups = completed,
                                    totalGroups = eligibleGroups.size,
                                )
                            }
                        }
                    }
                    finishedAll = completed == eligibleGroups.size &&
                        _state.value == ConnectionState.CONNECTED &&
                        circuit != null
                } catch (ce: CancellationException) {
                    throw ce
                } finally {
                    if (groupNoticeDigestJob.compareAndSet(launchedJob, null)) {
                        _groupNoticeDigestRefresh.update { cur ->
                            cur.copy(
                                isRefreshing = false,
                                completedGroups = completed,
                                totalGroups = eligibleGroups.size,
                                lastRefreshedAtMs = if (finishedAll) clock() else cur.lastRefreshedAtMs,
                            )
                        }
                    }
                }
            }
            groupNoticeDigestJob.getAndSet(launchedJob)?.cancel()
            val _ = launchedJob.start()
            return true
        }
    }

    /** Cancel any in-flight cross-group notice digest refresh immediately. */
    fun cancelGroupNoticeDigestRefresh() {
        with(session) {
            groupNoticeDigestJob.getAndSet(null)?.cancel()
            _groupNoticeDigestRefresh.update { cur ->
                if (cur.isRefreshing) cur.copy(isRefreshing = false) else cur
            }
        }
    }

    fun requestGroupNoticeBody(noticeId: UUID) {
        with(session) {
            requireConnected()
            circuit!!.send(Messages.groupNoticeRequest(agentId, sessionId, noticeId))
        }
    }

    fun leaveGroup(groupId: UUID) {
        with(session) {
            requireConnected()
            circuit!!.send(Messages.leaveGroupRequest(agentId, sessionId, groupId))
        }
    }

    /**
     * Update notice reception and profile visibility preferences for [groupId]
     * (`SetGroupAcceptNotices`, Low 370), updating local state immediately.
     */
    fun setGroupAcceptNotices(groupId: UUID, acceptNotices: Boolean, listInProfile: Boolean) {
        with(session) {
            requireConnected()
            circuit!!.send(
                Messages.setGroupAcceptNotices(
                    agentId = agentId,
                    sessionId = sessionId,
                    groupId = groupId,
                    acceptNotices = acceptNotices,
                    listInProfile = listInProfile,
                ),
            )
            _groups.update { list ->
                list.map { g ->
                    if (g.id == groupId) g.copy(acceptNotices = acceptNotices, listInProfile = listInProfile) else g
                }
            }
        }
    }

    /** Request the list of role titles available to the resident in [groupId] (`GroupTitlesRequest`, Low 375). */
    fun requestGroupTitles(groupId: UUID) {
        with(session) {
            requireConnected()
            val reqId = UUID.randomUUID()
            activeTitleRequests[groupId] = reqId
            circuit!!.send(Messages.groupTitlesRequest(agentId, sessionId, groupId, reqId))
        }
    }

    /** Switch the resident's active role title in [groupId] (`GroupTitleUpdate`, Low 377). */
    fun updateGroupTitle(groupId: UUID, roleId: UUID) {
        with(session) {
            requireConnected()
            circuit!!.send(Messages.groupTitleUpdate(agentId, sessionId, groupId, roleId))
            var chosenTitle: String? = null
            synchronized(groupTitlesLock) {
                val current = groupTitlesBacking[groupId]
                if (current != null) {
                    val updated = current.map { t ->
                        val isSelected = t.roleId == roleId
                        if (isSelected) chosenTitle = t.title
                        t.copy(selected = isSelected)
                    }
                    groupTitlesBacking[groupId] = updated
                    _groupTitles.value = groupTitlesBacking.toMap()
                }
            }
            chosenTitle?.takeIf { it.isNotBlank() }?.let { title ->
                synchronized(groupProfilesLock) {
                    val existing = groupProfilesBacking[groupId]
                    if (existing != null) {
                        groupProfilesBacking[groupId] = existing.copy(memberTitle = title)
                        _groupProfiles.value = groupProfilesBacking.toMap()
                    }
                }
            }
        }
    }

    /**
     * Post an outgoing group notice (`ImDialog.GROUP_NOTICE`, dialog = 32) with [subject], [body],
     * and an optional inventory item [attachment] encoded via [Messages.encodeOutboundGroupNoticeBucket].
     */
    fun sendGroupNotice(
        groupId: UUID,
        subject: String,
        body: String,
        attachment: InventoryItem? = null,
    ) {
        with(session) {
            requireConnected()
            val cleanSubject = subject.trim()
            val cleanBody = body.trim()
            require(cleanSubject.isNotEmpty()) { "Notice subject must not be empty" }
            val bucket =
                if (attachment != null) {
                    requireRlvaCanShare(null)
                    require(!attachment.isLink) { "Inventory links cannot be attached to a group notice" }
                    require(attachment.canOwnerCopy && attachment.canOwnerTransfer) {
                        "Group notice attachments must have Copy and Transfer permissions"
                    }
                    val resolvedOwnerId = if (attachment.ownerId != Messages.NULL_UUID) attachment.ownerId else agentId
                    Messages.encodeOutboundGroupNoticeBucket(
                        itemId = attachment.id,
                        ownerId = resolvedOwnerId,
                    )
                } else {
                    Messages.encodeOutboundGroupNoticeBucket()
                }
            val payload = "$cleanSubject|$cleanBody"
            circuit!!.send(
                Messages.instantMessage(
                    agentId = agentId,
                    sessionId = sessionId,
                    fromName = login!!.fullName,
                    toId = groupId,
                    text = payload,
                    dialog = ImDialog.GROUP_NOTICE,
                    sessionIdForIm = groupId,
                    binaryBucket = bucket,
                    fromGroup = false,
                ),
            )
            system("Sent group notice: $cleanSubject")
        }
    }

    /** Request the paginated member roster of [groupId] (`GroupMembersRequest`, Low 366). */
    fun requestGroupMembers(groupId: UUID) {
        with(session) {
            requireConnected()
            val reqId = UUID.randomUUID()
            val expectedTotal = _groupProfiles.value[groupId]?.memberCount ?: 0
            synchronized(memberRosterPublishLock) {
                val _ = dirtyMemberGroups.remove(groupId)
                activeMemberRequests.put(groupId, reqId)?.let { oldReqId ->
                    val _ = memberBuffers.remove(oldReqId)
                }
                memberBuffers[reqId] = MemberRosterBuffer(groupId = groupId, requestId = reqId)
                groupMembersBacking[groupId] = GroupMembersState(
                    groupId = groupId,
                    totalCount = expectedTotal,
                    members = emptyList(),
                    loading = true,
                    complete = false,
                )
                _groupMembers.value = groupMembersBacking.toMap()
            }
            cancelGroupMembersFlushIfIdle()
            circuit!!.send(Messages.groupMembersRequest(agentId, sessionId, groupId, reqId))
        }
    }

    /** Request the role definitions of [groupId] (`GroupRoleDataRequest`, Low 371). */
    fun requestGroupRoles(groupId: UUID) {
        with(session) {
            requireConnected()
            val reqId = UUID.randomUUID()
            synchronized(roleRosterPublishLock) {
                val _ = dirtyRoleGroups.remove(groupId)
                activeRoleRequests.put(groupId, reqId)?.let { oldReqId ->
                    val _ = roleBuffers.remove(oldReqId)
                }
                roleBuffers[reqId] = RoleRosterBuffer(groupId = groupId, requestId = reqId)
            }
            cancelGroupRolesFlushIfIdle()
            circuit!!.send(Messages.groupRoleDataRequest(agentId, sessionId, groupId, reqId))
        }
    }

    /** Invite [inviteeId] to [groupId] with optional [roleId] (defaults to Everyone / NULL_UUID). */
    fun inviteGroupMember(groupId: UUID, inviteeId: UUID, roleId: UUID = Messages.NULL_UUID) {
        with(session) {
            requireConnected()
            if (inviteeId == Messages.NULL_UUID) return
            circuit!!.send(
                Messages.inviteGroupRequest(
                    agentId = agentId,
                    sessionId = sessionId,
                    groupId = groupId,
                    invites = listOf(inviteeId to roleId),
                ),
            )
            val targetName = names[inviteeId] ?: "resident"
            system("Invited $targetName to group")
        }
    }

    /** Eject [ejecteeId] from [groupId] (`EjectGroupMemberRequest` -> `EjectGroupMemberReply`). */
    suspend fun ejectGroupMember(groupId: UUID, ejecteeId: UUID): Boolean {
        with(session) {
            requireConnected()
            if (ejecteeId == Messages.NULL_UUID) return false
            val wait = CompletableDeferred<Boolean>()
            ejectGroupWaits.put(groupId, wait)?.cancel()
            circuit!!.send(
                Messages.ejectGroupMemberRequest(
                    agentId = agentId,
                    sessionId = sessionId,
                    groupId = groupId,
                    ejecteeIds = listOf(ejecteeId),
                ),
            )
            val ok = try {
                withTimeoutOrNull(8_000) { wait.await() } ?: false
            } finally {
                ejectGroupWaits.remove(groupId, wait)
            }
            if (ok) {
                synchronized(memberRosterPublishLock) {
                    activeMemberRequests[groupId]?.let { activeReqId ->
                        memberBuffers[activeReqId]?.let { buf ->
                            synchronized(buf) {
                                buf.entries.remove(ejecteeId)?.let { removedMember ->
                                    buf.totalContribution = (buf.totalContribution - removedMember.contribution).coerceAtLeast(0)
                                    buf.receivedCount = (buf.receivedCount - 1).coerceAtLeast(buf.entries.size)
                                    buf.totalCount = (buf.totalCount - 1).coerceAtLeast(buf.receivedCount)
                                }
                                val _ = buf.pendingNameRequests.remove(ejecteeId)
                            }
                        }
                    }
                    val updated = groupMembersBacking.computeIfPresent(groupId) { _, state ->
                        var removedContribution = 0
                        val remaining = ArrayList<GroupMember>(state.members.size)
                        for (member in state.members) {
                            if (member.agentId == ejecteeId) {
                                removedContribution += member.contribution
                            } else {
                                val _ = remaining.add(member)
                            }
                        }
                        state.copy(
                            totalCount = (state.totalCount - 1).coerceAtLeast(remaining.size),
                            members = remaining,
                            totalContribution = state.totalContribution?.let { (it - removedContribution).coerceAtLeast(0) },
                        )
                    }
                    if (updated != null) {
                        _groupMembers.value = groupMembersBacking.toMap()
                    }
                }
                val targetName = names[ejecteeId] ?: "member"
                system("Ejected $targetName from group")
            }
            return ok
        }
    }

    /** Ban one or more residents from [groupId] via `GroupBanList`. */
    suspend fun banGroupMembers(
        groupId: UUID,
        agentIds: List<UUID>,
        protectedOwnerIds: Set<UUID> = emptySet(),
    ): Boolean = with(session) {
        groupAdmin.banGroupMembers(groupId, agentIds, protectedOwnerIds)
    }

    /** Add and/or remove roles for [memberId] in [groupId] (`GroupRoleChanges`, Low 342). */
    fun updateMemberRoles(
        groupId: UUID,
        memberId: UUID,
        addRoleIds: Set<UUID>,
        removeRoleIds: Set<UUID>,
        ownerRoleId: UUID = Messages.NULL_UUID,
        targetIsOwner: Boolean = false,
    ): Boolean = with(session) {
        groupAdmin.updateMemberRoles(
            groupId = groupId,
            memberId = memberId,
            addRoleIds = addRoleIds,
            removeRoleIds = removeRoleIds,
            ownerRoleId = ownerRoleId,
            targetIsOwner = targetIsOwner,
        )
    }

    /** Create a new role in [groupId] (`GroupRoleUpdate`, `CREATE`). */
    fun createGroupRole(
        groupId: UUID,
        name: String,
        title: String,
        description: String,
        powers: Long,
    ): UUID = with(session) {
        groupAdmin.createGroupRole(groupId, name, title, description, powers)
    }

    /** Update an existing role in [groupId] (`GroupRoleUpdate`). */
    fun updateGroupRole(
        groupId: UUID,
        roleId: UUID,
        name: String,
        title: String,
        description: String,
        powers: Long,
        updateType: GroupRoleUpdateType = GroupRoleUpdateType.UPDATE_ALL,
    ) = with(session) {
        groupAdmin.updateGroupRole(groupId, roleId, name, title, description, powers, updateType)
    }

    /** Delete a non-default role from [groupId] (`GroupRoleUpdate`, `DELETE`). */
    fun deleteGroupRole(
        groupId: UUID,
        roleId: UUID,
        ownerRoleId: UUID = Messages.NULL_UUID,
    ): Boolean = with(session) {
        groupAdmin.deleteGroupRole(groupId, roleId, ownerRoleId)
    }

    /** Create a new group (`CreateGroupRequest` -> `CreateGroupReply`, Low 339/340). */
    suspend fun createGroup(
        name: String,
        charter: String = "",
        showInList: Boolean = true,
        insigniaId: UUID = Messages.NULL_UUID,
        membershipFee: Int = 0,
        openEnrollment: Boolean = false,
        allowPublish: Boolean = true,
        maturePublish: Boolean = false,
    ): CreateGroupResult = with(session) {
        groupAdmin.createGroup(
            name = name,
            charter = charter,
            showInList = showInList,
            insigniaId = insigniaId,
            membershipFee = membershipFee,
            openEnrollment = openEnrollment,
            allowPublish = allowPublish,
            maturePublish = maturePublish,
        )
    }

    /** Record an offline or UI-layer dispatch error on [groupId]'s parcel state. */
    fun recordGroupParcelsError(
        groupId: UUID,
        message: String,
    ) = with(session) {
        groupLandAccounting.recordParcelsError(groupId, message)
    }

    /** Update the resident's land tier contribution (`SetGroupContribution`, Low 369) and refresh `AgentDataUpdateRequest`. */
    fun setGroupContribution(
        groupId: UUID,
        contribution: Int,
    ): GroupContributionResult = with(session) {
        groupLandAccounting.setGroupContribution(groupId, contribution)
    }

    /** Record an offline or UI-layer dispatch error on a specific accounting [subView]. */
    fun recordGroupAccountingError(
        groupId: UUID,
        subView: GroupAccountingSubView,
        message: String,
        intervalDays: Int = GroupLandAccountingController.DEFAULT_INTERVAL_DAYS,
        currentInterval: Int? = null,
    ) = with(session) {
        groupLandAccounting.recordAccountingError(
            groupId = groupId,
            subView = subView,
            message = message,
            intervalDays = intervalDays,
            currentInterval = currentInterval,
        )
    }

    /** Request weekly group L$ planning summary (`GroupAccountSummaryRequest`, Low 353), gated on `GP_ACCOUNTING_ACCOUNTABLE`. */
    fun requestGroupAccountSummary(
        groupId: UUID,
        intervalDays: Int = GroupLandAccountingController.DEFAULT_INTERVAL_DAYS,
        currentInterval: Int = 0,
    ): UUID? = with(session) {
        groupLandAccounting.requestAccountSummary(
            groupId = groupId,
            intervalDays = intervalDays,
            currentInterval = currentInterval,
        )
    }

    /** Request itemized group L$ accounting details (`GroupAccountDetailsRequest`, Low 355), gated on `GP_ACCOUNTING_ACCOUNTABLE`. */
    fun requestGroupAccountDetails(
        groupId: UUID,
        intervalDays: Int = GroupLandAccountingController.DEFAULT_INTERVAL_DAYS,
        currentInterval: Int = 0,
    ): UUID? = with(session) {
        groupLandAccounting.requestAccountDetails(
            groupId = groupId,
            intervalDays = intervalDays,
            currentInterval = currentInterval,
        )
    }

    /** Request group L$ sales and payout transactions (`GroupAccountTransactionsRequest`, Low 357), gated on `GP_ACCOUNTING_ACCOUNTABLE`. */
    fun requestGroupAccountTransactions(
        groupId: UUID,
        intervalDays: Int = GroupLandAccountingController.DEFAULT_INTERVAL_DAYS,
        currentInterval: Int = 0,
    ): UUID? = with(session) {
        groupLandAccounting.requestAccountTransactions(
            groupId = groupId,
            intervalDays = intervalDays,
            currentInterval = currentInterval,
        )
    }

    /**
     * Attach an object/mesh inventory item to [attachmentPt] via `RezSingleAttachmentFromInv`,
     * returning a typed [OutfitActionResult].
     * Defaults to [Messages.ATTACHMENT_ADD_FLAG] (`0x80`), which stacks additively on the default
     * point (`0`) without replacing existing attachments or stacked wearable layers, matching
     * [attachInventoryItem] and [wearItemResult].
     * When [add] is true (or bit `0x80` is set in [attachmentPt]), sets bit `0x80` ([Messages.ATTACHMENT_ADD_FLAG])
     * to stack without replacing existing attachments on that point, and syncs a link into the Current Outfit Folder.
     * Passing an explicit [attachmentPt] without bit `0x80` (for example `0` for Default Replace or `2` for Head Replace)
     * or `add = false` runs in replace mode.
     * Clothing (`assetType == 5`) and body parts (`assetType == 13`) are automatically routed to [wearItemResult].
     */
    fun attachInventoryItemResult(
        item: InventoryItem,
        attachmentPt: Int = Messages.ATTACHMENT_ADD_FLAG,
        add: Boolean = (attachmentPt and Messages.ATTACHMENT_ADD_FLAG) != 0,
    ): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            if (!canQueueAttachLinkTargetPrefetch(item)) {
                outfitMutationBusyResult()?.let { return it }
            }
            return attachInventoryItemResultInternal(item, attachmentPt, add)
        }
    }

    fun attachInventoryItemResultInternal(
        item: InventoryItem,
        attachmentPt: Int = Messages.ATTACHMENT_ADD_FLAG,
        add: Boolean = (attachmentPt and Messages.ATTACHMENT_ADD_FLAG) != 0,
    ): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            val inv = _inventory.value
            val linkResolution = wearingLinkResolver.resolve(item, inv)
            val (resolved, targetId) = when (linkResolution) {
                is WearingLinkResolution.InTrash -> {
                    val msg = "Restore \"${linkResolution.item.name}\" from Trash before attaching it."
                    _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.ItemInTrashBeforeAction(linkResolution.item.name, TrashBlockedAction.ATTACH)))
                    return OutfitActionResult.Failed(msg)
                }

                is WearingLinkResolution.Broken -> {
                    val msg = "Could not load linked item \"${item.name}\""
                    _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.LinkedItemLoadFailed(item.name)))
                    return OutfitActionResult.Failed(msg)
                }

                is WearingLinkResolution.NeedsFetch -> {
                    if (!hasItemFetchCapability()) {
                        val msg = "Could not load linked item \"${item.name}\""
                        _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.LinkedItemLoadFailed(item.name)))
                        return OutfitActionResult.Failed(msg)
                    }
                    if (!inFlightLinkTargetFetches.add(linkResolution.targetId)) {
                        return OutfitActionResult.Success(
                            itemCount = 1,
                            detail = "Already loading linked item \"${item.name}\"…",
                        )
                    }
                    scope.launch {
                        try {
                            ensureLinkTargetsLoaded(listOf(linkResolution.unresolvedLink))
                            withOutfitMutationLock {
                                if (!isConnectedForOutfitAction()) return@withOutfitMutationLock
                                val latestInv = _inventory.value
                                when (val refreshed = wearingLinkResolver.resolve(item, latestInv)) {
                                    is WearingLinkResolution.Resolved -> {
                                        val _ = attachInventoryItemResultInternal(
                                            item,
                                            attachmentPt = attachmentPt,
                                            add = add,
                                        )
                                    }

                                    is WearingLinkResolution.InTrash -> {
                                        val msg = "Restore \"${refreshed.item.name}\" from Trash before attaching it."
                                        val _ = _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.ItemInTrashBeforeAction(refreshed.item.name, TrashBlockedAction.ATTACH)))
                                    }

                                    is WearingLinkResolution.Broken,
                                    is WearingLinkResolution.NeedsFetch,
                                    -> {
                                        val msg = "Could not load linked item \"${item.name}\""
                                        val _ = _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.LinkedItemLoadFailed(item.name)))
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
                            val _ = inFlightLinkTargetFetches.remove(linkResolution.targetId)
                        }
                    }
                    val statusText = "Loading linked item \"${item.name}\"…"
                    return OutfitActionResult.Success(itemCount = 1, detail = statusText)
                }

                is WearingLinkResolution.Resolved -> linkResolution.targetItem to linkResolution.targetId
            }
            val effType = inv.effectiveAssetTypeForResolved(resolved)
            if (effType == 5 || effType == 13) {
                return wearItemResultInternal(resolved, replace = !add)
            }
            if (effType != 6 && effType != 49) {
                return OutfitActionResult.UnsupportedItem(
                    assetType = effType,
                    detail = "\"${resolved.name}\" cannot be attached.",
                )
            }
            val basePt = attachmentPt and 0x7F
            // Raw attachmentPt (not basePt) so the gate can see the explicit 0x80
            // additive form; it masks the point itself.
            val attachDecision = attachmentRlvaGate.canAttachInventoryItem(
                itemId = item.id,
                targetId = targetId,
                attachmentPt = attachmentPt,
                add = add,
            )
            if (attachDecision is AttachmentRlvaGate.Decision.Blocked) {
                _notices.tryEmit(ViewerNotice.Error(attachDecision.reason, typedReason = attachDecision.typedReason))
                return OutfitActionResult.BlockedByRlva(attachDecision.reason)
            }
            if (inv.isLibraryItem(resolved)) {
                return copyLibraryItemToPersonalInventoryAndThen(
                    resolved = resolved,
                    inv = inv,
                    actionVerb = if (add) "add" else "attach",
                ) { copiedItem ->
                    attachInventoryItemResultInternal(copiedItem, attachmentPt = attachmentPt, add = add)
                }
            }
            val wirePt = if (add) (basePt or Messages.ATTACHMENT_ADD_FLAG) else basePt
            val effectiveReplacePt = if (!add) {
                if (basePt > 0) {
                    basePt
                } else {
                    attachmentStateReconciler.resolveKnownPointId(setOf(targetId, item.id), scene, selfId) ?: 0
                }
            } else {
                0
            }
            val replacedIds = if (!add && effectiveReplacePt > 0) {
                findDisplacedAttachmentItemIds(effectiveReplacePt, excludeIds = setOf(targetId, item.id))
            } else {
                emptySet()
            }
            circuit!!.send(
                buildSingleAttachmentRezPacket(
                    itemId = targetId,
                    resolved = resolved,
                    attachmentPt = wirePt,
                ),
            )
            attachmentStateReconciler.recordAttach(
                itemIds = setOf(targetId, item.id),
                attachmentPt = if (basePt > 0) basePt else effectiveReplacePt,
                replacedIds = replacedIds,
                optimisticCofAddItemId = targetId,
                recordReplacedOptimisticCofRemoval = true,
            )
            appearanceBakeCoordinator.enqueueCofMutationAndSync(triggerSync = true) {
                try {
                    val _ = cofCoordinator.syncAddItems(
                        itemsToLink = listOf(resolved),
                        replacedItemIds = replacedIds,
                    )
                } finally {
                    attachmentStateReconciler.clearPendingOptimisticCofAdd(targetId)
                }
            }
            val statusText = if (add) "Adding ${resolved.name}…" else "Attaching ${resolved.name}…"
            system(statusText)
            return OutfitActionResult.Success(itemCount = 1, detail = statusText)
        }
    }

    /**
     * Attach an object/mesh inventory item to [attachmentPt] (0 = Default) via `RezSingleAttachmentFromInv`.
     * When [add] is true, sets bit `0x80` ([Messages.ATTACHMENT_ADD_FLAG]) to stack without replacing
     * existing attachments on that point, and syncs a link into the Current Outfit Folder.
     * Clothing (`assetType == 5`) and body parts (`assetType == 13`) are automatically routed to [wearItem].
     */
    fun attachInventoryItem(
        item: InventoryItem,
        attachmentPt: Int = 0,
        add: Boolean = true,
    ): Boolean = with(session) {
        attachInventoryItemResult(item, attachmentPt, add).isSuccess
    }

    /** Detach an attachment back into inventory (or remove a single clothing wearable), returning a typed [OutfitActionResult]. */
    fun detachInventoryItemResult(itemId: UUID, attachmentPointName: String = ""): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            outfitMutationBusyResult()?.let { return it }
            return detachInventoryItemInternal(itemId, attachmentPointName, syncCof = true)
        }
    }

    fun detachInventoryItemInternal(
        itemId: UUID,
        attachmentPointName: String,
        syncCof: Boolean,
        recordOptimisticCofRemoval: Boolean = syncCof,
    ): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            val inv = _inventory.value
            val wornMatch = allWornWearables().firstOrNull { it.itemId == itemId }
                ?: run {
                    val cofId = currentOutfitFolderId()
                    val cofLink = cofId?.let { inv.items[it] }?.firstOrNull { it.id == itemId }
                    val targetId = cofLink?.assetId
                    if (targetId != null) allWornWearables().firstOrNull { it.itemId == targetId } else null
                }
            if (wornMatch != null) {
                return takeOffWearableItemResultInternal(wornMatch.itemId)
            }
            val cofId = currentOutfitFolderId()
            val cofLink = cofId
                ?.let { inv.items[it] }
                ?.firstOrNull { it.id == itemId && it.assetType == AT_LINK }
            val targetId = cofLink?.assetId
                ?: inv.findItem(itemId)?.let { inv.linkTargetId(it) }
                ?: itemId
            val knownItem = cofLink
                ?: inv.findItem(itemId)
                ?: (if (targetId != itemId) inv.findItem(targetId) else null)
                ?: cofId?.let { inv.items[it] }?.firstOrNull { it.id == itemId || it.assetId == itemId || it.assetId == targetId }
            if (knownItem != null && inv.effectiveAssetType(knownItem) == AT_GESTURE) {
                val gestureName = inv.resolveItem(knownItem).name.ifBlank { knownItem.name }
                val detail = if (gestureName.isNotBlank()) {
                    "\"$gestureName\" is a gesture and cannot be detached as an attachment."
                } else {
                    "Gestures cannot be detached as attachments."
                }
                return OutfitActionResult.UnsupportedItem(
                    assetType = AT_GESTURE,
                    detail = detail,
                )
            }
            val selfLocalId = scene.findByFullId(agentId)?.localId
            val liveSceneObj =
                if (selfLocalId != null) {
                    scene.findByAttachItemId(targetId, selfLocalId)
                        ?: (if (itemId != targetId) scene.findByAttachItemId(itemId, selfLocalId) else null)
                } else {
                    null
                }
            if (liveSceneObj?.isTemporaryOnRez == true) {
                return detachSceneObjectInternal(liveSceneObj.localId, attachmentPointName)
            }
            val detachDecision = attachmentRlvaGate.canDetachInventoryItem(
                itemId = itemId,
                targetId = targetId,
                rawPointName = attachmentPointName,
            )
            if (detachDecision is AttachmentRlvaGate.Decision.Blocked) {
                _notices.tryEmit(ViewerNotice.Error(detachDecision.reason, typedReason = detachDecision.typedReason))
                return OutfitActionResult.BlockedByRlva(detachDecision.reason)
            }
            circuit!!.send(Messages.detachAttachmentIntoInv(agentId, targetId))
            val idsToClear = expandAttachmentItemIds(setOf(itemId, targetId))
            attachmentStateReconciler.recordDetach(idsToClear, recordOptimisticCofRemoval = recordOptimisticCofRemoval)
            attachmentRlvaGate.releaseDetachedItem(itemId, targetId)
            if (rlva.enabled) {
                _rlvaRestrictions.value = rlva.activeRestrictions()
                _rlvaVisionSphere.value = rlva.visionSphereState()
            }
            if (syncCof) {
                if (cofId != null) {
                    appearanceBakeCoordinator.enqueueCofMutationAndSync(triggerSync = true) {
                        val _ = cofCoordinator.removeLinksMatching(cofId, setOf(itemId, targetId))
                    }
                } else {
                    syncAppearanceToGrid()
                }
            }
            return OutfitActionResult.Success(itemCount = 1, detail = "Detached attachment")
        }
    }

    fun detachAttachmentsBatchResult(
        includeBody: Boolean,
        includeHuds: Boolean,
    ): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            outfitMutationBusyResult()?.let { return it }
            val globalDetachDecision = attachmentRlvaGate.canDetachAllGlobal()
            if (globalDetachDecision is AttachmentRlvaGate.Decision.Blocked) {
                _notices.tryEmit(ViewerNotice.Error(globalDetachDecision.reason, typedReason = globalDetachDecision.typedReason))
                return OutfitActionResult.BlockedByRlva(globalDetachDecision.reason)
            }

            val hudOnly = !includeBody && includeHuds
            val inv = _inventory.value
            val cofId = currentOutfitFolderId()
            val wornWearableIds = allWornWearables().map { it.itemId }.toSet()
            val selfObj = scene.findByFullId(agentId)

            val sceneLocalIdsToDetach = ArrayList<Long>()
            val sceneSeenLocalIds = HashSet<Long>()
            val sceneResolvedItemIds = HashSet<UUID>()
            val tempSceneItemIds = HashSet<UUID>()
            val lockedItemIds = HashSet<UUID>()
            val skippedHudItemIds = HashSet<UUID>()
            val skippedBodyItemIds = HashSet<UUID>()
            val skippedUnknownItemIds = HashSet<UUID>()
            val detachedTargetIds = LinkedHashSet<UUID>()
            val rlvaReleaseIds = LinkedHashSet<UUID>()
            var skippedRlvaCount = 0
            var skippedHudCount = 0
            var skippedUnknownCount = 0

            if (selfObj != null) {
                val hudRoots = scene.wornHudCandidates(selfObj.localId)
                for (hud in hudRoots) {
                    if (!includeHuds) {
                        skippedHudCount++
                        hud.attachItemId?.let { skippedHudItemIds.add(it) }
                        hud.fullId?.let { skippedHudItemIds.add(it) }
                        continue
                    }
                    if (!attachmentRlvaGate.canDetachSceneObject(hud.localId).isAllowed) {
                        skippedRlvaCount++
                        hud.attachItemId?.let { lockedItemIds.add(it) }
                        hud.fullId?.let { lockedItemIds.add(it) }
                        continue
                    }
                    if (sceneSeenLocalIds.add(hud.localId)) {
                        sceneLocalIdsToDetach.add(hud.localId)
                        if (hud.isTemporaryOnRez) {
                            hud.attachItemId?.takeUnless { it == Messages.NULL_UUID }?.let {
                                tempSceneItemIds.add(it)
                                rlvaReleaseIds.add(it)
                            }
                        } else {
                            hud.attachItemId?.let {
                                sceneResolvedItemIds.add(it)
                                detachedTargetIds.add(it)
                            }
                            hud.fullId?.let {
                                sceneResolvedItemIds.add(it)
                                detachedTargetIds.add(it)
                            }
                        }
                        rlvaReleaseIds.addAll(attachmentRlvaGate.collectObjectIdsForSceneObject(hud, hud))
                    }
                }

                val bodyAttachments = scene.bodyAttachmentsOf(selfObj.localId)
                for (obj in bodyAttachments) {
                    if (obj.parentId != selfObj.localId || obj.attachmentPoint <= 0) continue
                    if (!includeBody) {
                        obj.attachItemId?.let { skippedBodyItemIds.add(it) }
                        obj.fullId?.let { skippedBodyItemIds.add(it) }
                        continue
                    }
                    if (!attachmentRlvaGate.canDetachSceneObject(obj.localId).isAllowed) {
                        skippedRlvaCount++
                        obj.attachItemId?.let { lockedItemIds.add(it) }
                        obj.fullId?.let { lockedItemIds.add(it) }
                        continue
                    }
                    if (sceneSeenLocalIds.add(obj.localId)) {
                        sceneLocalIdsToDetach.add(obj.localId)
                        if (obj.isTemporaryOnRez) {
                            obj.attachItemId?.takeUnless { it == Messages.NULL_UUID }?.let {
                                tempSceneItemIds.add(it)
                                rlvaReleaseIds.add(it)
                            }
                        } else {
                            obj.attachItemId?.let {
                                sceneResolvedItemIds.add(it)
                                detachedTargetIds.add(it)
                            }
                            obj.fullId?.let {
                                sceneResolvedItemIds.add(it)
                                detachedTargetIds.add(it)
                            }
                        }
                        rlvaReleaseIds.addAll(attachmentRlvaGate.collectObjectIdsForSceneObject(obj, obj))
                    }
                }
            }

            val fallbackItemIdsToDetach = ArrayList<UUID>()
            val fallbackSeenTargets = HashSet<UUID>()
            if (cofId != null) {
                val cofItems = inv.items[cofId].orEmpty()
                for (item in cofItems) {
                    if (item.assetType == AT_LINK_FOLDER) continue
                    if (!inv.isAttachableItem(item)) continue
                    val targetId = inv.linkTargetId(item)
                    if (item.id in wornWearableIds ||
                        targetId in wornWearableIds ||
                        (item.assetId != null && item.assetId in wornWearableIds) ||
                        isWearableItem(item, inv) ||
                        isBodyPartItem(item, inv)
                    ) {
                        continue
                    }
                    if (item.id in tempSceneItemIds || targetId in tempSceneItemIds) {
                        continue
                    }
                    if (item.id in sceneResolvedItemIds || targetId in sceneResolvedItemIds) {
                        detachedTargetIds.add(item.id)
                        detachedTargetIds.add(targetId)
                        continue
                    }
                    if (item.id in lockedItemIds || targetId in lockedItemIds) continue
                    if (item.id in skippedHudItemIds || targetId in skippedHudItemIds) continue
                    if (item.id in skippedBodyItemIds || targetId in skippedBodyItemIds) continue
                    if (item.id in skippedUnknownItemIds || targetId in skippedUnknownItemIds) continue

                    when (classifyAttachmentSlot(item.id, targetId)) {
                        AttachmentSlotKind.HUD -> {
                            if (!includeHuds) {
                                skippedHudCount++
                                skippedHudItemIds.add(item.id)
                                skippedHudItemIds.add(targetId)
                                continue
                            }
                        }

                        AttachmentSlotKind.BODY -> {
                            if (!includeBody) {
                                skippedBodyItemIds.add(item.id)
                                skippedBodyItemIds.add(targetId)
                                continue
                            }
                        }

                        AttachmentSlotKind.UNKNOWN -> {
                            if (!includeBody || !includeHuds) {
                                skippedUnknownCount++
                                skippedUnknownItemIds.add(item.id)
                                skippedUnknownItemIds.add(targetId)
                                continue
                            }
                        }
                    }
                    if (!attachmentRlvaGate.canDetachInventoryItem(item.id, targetId).isAllowed) {
                        skippedRlvaCount++
                        lockedItemIds.add(item.id)
                        lockedItemIds.add(targetId)
                        continue
                    }
                    if (fallbackSeenTargets.add(targetId)) {
                        fallbackItemIdsToDetach.add(targetId)
                        detachedTargetIds.add(item.id)
                        detachedTargetIds.add(targetId)
                        rlvaReleaseIds.addAll(attachmentRlvaGate.collectObjectIdsForItem(item.id, targetId, includeNameFallback = true))
                    }
                }
            }

            for (attachedId in attachmentStateReconciler.snapshotAttachedItemIds()) {
                val invItem = inv.findItem(attachedId)
                val targetId = invItem?.let { inv.linkTargetId(it) } ?: attachedId
                if (targetId == Messages.NULL_UUID) continue
                if (invItem?.assetType == AT_LINK_FOLDER) continue
                if (attachedId in wornWearableIds ||
                    targetId in wornWearableIds ||
                    (
                        invItem != null && (
                            (invItem.assetId != null && invItem.assetId in wornWearableIds) ||
                                isWearableItem(invItem, inv) ||
                                isBodyPartItem(invItem, inv)
                            )
                        )
                ) {
                    continue
                }
                if (attachedId in tempSceneItemIds || targetId in tempSceneItemIds) continue
                if (attachedId in sceneResolvedItemIds || targetId in sceneResolvedItemIds) {
                    detachedTargetIds.add(attachedId)
                    detachedTargetIds.add(targetId)
                    continue
                }
                if (attachedId in lockedItemIds || targetId in lockedItemIds) continue
                if (attachedId in skippedHudItemIds || targetId in skippedHudItemIds) continue
                if (attachedId in skippedBodyItemIds || targetId in skippedBodyItemIds) continue
                if (attachedId in skippedUnknownItemIds || targetId in skippedUnknownItemIds) continue
                if (targetId in fallbackSeenTargets) continue

                when (classifyAttachmentSlot(attachedId, targetId)) {
                    AttachmentSlotKind.HUD -> {
                        if (!includeHuds) {
                            skippedHudCount++
                            skippedHudItemIds.add(attachedId)
                            skippedHudItemIds.add(targetId)
                            continue
                        }
                    }

                    AttachmentSlotKind.BODY -> {
                        if (!includeBody) {
                            skippedBodyItemIds.add(attachedId)
                            skippedBodyItemIds.add(targetId)
                            continue
                        }
                    }

                    AttachmentSlotKind.UNKNOWN -> {
                        if (!includeBody || !includeHuds) {
                            skippedUnknownCount++
                            skippedUnknownItemIds.add(attachedId)
                            skippedUnknownItemIds.add(targetId)
                            continue
                        }
                    }
                }
                if (!attachmentRlvaGate.canDetachInventoryItem(attachedId, targetId).isAllowed) {
                    skippedRlvaCount++
                    lockedItemIds.add(attachedId)
                    lockedItemIds.add(targetId)
                    continue
                }
                if (fallbackSeenTargets.add(targetId)) {
                    fallbackItemIdsToDetach.add(targetId)
                    detachedTargetIds.add(attachedId)
                    detachedTargetIds.add(targetId)
                    rlvaReleaseIds.addAll(attachmentRlvaGate.collectObjectIdsForItem(attachedId, targetId, includeNameFallback = true))
                }
            }

            val detachedCount = sceneLocalIdsToDetach.size + fallbackItemIdsToDetach.size
            if (detachedCount == 0) {
                if (skippedRlvaCount > 0) {
                    val msg = if (hudOnly) {
                        "All worn HUDs are restricted by RLVa ($skippedRlvaCount locked)"
                    } else {
                        "All worn attachments are restricted by RLVa ($skippedRlvaCount locked)"
                    }
                    _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.RlvaAllAttachmentsRestricted(skippedRlvaCount)))
                    return OutfitActionResult.BlockedByRlva(msg)
                }
                if (skippedUnknownCount > 0) {
                    val unresolvedWord = if (skippedUnknownCount == 1) "unresolved attachment" else "unresolved attachments"
                    val msg = when {
                        hudOnly ->
                            "No confirmed HUDs are currently worn ($skippedUnknownCount $unresolvedWord could not be verified yet)."

                        skippedHudCount > 0 ->
                            "Only HUD attachments and $skippedUnknownCount $unresolvedWord are currently worn."

                        else ->
                            "No confirmed body attachments are currently worn ($skippedUnknownCount $unresolvedWord skipped)."
                    }
                    return OutfitActionResult.NotWorn(msg)
                }
                if (skippedHudCount > 0) {
                    return OutfitActionResult.NotWorn("Only HUD attachments are currently worn.")
                }
                return OutfitActionResult.NotWorn(
                    if (hudOnly) "No HUDs are currently worn." else "No attachments are currently worn.",
                )
            }

            val c = circuit!!
            for (chunk in chunkObjectDetachIds(sceneLocalIdsToDetach)) {
                c.send(Messages.objectDetach(agentId, sessionId, chunk))
            }
            for (targetId in fallbackItemIdsToDetach) {
                c.send(Messages.detachAttachmentIntoInv(agentId, targetId))
            }

            if (detachedTargetIds.isNotEmpty()) {
                attachmentStateReconciler.recordDetach(detachedTargetIds, recordOptimisticCofRemoval = cofId != null)
            }
            if (tempSceneItemIds.isNotEmpty()) {
                attachmentStateReconciler.recordDetach(tempSceneItemIds, recordOptimisticCofRemoval = false)
            }
            for (id in rlvaReleaseIds) {
                rlva.releaseObject(id)
            }
            if (rlva.enabled) {
                _rlvaRestrictions.value = rlva.activeRestrictions()
                _rlvaVisionSphere.value = rlva.visionSphereState()
            }

            if (detachedTargetIds.isNotEmpty()) {
                if (cofId != null) {
                    appearanceBakeCoordinator.enqueueCofMutationAndSync(triggerSync = true) {
                        val _ = cofCoordinator.removeLinksMatching(cofId, detachedTargetIds)
                    }
                } else {
                    syncAppearanceToGrid()
                }
            }

            val itemWord = if (hudOnly) {
                if (detachedCount == 1) "HUD" else "HUDs"
            } else {
                if (detachedCount == 1) "attachment" else "attachments"
            }
            val notes = buildList {
                if (skippedRlvaCount > 0) add("$skippedRlvaCount locked by RLVa")
                if (skippedUnknownCount > 0) {
                    val unresolvedWord = if (skippedUnknownCount == 1) "unresolved attachment" else "unresolved attachments"
                    add("$skippedUnknownCount $unresolvedWord skipped")
                }
            }
            val detail =
                if (notes.isNotEmpty()) {
                    "Detached $detachedCount $itemWord (${notes.joinToString(", ")})"
                } else {
                    "Detached $detachedCount $itemWord"
                }
            system(detail)
            return OutfitActionResult.Success(itemCount = detachedCount, detail = detail)
        }
    }

    /**
     * Attach a rezzed world object by [localId] to [attachmentPt] via `ObjectAttach` (Low 112).
     * When [add] is true, sets bit `0x80` ([Messages.ATTACHMENT_ADD_FLAG]) so existing items on the
     * target point remain worn. Respects RLVa `@addoutfit` / `@detach` restrictions.
     */
    fun attachWorldObject(
        localId: Long,
        attachmentPt: Int = 0,
        add: Boolean = true,
        rotation: Quat = Quat.IDENTITY,
    ): Boolean {
        with(session) {
            requireConnected()
            val target = resolveWorldObjectTarget(localId, "attach") ?: return false
            val basePt = attachmentPt and 0x7F
            val worldObj = target.obj
            val targetLocalId = target.localId
            // Raw attachmentPt (not basePt) so the gate can see the explicit 0x80
            // additive form; it masks the point itself.
            val attachDecision = attachmentRlvaGate.canAttachWorldObject(
                localId = targetLocalId,
                worldObj = worldObj,
                attachmentPt = attachmentPt,
                add = add,
            )
            if (attachDecision is AttachmentRlvaGate.Decision.Blocked) {
                _notices.tryEmit(ViewerNotice.Error(attachDecision.reason, typedReason = attachDecision.typedReason))
                return false
            }
            val effectiveReplacePt = if (!add) {
                if (basePt > 0) {
                    basePt
                } else {
                    worldObj?.attachmentPoint?.takeIf { it > 0 }
                        ?: worldObj?.attachItemId?.let { attachmentStateReconciler.resolvePointId(it, scene, selfId) }
                        ?: 0
                }
            } else {
                0
            }
            val replacedIds = if (!add && effectiveReplacePt > 0) {
                findDisplacedAttachmentItemIds(effectiveReplacePt, excludeIds = setOfNotNull(worldObj?.attachItemId))
            } else {
                emptySet()
            }
            val wirePt = if (add) (basePt or Messages.ATTACHMENT_ADD_FLAG) else basePt
            circuit!!.send(
                Messages.objectAttach(
                    agentId = agentId,
                    sessionId = sessionId,
                    localIds = listOf(targetLocalId),
                    attachmentPt = wirePt,
                    rotationX = rotation.x,
                    rotationY = rotation.y,
                    rotationZ = rotation.z,
                ),
            )
            attachmentStateReconciler.recordWorldAttach(
                localId = targetLocalId,
                fullId = worldObj?.fullId,
                replacedIds = replacedIds,
            )
            if (replacedIds.isNotEmpty()) {
                appearanceBakeCoordinator.enqueueCofMutationAndSync(triggerSync = true) {
                    val _ = cofCoordinator.syncAddItems(
                        itemsToLink = emptyList(),
                        replacedItemIds = replacedIds,
                    )
                }
            }
            system("Attaching world object #$targetLocalId…")
            return true
        }
    }

    /**
     * Detach a worn scene attachment by [localId] via `ObjectDetach` (Low 113).
     * Resolves linkset child prims to their attachment root, enforces RLVa `@detach`, and removes
     * any matching Current Outfit Folder link when [SimObject.attachItemId] is present.
     */
    fun detachSceneObject(localId: Long): Boolean {
        with(session) {
            requireConnected()
            return detachSceneObjectInternal(localId, attachmentPointName = "").isSuccess
        }
    }

    /**
     * Detach a worn attachment (such as a HUD) directly by [localId] without blocking on
     * synchronous inventory fetches, returning a typed [OutfitActionResult]. Routes through the
     * unified scene detach flow to enforce connection state and RLVa `@detach` rules (including
     * normalized point aliases) and clean up worn tracking, RLVa locks, and Current Outfit Folder
     * links.
     */
    fun detachWornObjectResult(localId: Long, attachmentPointName: String = ""): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            outfitMutationBusyResult()?.let { return it }
            return detachSceneObjectInternal(localId, attachmentPointName)
        }
    }

    /**
     * Detach a worn attachment (such as a HUD) directly by [localId] without blocking on
     * synchronous inventory fetches. Routes through the unified scene detach flow to enforce
     * RLVa `@detach` rules (including normalized point aliases) and clean up worn tracking,
     * RLVa locks, and Current Outfit Folder links.
     */
    fun detachWornObject(localId: Long, attachmentPointName: String = ""): Boolean {
        with(session) {
            requireConnected()
            return detachWornObjectResult(localId, attachmentPointName).isSuccess
        }
    }

    /**
     * Drop a worn scene attachment onto land by [localId] via `ObjectDrop` (Low 114).
     * Resolves linkset child prims to their attachment root, rejects temporary attachments, and
     * enforces RLVa `@detach` and `@rez` restrictions without optimistically mutating outfit state.
     */
    fun dropSceneObject(localId: Long): Boolean {
        with(session) {
            requireConnected()
            return dropWornObjectResult(localId, attachmentPointName = "").isSuccess
        }
    }

    /**
     * Drop a worn attachment onto land by [localId] via `ObjectDrop` (Low 114), returning a typed
     * [OutfitActionResult]. Resolves linkset child prims to their attachment root, rejects
     * temporary attachments, enforces connection state, outfit mutation busy guard, and RLVa
     * `@detach` / `@rez` rules, and defers worn tracking, RLVa lock release, and Current Outfit
     * Folder cleanup until the simulator confirms reparenting to ground.
     */
    fun dropWornObjectResult(localId: Long, attachmentPointName: String = ""): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            outfitMutationBusyResult()?.let { return it }
            return dropSceneObjectInternal(localId, attachmentPointName)
        }
    }

    /**
     * Drop a worn attachment identified by inventory [itemId] (or Current Outfit Folder link ID)
     * onto land via `ObjectDrop` (Low 114), returning a typed [OutfitActionResult].
     * Rejects wearables, gestures, non-worn items, temporary attachments, and RLVa `@detach` /
     * `@rez` restrictions, and waits for simulator confirmation before clearing outfit state.
     */
    fun dropInventoryItemResult(itemId: UUID, attachmentPointName: String = ""): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            outfitMutationBusyResult()?.let { return it }
            val inv = _inventory.value
            val wornMatch = allWornWearables().firstOrNull { it.itemId == itemId }
                ?: run {
                    val cofId = currentOutfitFolderId()
                    val cofLink = cofId?.let { inv.items[it] }?.firstOrNull { it.id == itemId }
                    val targetId = cofLink?.assetId
                    if (targetId != null) allWornWearables().firstOrNull { it.itemId == targetId } else null
                }
            if (wornMatch != null) {
                return OutfitActionResult.UnsupportedItem(
                    detail = "Clothing and body parts cannot be dropped onto land.",
                )
            }
            val cofId = currentOutfitFolderId()
            val cofLink = cofId
                ?.let { inv.items[it] }
                ?.firstOrNull { it.id == itemId && it.assetType == AT_LINK }
            val targetId = cofLink?.assetId
                ?: inv.findItem(itemId)?.let { inv.linkTargetId(it) }
                ?: itemId
            val knownItem = cofLink
                ?: inv.findItem(itemId)
                ?: (if (targetId != itemId) inv.findItem(targetId) else null)
                ?: cofId?.let { inv.items[it] }?.firstOrNull { it.id == itemId || it.assetId == itemId || it.assetId == targetId }
            if (knownItem != null && inv.effectiveAssetType(knownItem) == AT_GESTURE) {
                val gestureName = inv.resolveItem(knownItem).name.ifBlank { knownItem.name }
                val detail = if (gestureName.isNotBlank()) {
                    "\"$gestureName\" is a gesture and cannot be dropped onto land."
                } else {
                    "Gestures cannot be dropped onto land."
                }
                return OutfitActionResult.UnsupportedItem(
                    assetType = AT_GESTURE,
                    detail = detail,
                )
            }
            val selfLocalId = scene.findByFullId(agentId)?.localId
            val liveSceneObj =
                if (selfLocalId != null) {
                    scene.findByAttachItemId(targetId, selfLocalId)
                        ?: (if (itemId != targetId) scene.findByAttachItemId(itemId, selfLocalId) else null)
                } else {
                    null
                }
            if (liveSceneObj == null) {
                return OutfitActionResult.NotWorn("Attachment is not currently worn in this region.")
            }
            return dropSceneObjectInternal(liveSceneObj.localId, attachmentPointName)
        }
    }

    private fun dropSceneObjectInternal(localId: Long, attachmentPointName: String): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            val obj = scene.get(localId)
            val root = obj?.let { scene.attachmentRoot(it) } ?: obj
            val selfLocalId = scene.findByFullId(agentId)?.localId
            if (
                root == null ||
                root.parentId == 0L ||
                root.attachmentPoint <= 0 ||
                (selfLocalId != null && root.parentId != selfLocalId)
            ) {
                return OutfitActionResult.NotWorn("Attachment is not currently worn in this region.")
            }
            val targetLocalId = root.localId
            val isTemporary = root.isTemporaryOnRez || obj?.isTemporaryOnRez == true
            if (isTemporary) {
                val msg = "Temporary attachments cannot be dropped onto land."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.TemporaryAttachmentCannotBeDropped))
                return OutfitActionResult.UnsupportedItem(detail = msg)
            }
            val detachDecision = attachmentRlvaGate.canDetachSceneObject(localId, attachmentPointName)
            if (detachDecision is AttachmentRlvaGate.Decision.Blocked) {
                _notices.tryEmit(ViewerNotice.Error(detachDecision.reason, typedReason = detachDecision.typedReason))
                return OutfitActionResult.BlockedByRlva(detachDecision.reason)
            }
            if (!rlva.canRez()) {
                val msg = "Rezzing objects is blocked by RLVa restrictions."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.RlvaRezRestricted))
                return OutfitActionResult.BlockedByRlva(msg)
            }
            circuit!!.send(Messages.objectDrop(agentId, sessionId, listOf(targetLocalId)))
            system("Dropping scene object #$targetLocalId…")
            return OutfitActionResult.Success(itemCount = 1, detail = "Drop requested for worn object #$targetLocalId")
        }
    }

    internal fun detachSceneObjectInternal(localId: Long, attachmentPointName: String): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            val obj = scene.get(localId)
            val root = obj?.let { scene.attachmentRoot(it) } ?: obj
            val targetLocalId = root?.localId ?: localId
            val isTemporary = root?.isTemporaryOnRez == true || obj?.isTemporaryOnRez == true
            val detachDecision = attachmentRlvaGate.canDetachSceneObject(localId, attachmentPointName)
            if (detachDecision is AttachmentRlvaGate.Decision.Blocked) {
                _notices.tryEmit(ViewerNotice.Error(detachDecision.reason, typedReason = detachDecision.typedReason))
                return OutfitActionResult.BlockedByRlva(detachDecision.reason)
            }
            circuit!!.send(Messages.objectDetach(agentId, sessionId, listOf(targetLocalId)))
            val attachItemId = root?.attachItemId ?: obj?.attachItemId
            attachmentRlvaGate.releaseDetachedSceneObject(obj, root)
            if (attachItemId != null) {
                val idsToClear = expandAttachmentItemIds(setOf(attachItemId))
                attachmentStateReconciler.recordDetach(idsToClear, recordOptimisticCofRemoval = !isTemporary)
                for (id in idsToClear) {
                    rlva.releaseObject(id)
                }
                if (!isTemporary) {
                    val cofId = currentOutfitFolderId()
                    if (cofId != null) {
                        appearanceBakeCoordinator.enqueueCofMutationAndSync(triggerSync = true) {
                            val _ = cofCoordinator.removeLinksMatching(cofId, idsToClear)
                        }
                    }
                }
            }
            if (rlva.enabled) {
                _rlvaRestrictions.value = rlva.activeRestrictions()
                _rlvaVisionSphere.value = rlva.visionSphereState()
            }
            system("Detaching scene object #$targetLocalId…")
            return OutfitActionResult.Success(itemCount = 1, detail = "Detached worn object #$targetLocalId")
        }
    }

    fun expandAttachmentItemIds(itemIds: Set<UUID>): Set<UUID> {
        with(session) {
            if (itemIds.isEmpty()) return emptySet()
            val out = LinkedHashSet<UUID>(itemIds)
            val cofId = currentOutfitFolderId() ?: return out
            for (entry in _inventory.value.items[cofId].orEmpty()) {
                if (entry.id in itemIds) {
                    if (entry.assetType == AT_LINK && entry.assetId != null) {
                        out += entry.assetId
                    }
                } else if (entry.assetType == AT_LINK && entry.assetId in itemIds) {
                    out += entry.id
                }
            }
            return out
        }
    }

    fun findDisplacedAttachmentItemIds(pointId: Int, excludeIds: Set<UUID>): Set<UUID> {
        with(session) {
            val raw = attachmentStateReconciler.itemIdsAtPoint(pointId, scene, selfId)
            if (raw.isEmpty()) return emptySet()
            val expandedExclude = expandAttachmentItemIds(excludeIds)
            val expanded = expandAttachmentItemIds(raw)
            return expanded.filterNotTo(LinkedHashSet()) { it in expandedExclude }
        }
    }

    private fun canProcessSimulatorAttachmentLifecycle(): Boolean = with(session) {
        _state.value == ConnectionState.CONNECTED &&
            !teleportOrHandoffInFlight() &&
            !teleportInFlight &&
            !transportRecoveryCoordinator.isActive
    }

    private fun canMutateCofFromSimulatorLifecycle(): Boolean = with(session) {
        canProcessSimulatorAttachmentLifecycle() &&
            !attachmentStateReconciler.hasActiveRegionTransition()
    }

    fun scheduleRegionTransitionAttachmentReconcile(epoch: Long) {
        with(session) {
            val graceMs = regionTransitionAttachmentGraceMs
            if (graceMs <= 0L) return
            val job = scope.launch {
                delay(graceMs)
                val outcome = attachmentStateReconciler.onTransitionGraceTimeout(
                    epoch = epoch,
                    scene = scene,
                    selfId = selfId,
                    expandIds = ::expandAttachmentItemIds,
                )
                applyTransitionReconcileOutcome(outcome)
            }
            regionTransitionReconcileJob.getAndSet(job)?.cancel()
        }
    }

    fun applyTransitionReconcileOutcome(outcome: AttachmentStateReconciler.TransitionReconcileResult) {
        with(session) {
            if (!outcome.completed) return
            regionTransitionReconcileJob.getAndSet(null)?.cancel()
            if (outcome.rlvaReleaseIds.isNotEmpty()) {
                for (id in outcome.rlvaReleaseIds) {
                    rlva.releaseObject(id)
                }
                if (rlva.enabled) {
                    _rlvaRestrictions.value = rlva.activeRestrictions()
                    _rlvaVisionSphere.value = rlva.visionSphereState()
                }
            }
            flushDeferredCofRemovals(outcome.cofRemovalItemIds)
        }
    }

    fun flushDeferredCofRemovals(additionalItemIds: Set<UUID> = emptySet()) {
        with(session) {
            if (additionalItemIds.isNotEmpty()) {
                attachmentStateReconciler.enqueueDeferredCofRemovals(additionalItemIds)
            }
            if (!attachmentStateReconciler.hasPendingDeferredCofRemovals()) return
            if (!canMutateCofFromSimulatorLifecycle()) return
            val cofId = currentOutfitFolderId() ?: return
            val candidateItemIds = attachmentStateReconciler.drainDeferredCofRemovals()
            if (candidateItemIds.isEmpty()) return

            val inv = _inventory.value
            val cofLoaded = cofId in inv.loaded
            val selfLocalId = agentIdBacking?.let { scene.findByFullId(it)?.localId }
            val wornIds = attachmentStateReconciler.snapshotAttachedItemIds()
            val visited = HashSet<UUID>()
            val cofIdsToRemove = LinkedHashSet<UUID>()
            for (itemId in candidateItemIds) {
                if (itemId in visited) continue
                val expanded = expandAttachmentItemIds(setOf(itemId))
                visited.addAll(expanded)
                val stillWorn = expanded.any { id ->
                    id in wornIds ||
                        (
                            selfLocalId != null &&
                                scene.findByAttachItemId(id, ownerLocalId = selfLocalId)?.let { obj ->
                                    !obj.isTemporaryOnRez && obj.parentId == selfLocalId && obj.attachmentPoint > 0
                                } == true
                            )
                }
                if (stillWorn) continue
                val alreadyRemovedOptimistically = expanded.any {
                    attachmentStateReconciler.consumeOptimisticCofRemoval(it)
                }
                if (!alreadyRemovedOptimistically && (!cofLoaded || expanded.any { isItemLinkedInCof(cofId, it) })) {
                    cofIdsToRemove.addAll(expanded)
                }
            }
            if (cofIdsToRemove.isNotEmpty()) {
                appearanceBakeCoordinator.enqueueCofMutationAndSync(triggerSync = true) {
                    val _ = cofCoordinator.removeLinksMatching(cofId, cofIdsToRemove)
                }
            }
        }
    }

    fun reconcileAttachmentLifecycle() {
        with(session) {
            val selfId = agentIdBacking ?: return
            val ownerLocalId = scene.findByFullId(selfId)?.localId ?: return
            val events = scene.drainAttachmentLifecycleEvents(ownerLocalId)

            var rlvaChanged = false
            val canProcessLifecycle = canProcessSimulatorAttachmentLifecycle()
            val canMutateCof = canProcessLifecycle && !attachmentStateReconciler.hasActiveRegionTransition()
            val cofId = currentOutfitFolderId()

            for (event in events) {
                when (event) {
                    is SceneStore.AttachmentLifecycleEvent.Attached -> {
                        if (event.isTemporary) {
                            val provisionalIds = LinkedHashSet<UUID>()
                            event.fullId?.takeUnless { it == Messages.NULL_UUID }?.let { provisionalIds.add(it) }
                            event.attachItemId?.takeUnless { it == Messages.NULL_UUID }?.let {
                                provisionalIds.addAll(expandAttachmentItemIds(setOf(it)))
                            }
                            if (provisionalIds.isNotEmpty()) {
                                attachmentStateReconciler.onSimulatorDetached(provisionalIds)
                            }
                            continue
                        }
                        val attachItemId = event.attachItemId?.takeUnless { it == Messages.NULL_UUID } ?: continue
                        attachmentStateReconciler.onSimulatorAttached(
                            attachItemId = attachItemId,
                            fullId = event.fullId,
                            attachmentPoint = event.attachmentPoint,
                            expandIds = ::expandAttachmentItemIds,
                        )
                        val matchedPendingWorldAttach =
                            attachmentStateReconciler.consumePendingWorldAttach(event.localId, event.fullId)
                        val inv = _inventory.value
                        val allowSimulatorDrivenCofAdd = cofId != null && cofId in inv.loaded
                        if (
                            canMutateCof &&
                            cofId != null &&
                            (matchedPendingWorldAttach || allowSimulatorDrivenCofAdd) &&
                            !attachmentStateReconciler.isPendingOptimisticCofAdd(attachItemId) &&
                            !isItemLinkedInCof(cofId, attachItemId)
                        ) {
                            val itemToLink = inv.findItem(attachItemId) ?: InventoryItem(
                                id = attachItemId,
                                parentId = inv.rootId ?: Messages.NULL_UUID,
                                name = event.fullId?.let { _objectProperties.value[it]?.name }?.takeIf { it.isNotBlank() } ?: "Attachment",
                                assetType = 6,
                                invType = 6,
                                description = "",
                                assetId = null,
                            )
                            attachmentStateReconciler.markPendingOptimisticCofAdd(attachItemId)
                            appearanceBakeCoordinator.enqueueConditionalCofMutationAndSync {
                                try {
                                    var mutated = false
                                    val _ = cofCoordinator.syncAddItems(
                                        itemsToLink = listOf(itemToLink),
                                        onCofMutated = { mutated = true },
                                    )
                                    mutated
                                } finally {
                                    attachmentStateReconciler.clearPendingOptimisticCofAdd(attachItemId)
                                }
                            }
                        }
                    }

                    is SceneStore.AttachmentLifecycleEvent.Detached -> {
                        if (event.isTemporary) {
                            val stillWornBySelf = event.fullId?.let { fullId ->
                                scene.findByFullId(fullId)?.let { it.parentId == ownerLocalId && it.attachmentPoint > 0 }
                            } == true
                            if (stillWornBySelf) continue
                            val idsToClear = LinkedHashSet<UUID>()
                            event.fullId?.takeUnless { it == Messages.NULL_UUID }?.let { idsToClear.add(it) }
                            event.attachItemId?.takeUnless { it == Messages.NULL_UUID }?.let {
                                idsToClear.addAll(expandAttachmentItemIds(setOf(it)))
                            }
                            if (idsToClear.isNotEmpty()) {
                                attachmentStateReconciler.onSimulatorDetached(idsToClear)
                                for (id in idsToClear) {
                                    rlva.releaseObject(id)
                                }
                            }
                            for (descendantId in event.descendantFullIds) {
                                rlva.releaseObject(descendantId)
                            }
                            rlvaChanged = true
                            continue
                        }
                        if (!canProcessLifecycle) continue
                        val attachItemId = event.attachItemId ?: continue
                        val stillWornBySelf = scene.findByAttachItemId(attachItemId, ownerLocalId = ownerLocalId)?.let {
                            it.parentId == ownerLocalId && it.attachmentPoint > 0
                        } == true
                        if (stillWornBySelf) continue

                        val idsToClear = expandAttachmentItemIds(setOf(attachItemId))
                        if (!canMutateCof) {
                            if (
                                attachmentStateReconciler.recordTransitionSimulatorDetached(
                                    idsToClear = idsToClear,
                                    fullId = event.fullId,
                                    descendantFullIds = event.descendantFullIds,
                                )
                            ) {
                                continue
                            }
                            if (!canMutateCofFromSimulatorLifecycle()) continue
                        }
                        attachmentStateReconciler.onSimulatorDetached(idsToClear)
                        for (id in idsToClear) {
                            rlva.releaseObject(id)
                        }
                        event.fullId?.let { rlva.releaseObject(it) }
                        for (descendantId in event.descendantFullIds) {
                            rlva.releaseObject(descendantId)
                        }
                        rlvaChanged = true

                        val alreadyRemovedOptimistically = idsToClear.any { attachmentStateReconciler.consumeOptimisticCofRemoval(it) }
                        if (!alreadyRemovedOptimistically && cofId != null) {
                            val inv = _inventory.value
                            val cofLoaded = cofId in inv.loaded
                            if (!cofLoaded || isItemLinkedInCof(cofId, attachItemId)) {
                                appearanceBakeCoordinator.enqueueCofMutationAndSync(triggerSync = true) {
                                    val _ = cofCoordinator.removeLinksMatching(cofId, idsToClear)
                                }
                            }
                        }
                    }
                }
            }

            if (rlvaChanged && rlva.enabled) {
                _rlvaRestrictions.value = rlva.activeRestrictions()
                _rlvaVisionSphere.value = rlva.visionSphereState()
            }

            val transitionOutcome = attachmentStateReconciler.onSceneObjectsObserved(
                scene = scene,
                selfId = selfId,
                expandIds = ::expandAttachmentItemIds,
            )
            applyTransitionReconcileOutcome(transitionOutcome)
            if (!transitionOutcome.completed) {
                flushDeferredCofRemovals()
            }
        }
    }

    private fun sendRezObjectPacket(
        resolved: InventoryItem,
        targetPosition: Vec3? = null,
        rayStart: Vec3? = null,
        rayTargetId: UUID? = null,
        rayEndIsIntersection: Boolean = false,
    ): Vec3 {
        with(session) {
            val p = _agentPosition.value
            val ox = p?.x ?: 128f
            val oy = p?.y ?: 128f
            val oz = p?.z ?: 30f
            val defaultRayStart = Vec3(ox, oy, oz + 0.5f)
            val hasValidTarget = targetPosition != null &&
                targetPosition.x.isFinite() &&
                targetPosition.y.isFinite() &&
                targetPosition.z.isFinite()
            val resolvedRayStart = if (
                hasValidTarget &&
                rayStart != null &&
                rayStart.x.isFinite() &&
                rayStart.y.isFinite() &&
                rayStart.z.isFinite()
            ) {
                rayStart
            } else {
                defaultRayStart
            }
            val rayEnd = if (hasValidTarget) {
                targetPosition
            } else {
                val dx = kotlin.math.cos(bodyYaw) * 2.0f
                val dy = kotlin.math.sin(bodyYaw) * 2.0f
                Vec3(ox + dx, oy + dy, oz)
            }
            val resolvedRayTargetId = if (hasValidTarget) {
                rayTargetId ?: Messages.NULL_UUID
            } else {
                Messages.NULL_UUID
            }
            val resolvedRayEndIsIntersection = if (hasValidTarget) rayEndIsIntersection else false
            val activeGroup = _activeGroupId.value ?: UUID(0, 0)
            circuit!!.send(
                Messages.rezObject(
                    agentId = agentId,
                    sessionId = sessionId,
                    itemId = resolved.id,
                    folderId = resolved.parentId,
                    assetId = resolved.assetId ?: UUID(0, 0),
                    invType = resolved.invType,
                    assetType = resolved.assetType,
                    rayStart = resolvedRayStart,
                    rayEnd = rayEnd,
                    name = resolved.name,
                    description = resolved.description,
                    agentGroupId = activeGroup,
                    itemGroupId = resolved.groupId,
                    creatorId = resolved.creatorId.takeUnless { it == Messages.NULL_UUID } ?: agentId,
                    ownerId = resolved.ownerId.takeUnless { it == Messages.NULL_UUID } ?: agentId,
                    lastOwnerId = resolved.lastOwnerId,
                    baseMask = resolved.baseMask,
                    ownerMask = resolved.ownerMask,
                    groupMask = resolved.groupMask,
                    everyoneMask = resolved.everyoneMask,
                    nextOwnerMask = resolved.nextOwnerMask,
                    groupOwned = resolved.groupOwned,
                    flags = resolved.flags,
                    saleType = resolved.saleType,
                    salePrice = resolved.salePrice,
                    creationDate = resolved.creationDate,
                    rayTargetId = resolvedRayTargetId,
                    rayEndIsIntersection = resolvedRayEndIsIntersection,
                ),
            )
            if (!resolved.canOwnerCopy) {
                scheduleNoCopyRezReconcile(resolved)
            }
            system("Rezzing ${resolved.name}…")
            return rayEnd
        }
    }

    private fun resolveAndValidateRezItem(item: InventoryItem): RezItemValidation {
        with(session) {
            if (!rlva.canRez()) {
                val msg = "Rezzing objects is blocked by RLVa restrictions."
                return RezItemValidation.Invalid(
                    result = OutfitActionResult.BlockedByRlva(msg),
                    errorMessage = msg,
                    typedReason = SessionNoticeReason.RlvaRezRestricted,
                    emitNoticeInResult = true,
                )
            }
            val inv = _inventory.value
            val resolved = inv.resolveItem(item)
            if (inv.isItemInTrash(item) || inv.isItemInTrash(resolved)) {
                val msg = "Restore \"${item.name}\" from Trash before rezzing it."
                return RezItemValidation.Invalid(
                    result = OutfitActionResult.Failed(msg),
                    errorMessage = msg,
                    typedReason = SessionNoticeReason.ItemInTrashBeforeAction(item.name, TrashBlockedAction.REZ),
                    emitNoticeInResult = true,
                )
            }
            val effType = inv.effectiveAssetTypeForResolved(resolved)
            if (effType != 6 && effType != 49) {
                val msg = "\"${resolved.name}\" cannot be rezzed in world."
                return RezItemValidation.Invalid(
                    result = OutfitActionResult.UnsupportedItem(
                        assetType = effType,
                        detail = msg,
                    ),
                    errorMessage = msg,
                    typedReason = SessionNoticeReason.ItemCannotBeRezzed(resolved.name),
                )
            }
            if (resolved.assetType == AT_LINK) {
                val msg = "Open the original item's folder first before rezzing \"${item.name}\"."
                return RezItemValidation.Invalid(
                    result = OutfitActionResult.Failed(msg),
                    errorMessage = msg,
                    typedReason = SessionNoticeReason.RezLinkOpenOriginalFolderFirst(item.name),
                )
            }
            if (!resolved.canOwnerCopy && pendingNoCopyRezzes.containsKey(resolved.id)) {
                val msg = "\"${resolved.name}\" is already being rezzed. Please wait a moment."
                return RezItemValidation.Invalid(
                    result = OutfitActionResult.Failed(msg),
                    errorMessage = msg,
                    typedReason = SessionNoticeReason.ItemAlreadyBeingRezzed(resolved.name),
                    emitNoticeInResult = true,
                )
            }
            return RezItemValidation.Valid(resolved)
        }
    }

    /**
     * Rez an inventory object/mesh at [targetPosition] (or 2 meters in front of our avatar when
     * [targetPosition] is null or non-finite), returning a typed [OutfitActionResult].
     */
    fun rezInventoryItemResult(
        item: InventoryItem,
        targetPosition: Vec3? = null,
        rayStart: Vec3? = null,
        rayTargetId: UUID? = null,
        rayEndIsIntersection: Boolean = false,
    ): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            val resolved = when (val validation = resolveAndValidateRezItem(item)) {
                is RezItemValidation.Valid -> validation.resolved

                is RezItemValidation.Invalid -> {
                    if (validation.emitNoticeInResult) {
                        _notices.tryEmit(ViewerNotice.Error(validation.errorMessage, typedReason = validation.typedReason))
                    }
                    return validation.result
                }
            }
            val hasValidTarget = targetPosition != null &&
                targetPosition.x.isFinite() &&
                targetPosition.y.isFinite() &&
                targetPosition.z.isFinite()
            val _ = sendRezObjectPacket(
                resolved = resolved,
                targetPosition = targetPosition,
                rayStart = rayStart,
                rayTargetId = rayTargetId,
                rayEndIsIntersection = rayEndIsIntersection,
            )
            val detail = if (hasValidTarget) {
                "Rezzed ${resolved.name} in world"
            } else {
                "Rezzed ${resolved.name} in front of avatar"
            }
            return OutfitActionResult.Success(itemCount = 1, detail = detail)
        }
    }

    /**
     * Rez an inventory object at [targetPosition] (or 2 meters in front of our avatar when
     * [targetPosition] is null or non-finite) with authentic metadata and CRC32, returning the target rez position.
     */
    fun rezInventoryItem(
        item: InventoryItem,
        targetPosition: Vec3? = null,
        rayStart: Vec3? = null,
        rayTargetId: UUID? = null,
        rayEndIsIntersection: Boolean = false,
    ): Vec3 {
        with(session) {
            requireConnected()
            val resolved = when (val validation = resolveAndValidateRezItem(item)) {
                is RezItemValidation.Valid -> validation.resolved

                is RezItemValidation.Invalid -> {
                    _notices.tryEmit(ViewerNotice.Error(validation.errorMessage, typedReason = validation.typedReason))
                    throw IllegalArgumentException(validation.errorMessage)
                }
            }
            return sendRezObjectPacket(
                resolved = resolved,
                targetPosition = targetPosition,
                rayStart = rayStart,
                rayTargetId = rayTargetId,
                rayEndIsIntersection = rayEndIsIntersection,
            )
        }
    }

    /**
     * Returns true when restoring [resolved] via `RezRestoreToWorld` must be blocked due to the
     * Second Life no-copy item-loss safety guard.
     */
    fun isNoCopyRestoreToWorldBlocked(
        resolved: InventoryItem,
        allowNoCopyOverride: Boolean = session.allowNoCopyRezRestoreToWorld,
    ): Boolean = with(session) {
        if (resolved.canOwnerCopy || allowNoCopyOverride) return false
        val platform = _gridCapabilityProfile.value.platform
        platform != GridPlatform.OPENSIM && platform != GridPlatform.LOCAL
    }

    private fun sendRezRestoreToWorldPacket(resolved: InventoryItem) {
        with(session) {
            circuit!!.send(
                Messages.rezRestoreToWorld(
                    agentId = agentId,
                    sessionId = sessionId,
                    itemId = resolved.id,
                    folderId = resolved.parentId,
                    assetId = resolved.assetId ?: UUID(0, 0),
                    invType = resolved.invType,
                    assetType = resolved.assetType,
                    name = resolved.name,
                    description = resolved.description,
                    itemGroupId = resolved.groupId,
                    creatorId = resolved.creatorId.takeUnless { it == Messages.NULL_UUID } ?: agentId,
                    ownerId = resolved.ownerId.takeUnless { it == Messages.NULL_UUID } ?: agentId,
                    lastOwnerId = resolved.lastOwnerId,
                    baseMask = resolved.baseMask,
                    ownerMask = resolved.ownerMask,
                    groupMask = resolved.groupMask,
                    everyoneMask = resolved.everyoneMask,
                    nextOwnerMask = resolved.nextOwnerMask,
                    groupOwned = resolved.groupOwned,
                    flags = resolved.flags,
                    saleType = resolved.saleType,
                    salePrice = resolved.salePrice,
                    creationDate = resolved.creationDate,
                ),
            )
            if (!resolved.canOwnerCopy) {
                scheduleNoCopyRezReconcile(resolved)
            }
            system("Restoring ${resolved.name} to last position…")
        }
    }

    /**
     * Restore a single inventory object/mesh to its last recorded in-world position and rotation
     * using `RezRestoreToWorld` (Low 425 Unencoded).
     *
     * Reuses [resolveAndValidateRezItem] for RLVa `@rez=n`, Trash, asset-type, link, and in-flight
     * no-copy checks, and enforces the Second Life no-copy safety guard unless [allowNoCopyOverride]
     * is explicitly enabled or the connected grid is OpenSim/local.
     */
    fun restoreInventoryItemToWorldResult(
        item: InventoryItem,
        allowNoCopyOverride: Boolean = session.allowNoCopyRezRestoreToWorld,
    ): OutfitActionResult = with(session) {
        if (!isConnectedForOutfitAction()) {
            val _ = _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
            return OutfitActionResult.NotConnected
        }
        val resolved = when (val validation = resolveAndValidateRezItem(item)) {
            is RezItemValidation.Valid -> validation.resolved

            is RezItemValidation.Invalid -> {
                if (validation.emitNoticeInResult) {
                    val _ = _notices.tryEmit(ViewerNotice.Error(validation.errorMessage, typedReason = validation.typedReason))
                }
                return validation.result
            }
        }
        if (isNoCopyRestoreToWorldBlocked(resolved, allowNoCopyOverride = allowNoCopyOverride)) {
            val msg = "Restoring no-copy item \"${resolved.name}\" to its last position is blocked on Second Life to prevent permanent item loss. Use Rez in World instead."
            val _ = _notices.tryEmit(
                ViewerNotice.Error(
                    msg,
                    typedReason = SessionNoticeReason.RestoreToWorldNoCopyBlocked(resolved.name),
                ),
            )
            return OutfitActionResult.Failed(msg)
        }
        sendRezRestoreToWorldPacket(resolved)
        OutfitActionResult.Success(
            itemCount = 1,
            detail = "Restored ${resolved.name} to last position",
        )
    }

    /**
     * Batch-restore multiple inventory objects/meshes to their last recorded in-world positions
     * using paced `RezRestoreToWorld` UDP packets ([UDP_BULK_THROTTLE_MS] between sends).
     *
     * Reports progress via [onProgress] and returns a [BulkInventoryResult] summarizing restored
     * and skipped/failed items.
     */
    suspend fun restoreInventoryItemsToWorldResult(
        items: List<InventoryItem>,
        allowNoCopyOverride: Boolean = session.allowNoCopyRezRestoreToWorld,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult = with(session) {
        if (!isConnectedForOutfitAction()) {
            val _ = _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
            return BulkInventoryResult(
                succeeded = 0,
                failed = items.size,
                failedIds = items.mapTo(LinkedHashSet()) { it.id },
                errors = listOf("Not connected to Second Life"),
                outfitFailures = listOf(OutfitActionResult.NotConnected),
            )
        }
        val uniqueItems = items.distinctBy { it.id }
        val total = uniqueItems.size
        if (total == 0) {
            return BulkInventoryResult(succeeded = 0, failed = 0)
        }
        var succeeded = 0
        var failed = 0
        val errors = ArrayList<String>()
        val outfitFailures = ArrayList<OutfitActionResult>()
        val failedIds = LinkedHashSet<UUID>()
        var sentPackets = 0

        uniqueItems.forEachIndexed { index, item ->
            if (sentPackets > 0) {
                delay(UDP_BULK_THROTTLE_MS)
            }
            when (val res = restoreInventoryItemToWorldResult(item, allowNoCopyOverride = allowNoCopyOverride)) {
                is OutfitActionResult.Success -> {
                    succeeded++
                    sentPackets++
                }

                is OutfitActionResult.Failed -> {
                    failed++
                    val _ = failedIds.add(item.id)
                    val _ = errors.add(res.reason)
                    val _ = outfitFailures.add(res)
                }

                is OutfitActionResult.BlockedByRlva -> {
                    failed++
                    val _ = failedIds.add(item.id)
                    res.reason?.let { val _ = errors.add(it) }
                    val _ = outfitFailures.add(res)
                }

                is OutfitActionResult.UnsupportedItem -> {
                    failed++
                    val _ = failedIds.add(item.id)
                    res.detail?.let { val _ = errors.add(it) }
                    val _ = outfitFailures.add(res)
                }

                OutfitActionResult.NotConnected -> {
                    failed++
                    val _ = failedIds.add(item.id)
                    val _ = errors.add("Not connected to Second Life")
                    val _ = outfitFailures.add(res)
                }

                is OutfitActionResult.MandatoryBodyPart,
                is OutfitActionResult.NotWorn,
                -> {
                    failed++
                    val _ = failedIds.add(item.id)
                    val _ = outfitFailures.add(res)
                }
            }
            onProgress(index + 1, total)
        }

        BulkInventoryResult(
            succeeded = succeeded,
            failed = failed,
            failedIds = failedIds,
            errors = errors,
            outfitFailures = outfitFailures,
        )
    }

    private fun validateFolderForOutfitWear(
        folderId: UUID,
        inv: InventoryState = session._inventory.value,
    ): OutfitActionResult.Failed? {
        with(session) {
            val cofId = inv.currentOutfitFolderId()
            if (folderId == cofId || inv.isCurrentOutfitFolder(folderId)) {
                val msg = "Current Outfit cannot be worn as an outfit folder."
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        msg,
                        typedReason = SessionNoticeReason.CurrentOutfitFolderActionDisallowed(OutfitFolderAction.WEAR),
                    ),
                )
                return OutfitActionResult.Failed(msg)
            }
            val trashId = inv.trashFolderId()
            if (inv.folders[folderId]?.typeDefault == 14 || (trashId != null && inv.isInSubtree(folderId, trashId))) {
                val msg = "Restore this folder from Trash before wearing it as an outfit."
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        msg,
                        typedReason = SessionNoticeReason.FolderInTrashBeforeOutfitAction(OutfitFolderAction.WEAR),
                    ),
                )
                return OutfitActionResult.Failed(msg)
            }
            return null
        }
    }

    private fun unresolvedFolderOutfitLinks(
        rawItems: List<InventoryItem>,
        inv: InventoryState,
    ): List<InventoryItem> = with(session) {
        rawItems.mapNotNull { item ->
            val resolution = wearingLinkResolver.resolve(item, inv) as? WearingLinkResolution.NeedsFetch
                ?: return@mapNotNull null
            val isAttachmentLink = resolution.unresolvedLink.invType == 6 ||
                resolution.unresolvedLink.invType == 17 ||
                resolution.unresolvedLink.invType == 22
            if (isAttachmentLink || allWornWearables().none { it.itemId == resolution.targetId && it.assetId != Messages.NULL_UUID }) {
                resolution.unresolvedLink
            } else {
                null
            }
        }
    }

    /**
     * Serialized suspend entry point for batch-wearing all wearable (`assetType` 5, 13) and
     * attachment (`assetType` 6, 49) items inside [folderId] (e.g. Unpack and Wear).
     *
     * Validates connection and Current Outfit / Trash exclusions both before and after acquiring
     * [outfitMutationMutex] via [withOutfitMutationLock], prefetches unloaded link targets and
     * materializes library items outside the mutex before re-acquiring the lock for planning and
     * commit, preserves additive wear semantics and attachment-only wearing while
     * `wearablesSyncedFromServer` is false, and returns a typed [OutfitActionResult].
     */
    suspend fun wearFolderOutfitItemsResult(folderId: UUID): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                val _ = _notices.tryEmit(
                    ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected),
                )
                return OutfitActionResult.NotConnected
            }
            validateFolderForOutfitWear(folderId)?.let { return it }
            val inv = _inventory.value
            val rawItems = inv.items[folderId].orEmpty()
            val unresolvedLinks = unresolvedFolderOutfitLinks(rawItems, inv)
            if (unresolvedLinks.isNotEmpty() && hasItemFetchCapability()) {
                if (!wornWearablesStore.isSyncedFromServer) {
                    wearablesRequestSent.set(true)
                    circuit?.send(Messages.agentWearablesRequest(agentId, sessionId))
                    val syncMsg = "Syncing current wearables from server; try again in a moment"
                    val _ = _notices.tryEmit(
                        ViewerNotice.Error(syncMsg, typedReason = SessionNoticeReason.WearablesSyncingFromServer),
                    )
                    val hasUnresolvedAttachmentLinks = unresolvedLinks.any {
                        it.invType == 6 || it.invType == 17 || it.invType == 22
                    }
                    if (hasUnresolvedAttachmentLinks) {
                        ensureLinkTargetsLoaded(unresolvedLinks)
                        if (!isConnectedForOutfitAction()) {
                            val _ = _notices.tryEmit(
                                ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected),
                            )
                            return OutfitActionResult.NotConnected
                        }
                        validateFolderForOutfitWear(folderId)?.let { return it }
                    }
                    val result = applyFolderOutfitItemsResult(
                        folderId = folderId,
                        notifyUnsyncedWearables = false,
                    )
                    return if (result is OutfitActionResult.Success && result.itemCount == 0 && !wornWearablesStore.isSyncedFromServer) {
                        OutfitActionResult.Failed(syncMsg)
                    } else {
                        result
                    }
                }
                ensureLinkTargetsLoaded(unresolvedLinks)
                if (!isConnectedForOutfitAction()) {
                    val _ = _notices.tryEmit(
                        ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected),
                    )
                    return OutfitActionResult.NotConnected
                }
                validateFolderForOutfitWear(folderId)?.let { return it }
            }
            return applyFolderOutfitItemsResult(folderId = folderId, notifyUnsyncedWearables = true)
        }
    }

    private fun prepareFolderOutfitItems(
        folderId: UUID,
        notifyUnsyncedWearables: Boolean = true,
    ): PreparedFolderOutfitItems {
        with(session) {
            val inv = _inventory.value
            val rawItems = inv.items[folderId].orEmpty()
            val updatedWearables = LinkedHashMap<WearableType, MutableList<WornWearable>>()
            for ((slot, existingList) in wornWearables.value) {
                if (existingList.isNotEmpty()) {
                    updatedWearables[slot] = existingList.toMutableList()
                }
            }
            val appliedWearableEntries = mutableListOf<Pair<WearableType, InventoryItem>>()
            val appliedWearables = mutableListOf<InventoryItem>()
            val modifiedStackableSlots = LinkedHashSet<WearableType>()
            val replacedIds = HashSet<UUID>()
            val attachmentRawItems = mutableListOf<InventoryItem>()
            val attachments = mutableListOf<InventoryItem>()
            var unresolvedWearables = 0
            var unresolvedAttachments = 0
            var unsyncedWearablesSkipped = false
            var limitNotified = false
            var rlvaBlocked = false
            val wearablesSynced = wornWearablesStore.isSyncedFromServer
            val wearableCandidates = mutableListOf<Pair<WearableType, InventoryItem>>()
            val nonWearableItems = mutableListOf<InventoryItem>()
            for (rawItem in rawItems) {
                val slot = resolveWearableSlot(rawItem, inv)
                if (slot != null) {
                    wearableCandidates += slot to rawItem
                } else {
                    nonWearableItems += rawItem
                }
            }
            val orderedWearableCandidates = WearableLayerOrderCodec.sortBySlotOrder(
                entries = wearableCandidates,
                slotOf = { it.first },
                descriptionOf = { (_, rawItem) -> rawItem.description },
            )
            for ((slot, rawItem) in orderedWearableCandidates) {
                val resolved = inv.resolveItem(rawItem)
                if (inv.isItemInTrash(rawItem) || inv.isItemInTrash(resolved)) {
                    unresolvedWearables++
                    continue
                }
                val item = resolveLinkedItem(rawItem, inv)
                if (!wearablesSynced) {
                    unsyncedWearablesSkipped = true
                    continue
                }
                val layerName = slot.rlvaName
                val existingList = updatedWearables[slot].orEmpty()
                val resolvedAssetId = item.assetId?.takeUnless { it == Messages.NULL_UUID }
                val matchingExisting = existingList.firstOrNull { it.itemId == item.id }
                val effectiveAssetId = resolvedAssetId
                    ?: matchingExisting?.assetId?.takeUnless { it == Messages.NULL_UUID }
                if (effectiveAssetId == null) {
                    unresolvedWearables++
                    continue
                }
                val newWorn = WornWearable(
                    wearableType = slot,
                    itemId = item.id,
                    assetId = effectiveAssetId,
                    name = item.name.ifBlank { slot.label },
                )
                if (!slot.allowsMultipleLayers) {
                    val replacedInSlot = existingList.map { it.itemId }.filter { it != item.id }
                    if (!rlva.canAddOutfit(layerName) || (replacedInSlot.isNotEmpty() && !rlva.canRemoveOutfit(layerName))) {
                        rlvaBlocked = true
                        continue
                    }
                    val alreadyInSlot = existingList.any { it.itemId == item.id }
                    val currentTotal = updatedWearables.values.sumOf { it.size }
                    val newTotal = currentTotal - replacedInSlot.size + if (alreadyInSlot) 0 else 1
                    if (newTotal > WearableType.MAX_WORN_WEARABLES) {
                        if (!limitNotified) {
                            val _ = _notices.tryEmit(
                                ViewerNotice.Error(
                                    text = "Cannot wear more than ${WearableType.MAX_WORN_WEARABLES} wearables at once",
                                    typedReason = SessionNoticeReason.MaxWornWearablesExceeded(WearableType.MAX_WORN_WEARABLES),
                                    expectedUserError = true,
                                ),
                            )
                            limitNotified = true
                        }
                        continue
                    }
                    replacedIds += replacedInSlot
                    updatedWearables[slot] = mutableListOf(newWorn)
                    appliedWearableEntries += slot to rawItem
                    appliedWearables += item
                } else {
                    if (!rlva.canAddOutfit(layerName)) {
                        rlvaBlocked = true
                        continue
                    }
                    val alreadyInSlot = existingList.any { it.itemId == item.id }
                    if (!alreadyInSlot && updatedWearables.values.sumOf { it.size } >= WearableType.MAX_WORN_WEARABLES) {
                        if (!limitNotified) {
                            val _ = _notices.tryEmit(
                                ViewerNotice.Error(
                                    text = "Cannot wear more than ${WearableType.MAX_WORN_WEARABLES} wearables at once",
                                    typedReason = SessionNoticeReason.MaxWornWearablesExceeded(WearableType.MAX_WORN_WEARABLES),
                                    expectedUserError = true,
                                ),
                            )
                            limitNotified = true
                        }
                        continue
                    }
                    val bucket = updatedWearables.getOrPut(slot) { mutableListOf() }
                    val existingIdx = bucket.indexOfFirst { it.itemId == item.id }
                    if (existingIdx >= 0) {
                        bucket[existingIdx] = newWorn
                    } else {
                        bucket.add(newWorn)
                    }
                    val _ = replacedIds.remove(item.id)
                    val _ = modifiedStackableSlots.add(slot)
                    appliedWearableEntries += slot to rawItem
                    appliedWearables += item
                }
            }
            for (rawItem in nonWearableItems) {
                val resolution = wearingLinkResolver.resolve(rawItem, inv)
                val resolved = when (resolution) {
                    is WearingLinkResolution.Resolved -> resolution.targetItem

                    is WearingLinkResolution.NeedsFetch -> resolution.unresolvedLink

                    is WearingLinkResolution.InTrash,
                    is WearingLinkResolution.Broken,
                    -> inv.resolveItem(rawItem)
                }
                val effType = inv.effectiveAssetTypeForResolved(resolved)
                when {
                    effType == 6 || effType == 49 -> {
                        if (resolution is WearingLinkResolution.InTrash || resolution is WearingLinkResolution.Broken) {
                            unresolvedAttachments++
                            continue
                        }
                        val item = resolveLinkedItem(rawItem, inv)
                        val targetId = inv.linkTargetId(item)
                        if (attachmentRlvaGate.canAttachInventoryItem(
                                itemId = rawItem.id,
                                targetId = targetId,
                                attachmentPt = 0,
                                add = true,
                            ).isAllowed
                        ) {
                            attachmentRawItems += rawItem
                            attachments += item
                        } else {
                            rlvaBlocked = true
                        }
                    }

                    rawItem.assetType == AT_LINK && rawItem.invType == 18 -> unresolvedWearables++
                }
            }
            if (unsyncedWearablesSkipped && notifyUnsyncedWearables) {
                wearablesRequestSent.set(true)
                circuit?.send(Messages.agentWearablesRequest(agentId, sessionId))
                val _ = _notices.tryEmit(ViewerNotice.Error("Syncing current wearables from server; try again in a moment", typedReason = SessionNoticeReason.WearablesSyncingFromServer))
            }
            val totalUnresolved = unresolvedWearables + unresolvedAttachments
            if (totalUnresolved > 0) {
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        text = "Skipped $totalUnresolved broken outfit link${if (totalUnresolved == 1) "" else "s"}",
                        typedReason = SessionNoticeReason.BrokenOutfitLinksSkipped(totalUnresolved),
                        reasonCode = ViewerNotice.REASON_BROKEN_OUTFIT_LINKS,
                    ),
                )
                if (unresolvedWearables > 0 && appliedWearables.isEmpty()) {
                    requestAgentWearables()
                }
            }
            return PreparedFolderOutfitItems(
                inv = inv,
                updatedWearables = updatedWearables,
                appliedWearableEntries = appliedWearableEntries,
                appliedWearables = appliedWearables,
                modifiedStackableSlots = modifiedStackableSlots,
                replacedIds = replacedIds,
                attachmentRawItems = attachmentRawItems,
                attachments = attachments,
                rlvaBlocked = rlvaBlocked,
                unsyncedWearablesSkipped = unsyncedWearablesSkipped,
                limitNotified = limitNotified,
            )
        }
    }

    private fun commitFolderOutfitItems(
        folderId: UUID,
        updatedWearables: Map<WearableType, List<WornWearable>>,
        appliedWearables: List<InventoryItem>,
        appliedWearableSlots: Set<WearableType>,
        attachments: List<InventoryItem>,
        replacedIds: Set<UUID>,
        modifiedStackableSlots: Set<WearableType>,
        rlvaBlocked: Boolean,
    ): Int {
        with(session) {
            val wearableSnapshot = updatedWearables.filterValues { it.isNotEmpty() }.mapValues { (_, list) -> list.toList() }
            var layerPlan = WearableLayerOrderPlanner.plan(wearableSnapshot)
            var committedStackableOrder = buildStackableOrderBySlot(wearableSnapshot, modifiedStackableSlots)
            val count = appliedWearables.size + attachments.size
            val optimisticCofAddIds = LinkedHashSet<UUID>()
            enqueueGuardedWearableLayerOrderMutation(
                stackableOrderBySlot = committedStackableOrder,
                guardLayerOrder = count > 0 && committedStackableOrder.isNotEmpty(),
                triggerSync = true,
                mutateLocalState = {
                    if (appliedWearables.isNotEmpty()) {
                        val committedSnapshot = commitWearableUpdateAndTransmit(
                            invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.DiffBased(
                                forcedFullSlots = appliedWearableSlots,
                            ),
                        ) { current ->
                            val merged = LinkedHashMap(current)
                            for (slot in appliedWearableSlots) {
                                val layers = wearableSnapshot[slot].orEmpty()
                                if (layers.isEmpty()) merged.remove(slot) else merged[slot] = layers
                            }
                            merged
                        }
                        layerPlan = WearableLayerOrderPlanner.plan(committedSnapshot)
                        committedStackableOrder = buildStackableOrderBySlot(committedSnapshot, modifiedStackableSlots)
                    }
                    if (attachments.isNotEmpty()) {
                        optimisticCofAddIds += transmitBatchAttachments(
                            attachments,
                            _inventory.value,
                            recordOptimisticCofAdds = true,
                        )
                    }
                    if (count == 0 && rlvaBlocked) {
                        val _ = _notices.tryEmit(ViewerNotice.Error("Outfit changes are restricted by RLVa", typedReason = SessionNoticeReason.RlvaOutfitRestricted))
                    }
                },
                shouldEnqueueCofSync = { count > 0 },
                cofMutation = {
                    cofCoordinator.syncAddItems(
                        itemsToLink = appliedWearables + attachments,
                        replacedItemIds = replacedIds,
                        wearableOrderDescriptions = layerPlan.descriptionsByTargetId,
                    )
                },
                resolveStackableOrderAfterMutation = { committedStackableOrder },
                onFinally = {
                    attachmentStateReconciler.clearPendingOptimisticCofAdds(optimisticCofAddIds)
                },
            )
            if (count > 0) {
                val folderName = _inventory.value.folders[folderId]?.name ?: "folder"
                system("Wearing $count item${if (count == 1) "" else "s"} from $folderName…")
            }
            return count
        }
    }

    fun transmitBatchAttachments(
        attachmentItems: List<InventoryItem>,
        inv: InventoryState,
        recordOptimisticCofAdds: Boolean = false,
        attachmentPointByItemId: Map<UUID, Int> = emptyMap(),
        forceRezTargetIds: Set<UUID> = emptySet(),
    ): Set<UUID> {
        with(session) {
            if (attachmentItems.isEmpty()) return emptySet()
            val resolveTargetId: (UUID) -> UUID = { id -> inv.findItem(id)?.let { inv.linkTargetId(it) } ?: id }
            val plan = attachmentStateReconciler.planBatchAttach(
                candidates = attachmentItems,
                scene = scene,
                selfId = agentId,
                targetIdOf = { inv.linkTargetId(it) },
                resolveTargetId = resolveTargetId,
                forceRezTargetIds = forceRezTargetIds,
            )
            if (plan.itemsToRez.isEmpty()) return emptySet()
            val batchPendingIds = LinkedHashSet<UUID>()
            val optimisticCofAddIds = if (recordOptimisticCofAdds) LinkedHashSet<UUID>() else null
            val rezItems = plan.itemsToRez.map { att ->
                val targetId = inv.linkTargetId(att)
                val resolved = inv.resolveItem(att)
                val resolvedPointId = attachmentPointByItemId[targetId] ?: attachmentPointByItemId[att.id] ?: 0
                val basePt = resolvedPointId.coerceAtLeast(0) and 0x7F
                batchPendingIds += targetId
                batchPendingIds += att.id
                if (optimisticCofAddIds != null && targetId != Messages.NULL_UUID) {
                    optimisticCofAddIds += targetId
                }
                Messages.AttachmentRezItem(
                    itemId = targetId,
                    ownerId = resolved.ownerId.takeUnless { it == Messages.NULL_UUID } ?: agentId,
                    attachmentPt = basePt or Messages.ATTACHMENT_ADD_FLAG,
                    itemFlags = resolved.flags.toLong(),
                    groupMask = resolved.groupMask,
                    everyoneMask = resolved.everyoneMask,
                    nextOwnerMask = resolved.nextOwnerMask,
                    name = resolved.name,
                    description = resolved.description,
                )
            }
            attachmentStateReconciler.recordBatchPendingAttach(
                itemIds = batchPendingIds,
                scene = scene,
                selfId = agentId,
                resolveTargetId = resolveTargetId,
                optimisticCofAddItemIds = optimisticCofAddIds ?: emptySet(),
            )
            try {
                for (pkt in Messages.rezMultipleAttachmentsFromInvChunked(agentId, sessionId, rezItems, firstDetachAll = false)) {
                    circuit!!.send(pkt)
                }
            } catch (t: Throwable) {
                if (optimisticCofAddIds != null) {
                    attachmentStateReconciler.clearPendingOptimisticCofAdds(optimisticCofAddIds)
                }
                throw t
            }
            return optimisticCofAddIds ?: emptySet()
        }
    }

    private fun folderOutfitCommitResult(
        folderId: UUID,
        count: Int,
        rlvaBlocked: Boolean,
        unsyncedWearablesSkipped: Boolean,
        limitNotified: Boolean,
    ): OutfitActionResult = with(session) {
        when {
            count > 0 -> {
                val folderName = _inventory.value.folders[folderId]?.name ?: "folder"
                OutfitActionResult.Success(
                    itemCount = count,
                    detail = "Wearing $count item${if (count == 1) "" else "s"} from $folderName…",
                )
            }

            rlvaBlocked -> OutfitActionResult.BlockedByRlva("Outfit changes are restricted by RLVa")

            unsyncedWearablesSkipped -> OutfitActionResult.Failed(
                "Syncing current wearables from server; try again in a moment",
            )

            limitNotified -> OutfitActionResult.Failed(
                "Cannot wear more than ${WearableType.MAX_WORN_WEARABLES} wearables at once",
            )

            else -> OutfitActionResult.Success(itemCount = 0)
        }
    }

    private suspend fun applyFolderOutfitItemsResult(
        folderId: UUID,
        notifyUnsyncedWearables: Boolean = true,
    ): OutfitActionResult {
        with(session) {
            val phase1 = withOutfitMutationLock(folderId = folderId) {
                if (!isConnectedForOutfitAction()) {
                    val _ = _notices.tryEmit(
                        ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected),
                    )
                    return@withOutfitMutationLock FolderOutfitPhase1Result.Completed(OutfitActionResult.NotConnected)
                }
                validateFolderForOutfitWear(folderId)?.let {
                    return@withOutfitMutationLock FolderOutfitPhase1Result.Completed(it)
                }
                val prepared = prepareFolderOutfitItems(
                    folderId = folderId,
                    notifyUnsyncedWearables = notifyUnsyncedWearables,
                )
                if (!containsLibraryItems(prepared.inv, prepared.appliedWearableEntries, prepared.attachmentRawItems)) {
                    val count = commitFolderOutfitItems(
                        folderId = folderId,
                        updatedWearables = prepared.updatedWearables,
                        appliedWearables = prepared.appliedWearables,
                        appliedWearableSlots = prepared.appliedWearableEntries.mapTo(HashSet()) { it.first },
                        attachments = prepared.attachments,
                        replacedIds = prepared.replacedIds,
                        modifiedStackableSlots = prepared.modifiedStackableSlots,
                        rlvaBlocked = prepared.rlvaBlocked,
                    )
                    return@withOutfitMutationLock FolderOutfitPhase1Result.Completed(
                        folderOutfitCommitResult(
                            folderId = folderId,
                            count = count,
                            rlvaBlocked = prepared.rlvaBlocked,
                            unsyncedWearablesSkipped = prepared.unsyncedWearablesSkipped,
                            limitNotified = prepared.limitNotified,
                        ),
                    )
                }
                FolderOutfitPhase1Result.NeedsLibraryMaterialization(prepared)
            }
            val prepared = when (phase1) {
                is FolderOutfitPhase1Result.Completed -> return phase1.result
                is FolderOutfitPhase1Result.NeedsLibraryMaterialization -> phase1.prepared
            }
            val sourceFolderName = prepared.inv.folders[folderId]?.name?.trim().takeUnless { it.isNullOrBlank() } ?: "folder"
            val materialized = materializeLibraryOutfitItems(
                sourceName = sourceFolderName,
                fixedDestinationFolderId = null,
                wearableEntries = prepared.appliedWearableEntries,
                attachmentItems = prepared.attachmentRawItems,
                keepNonLibraryItem = { raw -> resolveLinkedItem(raw, _inventory.value) },
            )
            if (materialized.failureMessage != null) {
                return OutfitActionResult.Failed(materialized.failureMessage)
            }
            if (!isConnectedForOutfitAction()) {
                val _ = _notices.tryEmit(
                    ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected),
                )
                return OutfitActionResult.NotConnected
            }
            return withOutfitMutationLock(folderId = folderId) {
                if (!isConnectedForOutfitAction()) {
                    val _ = _notices.tryEmit(
                        ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected),
                    )
                    return@withOutfitMutationLock OutfitActionResult.NotConnected
                }
                validateFolderForOutfitWear(folderId)?.let { return@withOutfitMutationLock it }
                val freshInv = _inventory.value
                val freshPlan = planWearOutfitItems(
                    inv = freshInv,
                    wearableItems = materialized.wearableEntries,
                    attachmentItems = materialized.attachmentItems,
                    gestureItems = emptyList(),
                    replace = false,
                    sortWearablesByDescription = false,
                )
                if (freshPlan.limitExceeded) {
                    val _ = _notices.tryEmit(
                        ViewerNotice.Error(
                            text = "Cannot wear more than ${WearableType.MAX_WORN_WEARABLES} wearables at once",
                            typedReason = SessionNoticeReason.MaxWornWearablesExceeded(WearableType.MAX_WORN_WEARABLES),
                            expectedUserError = true,
                        ),
                    )
                }
                val effectiveModifiedStackableSlots = freshPlan.appliedWearableEntries
                    .mapNotNullTo(LinkedHashSet()) { (slot, _) -> slot.takeIf { it.allowsMultipleLayers } }
                val rlvaBlocked = prepared.rlvaBlocked || freshPlan.rlvaBlockedCount > 0
                val count = commitFolderOutfitItems(
                    folderId = folderId,
                    updatedWearables = freshPlan.updatedWearables,
                    appliedWearables = freshPlan.appliedWearableItems,
                    appliedWearableSlots = freshPlan.appliedWearableEntries.mapTo(HashSet()) { it.first },
                    attachments = freshPlan.validatedAttachmentItems,
                    replacedIds = freshPlan.removedWearableIds,
                    modifiedStackableSlots = effectiveModifiedStackableSlots,
                    rlvaBlocked = rlvaBlocked,
                )
                folderOutfitCommitResult(
                    folderId = folderId,
                    count = count,
                    rlvaBlocked = rlvaBlocked,
                    unsyncedWearablesSkipped = prepared.unsyncedWearablesSkipped,
                    limitNotified = prepared.limitNotified || freshPlan.limitExceeded,
                )
            }
        }
    }

    /** Copy an item from a rezzed task's contents into an agent inventory folder (`MoveTaskInventory`). */
    fun copyTaskInventoryToFolder(localId: Long, folderId: UUID, itemId: UUID) {
        with(session) {
            requireConnected()
            val expectedCircuit = circuit!!
            val reqAgentId = agentId
            val reqSessionId = sessionId
            expectedCircuit.send(Messages.moveTaskInventory(reqAgentId, reqSessionId, folderId, localId, itemId))
            markInventoryFolderStale(folderId)
            // Refresh the contents list once the simulator has had a chance to process
            // MoveTaskInventory; an immediate request could race it and cache pre-move
            // contents, and debouncing coalesces rapid batch copies into one request.
            scheduleTaskInventoryRefresh(
                localId = localId,
                expectedCircuit = expectedCircuit,
                reqAgentId = reqAgentId,
                reqSessionId = reqSessionId,
            )
        }
    }

    fun createGroupAdmin(): GroupAdminController = with(session) {
        GroupAdminController(
            http = http,
            endpointPolicy = endpointPolicy,
            banListCapUrl = { _capabilities.value["GroupBanList"] },
            requireConnected = { requireConnected() },
            agentId = { agentId },
            sessionId = { sessionId },
            sendPacket = { packet -> circuit!!.send(packet) },
            requestNames = { ids -> requestNames(ids.toList()) },
            requestGroupProfile = { gid -> requestGroupProfile(gid) },
            requestGroupRoles = { gid -> requestGroupRoles(gid) },
            requestAgentDataUpdate = {
                if (_state.value == ConnectionState.CONNECTED) {
                    circuit?.send(Messages.agentDataUpdateRequest(agentId, sessionId))
                }
            },
            onMembersBanned = { gid, bannedIds ->
                val bannedSet = bannedIds.toSet()
                synchronized(memberRosterPublishLock) {
                    activeMemberRequests[gid]?.let { activeReqId ->
                        memberBuffers[activeReqId]?.let { buf ->
                            synchronized(buf) {
                                var removed = 0
                                for (id in bannedSet) {
                                    buf.entries.remove(id)?.let { removedMember ->
                                        removed++
                                        buf.totalContribution = (buf.totalContribution - removedMember.contribution).coerceAtLeast(0)
                                    }
                                    val _ = buf.pendingNameRequests.remove(id)
                                }
                                if (removed > 0) {
                                    buf.receivedCount = (buf.receivedCount - removed).coerceAtLeast(buf.entries.size)
                                    buf.totalCount = (buf.totalCount - removed).coerceAtLeast(buf.receivedCount)
                                }
                            }
                        }
                    }
                    val updated = groupMembersBacking.computeIfPresent(gid) { _, state ->
                        var removedContribution = 0
                        val remaining = ArrayList<GroupMember>(state.members.size)
                        for (member in state.members) {
                            if (member.agentId in bannedSet) {
                                removedContribution += member.contribution
                            } else {
                                val _ = remaining.add(member)
                            }
                        }
                        state.copy(
                            totalCount = (state.totalCount - bannedSet.size).coerceAtLeast(remaining.size),
                            members = remaining,
                            totalContribution = state.totalContribution?.let { (it - removedContribution).coerceAtLeast(0) },
                        )
                    }
                    if (updated != null) {
                        _groupMembers.value = groupMembersBacking.toMap()
                    }
                }
            },
            onSystemMessage = { msg -> system(msg) },
            onTypedErrorNotice = { reason, msg -> val _ = _notices.tryEmit(ViewerNotice.Error(msg, typedReason = reason)) },
            scope = scope,
            roleMembersFlushWindowMs = groupRosterFlushWindowMs,
            maxCachedGroups = tierDefaults.groupRosterCacheGroupsCap,
            maxMembersPerGroup = tierDefaults.groupRosterMaxMembersPerGroup,
        )
    }
}
