package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.UDP_BULK_THROTTLE_MS
import app.linkpoint.core.group.GroupAdminController
import app.linkpoint.core.group.GroupLandAccountingController
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.tools.SlurlDestination
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.put
import java.util.UUID
import app.linkpoint.core.tools.NotecardParser as ToolsNotecardParser

/** Fetch & decode a Second Life notecard asset (`AssetType = 7`) via `ViewerAsset`. */
internal suspend fun ViewerSession.readNotecardImpl(assetId: UUID): Pair<String, List<SlurlDestination>> {
    requireRlvaCanViewNote()
    if (isSentinelTextAssetId(assetId)) throw java.io.IOException("This notecard has no readable asset ID.")
    val cacheKey = "notecard_$assetId"
    val cached = withContext(Dispatchers.IO) { assetDiskCache?.get(cacheKey) }
    if (cached != null) {
        val text = ToolsNotecardParser.parseText(cached)
        onNotecardCached?.invoke(
            NotecardCachedEvent(
                assetId = assetId,
                originScope = activeConnectedOriginScopeOrNull(),
                fromLocalCache = true,
            ),
        )
        return text to ToolsNotecardParser.extractSlurls(text)
    }
    requireConnected()
    val cap = _capabilities.value["ViewerAsset"]?.takeIf { it.isNotBlank() }
        ?: throw java.io.IOException("This region does not advertise ViewerAsset")
    val expectedIdentity = snapshotSessionIdentity()
    val expectedGeneration = groupNoticeDigestConnectionGeneration.get()
    val expectedDirGen = assetDiskCache?.dirGeneration()
    val expectedOrigin = snapshotCurrentOriginScope()
    val url = viewerAssetUrl(cap, "notecard_id", assetId)
    val r = http.get(url, mapOf("Accept" to "application/octet-stream"), 20_000)
    if (!r.ok) throw java.io.IOException("Notecard download failed (HTTP ${r.status})")
    val text = ToolsNotecardParser.parseText(r.body)
    if (isSameNotecardSession(expectedIdentity, expectedGeneration, expectedDirGen)) {
        withContext(Dispatchers.IO) { assetDiskCache?.put(cacheKey, r.body, expectedDirGeneration = expectedDirGen) }
        onNotecardCached?.invoke(
            NotecardCachedEvent(
                assetId = assetId,
                originScope = expectedOrigin,
                fromLocalCache = false,
            ),
        )
    }
    return text to ToolsNotecardParser.extractSlurls(text)
}

/** Activate a group title/tag (`groupId = null` activates "none"). Returns `false` when blocked by RLVa `@setgroup=n`. */
internal fun ViewerSession.activateGroupImpl(groupId: UUID?): Boolean {
    requireConnected()
    if (!rlva.canSetGroup()) {
        val reason = "Changing active group is restricted by RLVa"
        val _ = _notices.tryEmit(
            ViewerNotice.Error(
                reason,
                typedReason = SessionNoticeReason.RlvaSetGroupRestricted,
            ),
        )
        return false
    }
    _activeGroupId.value = groupId
    circuit!!.send(Messages.activateGroup(agentId, sessionId, groupId ?: UUID(0L, 0L)))
    val label = _groups.value.firstOrNull { it.id == groupId }?.name ?: "None"
    system(SystemChatReason.ActiveGroupChanged(label))
    return true
}

internal fun ViewerSession.requestGroupProfileImpl(groupId: UUID) {
    requireConnected()
    circuit!!.send(Messages.groupProfileRequest(agentId, sessionId, groupId))
}

/** Request and await a group's profile (`GroupProfileRequest` -> `GroupProfileReply`). */
internal suspend fun ViewerSession.requestGroupProfileAsyncImpl(groupId: UUID): GroupProfile? {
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

/** Request to join an open-enrollment group (`JoinGroupRequest` -> `JoinGroupReply`). */
internal suspend fun ViewerSession.joinGroupImpl(groupId: UUID): Boolean {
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

internal fun ViewerSession.requestGroupNoticesImpl(groupId: UUID) {
    requireConnected()
    circuit!!.send(Messages.groupNoticesListRequest(agentId, sessionId, groupId))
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
internal fun ViewerSession.refreshGroupNoticeDigestImpl(throttleMs: Long = UDP_BULK_THROTTLE_MS): Boolean {
    cancelGroupNoticeDigestRefresh()
    val refreshCircuit = circuit ?: return false
    if (_state.value != ConnectionState.CONNECTED || isTearingDown) return false
    val identity = snapshotSessionIdentity() ?: return false
    val generation = groupNoticeDigestConnectionGeneration.get()
    fun isOriginalConnection(): Boolean = _state.value == ConnectionState.CONNECTED && !isTearingDown && circuit === refreshCircuit &&
        groupNoticeDigestConnectionGeneration.get() == generation && snapshotSessionIdentity() == identity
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
                if (!isOriginalConnection()) break
                if (index > 0 && pacingMs > 0L) {
                    delay(pacingMs)
                }
                currentCoroutineContext().ensureActive()
                if (!isOriginalConnection() ||
                    _groups.value.none { it.id == group.id && it.acceptNotices }
                ) {
                    break
                }
                refreshCircuit.send(Messages.groupNoticesListRequest(identity.agentId, identity.sessionId, group.id))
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
            finishedAll = completed == eligibleGroups.size && isOriginalConnection()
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

/** Cancel any in-flight cross-group notice digest refresh immediately. */
internal fun ViewerSession.cancelGroupNoticeDigestRefreshImpl() {
    groupNoticeDigestJob.getAndSet(null)?.cancel()
    _groupNoticeDigestRefresh.update { cur ->
        if (cur.isRefreshing) cur.copy(isRefreshing = false) else cur
    }
}

internal fun ViewerSession.requestGroupNoticeBodyImpl(noticeId: UUID) {
    requireConnected()
    circuit!!.send(Messages.groupNoticeRequest(agentId, sessionId, noticeId))
}

internal fun ViewerSession.leaveGroupImpl(groupId: UUID) {
    requireConnected()
    if (!rlva.canSetGroup() && groupId == _activeGroupId.value) {
        val reason = "Leaving active group is restricted by RLVa"
        val _ = _notices.tryEmit(
            ViewerNotice.Error(
                reason,
                typedReason = SessionNoticeReason.RlvaSetGroupRestricted,
            ),
        )
        return
    }
    circuit!!.send(Messages.leaveGroupRequest(agentId, sessionId, groupId))
}

/**
 * Update notice reception and profile visibility preferences for [groupId]
 * (`SetGroupAcceptNotices`, Low 370), updating local state immediately.
 */
internal fun ViewerSession.setGroupAcceptNoticesImpl(groupId: UUID, acceptNotices: Boolean, listInProfile: Boolean) {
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

/** Request the list of role titles available to the resident in [groupId] (`GroupTitlesRequest`, Low 375). */
internal fun ViewerSession.requestGroupTitlesImpl(groupId: UUID) {
    requireConnected()
    val reqId = UUID.randomUUID()
    activeTitleRequests[groupId] = reqId
    circuit!!.send(Messages.groupTitlesRequest(agentId, sessionId, groupId, reqId))
}

/**
 * Return cached role titles for [groupId] or request them via `GroupTitlesRequest` and await
 * `GroupTitlesReply` with a bounded [timeoutMs] (defaulting to [rlvaGroupTitlesTimeoutMs]).
 */
internal suspend fun ViewerSession.requestGroupTitlesAsyncImpl(
    groupId: UUID,
    timeoutMs: Long = rlvaGroupTitlesTimeoutMs,
): List<GroupTitle>? {
    val c = circuit ?: return null
    if (_state.value != ConnectionState.CONNECTED) return null
    _groupTitles.value[groupId]?.takeIf { it.isNotEmpty() }?.let { return it }
    val wait = CompletableDeferred<List<GroupTitle>>()
    groupTitlesWaits.put(groupId, wait)?.cancel()
    val reqId = UUID.randomUUID()
    activeTitleRequests[groupId] = reqId
    c.send(Messages.groupTitlesRequest(agentId, sessionId, groupId, reqId))
    return try {
        withTimeoutOrNull(timeoutMs) { wait.await() }
    } catch (ce: CancellationException) {
        currentCoroutineContext().ensureActive()
        null
    } finally {
        val _ = groupTitlesWaits.remove(groupId, wait)
    }
}

/** Switch the resident's active role title in [groupId] (`GroupTitleUpdate`, Low 377). */
internal fun ViewerSession.updateGroupTitleImpl(groupId: UUID, roleId: UUID) {
    requireConnected()
    if (!rlva.canSetGroup()) {
        val reason = "Changing active group title is restricted by RLVa"
        val _ = _notices.tryEmit(
            ViewerNotice.Error(
                reason,
                typedReason = SessionNoticeReason.RlvaSetGroupRestricted,
            ),
        )
        return
    }
    sendGroupTitleUpdateAndSyncCache(groupId, roleId)
}

/** Send `GroupTitleUpdate` and synchronize local group title/profile caches. */
internal fun ViewerSession.sendGroupTitleUpdateAndSyncCache(groupId: UUID, roleId: UUID) {
    val c = circuit ?: return
    c.send(Messages.groupTitleUpdate(agentId, sessionId, groupId, roleId))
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

/**
 * Post an outgoing group notice (`ImDialog.GROUP_NOTICE`, dialog = 32) with [subject], [body],
 * and an optional inventory item [attachment] encoded via [Messages.encodeOutboundGroupNoticeBucket].
 */
internal fun ViewerSession.sendGroupNoticeImpl(
    groupId: UUID,
    subject: String,
    body: String,
    attachment: InventoryItem? = null,
) {
    requireConnected()
    val cleanSubject = subject.trim()
    val cleanBody = body.trim()
    require(cleanSubject.isNotEmpty()) { "Notice subject must not be empty" }
    val bucket =
        if (attachment != null) {
            requireRlvaCanShare(null)
            val inventoryState = _inventory.value
            requireNotLibraryItem(
                attachment,
                "Library items cannot be attached to group notices. Copy the item to your inventory first.",
                SessionNoticeReason.LibraryItemReadOnly(LibraryItemAction.SHARE),
            )
            require(!inventoryState.isItemInCurrentOutfit(attachment)) {
                "Items in Current Outfit cannot be attached to group notices."
            }
            require(!inventoryState.isItemInTrash(attachment)) {
                "Move this item out of Trash before attaching it to a group notice."
            }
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
    system(SystemChatReason.SentGroupNotice(cleanSubject))
}

/** Request the paginated member roster of [groupId] (`GroupMembersRequest`, Low 366). */
internal fun ViewerSession.requestGroupMembersImpl(groupId: UUID) {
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

/** Request the role definitions of [groupId] (`GroupRoleDataRequest`, Low 371). */
internal fun ViewerSession.requestGroupRolesImpl(groupId: UUID) {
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

/** Invite [inviteeId] to [groupId] with optional [roleId] (defaults to Everyone / NULL_UUID). */
internal fun ViewerSession.inviteGroupMemberImpl(groupId: UUID, inviteeId: UUID, roleId: UUID = Messages.NULL_UUID) {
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
    system(SystemChatReason.InvitedResidentToGroup(targetName))
}

/** Outcome of a batch member eject operation (`EjectGroupMemberRequest` -> `EjectGroupMemberReply`). */
data class BatchEjectResult(
    val requestedCount: Int,
    val eligibleCount: Int,
    val ejectedIds: List<UUID>,
    val failedIds: List<UUID>,
    val skippedProtectedIds: List<UUID>,
    val packetCount: Int,
) {
    val allSucceeded: Boolean get() = eligibleCount > 0 && failedIds.isEmpty()
}

/** Eject [ejecteeId] from [groupId] (`EjectGroupMemberRequest` -> `EjectGroupMemberReply`). */
internal suspend fun ViewerSession.ejectGroupMemberImpl(groupId: UUID, ejecteeId: UUID): Boolean {
    if (ejecteeId == Messages.NULL_UUID) {
        requireConnected()
        return false
    }
    return ejectGroupMembersImpl(groupId = groupId, ejecteeIds = listOf(ejecteeId)).allSucceeded
}

/**
 * Eject one or more residents from [groupId] (`EjectGroupMemberRequest` -> `EjectGroupMemberReply`),
 * automatically filtering out `NULL_UUID`, [agentId] (self), and any [protectedOwnerIds], and
 * chunking payloads to at most 255 entries per UDP packet.
 */
internal suspend fun ViewerSession.ejectGroupMembersImpl(
    groupId: UUID,
    ejecteeIds: List<UUID>,
    protectedOwnerIds: Set<UUID> = emptySet(),
): BatchEjectResult {
    requireConnected()
    val distinctNonNull = ejecteeIds
        .asSequence()
        .filter { it != Messages.NULL_UUID }
        .distinct()
        .toList()
    val skippedProtected = ArrayList<UUID>()
    val eligible = ArrayList<UUID>(distinctNonNull.size)
    for (id in distinctNonNull) {
        if (id == agentId || id in protectedOwnerIds) {
            val _ = skippedProtected.add(id)
        } else {
            val _ = eligible.add(id)
        }
    }
    if (eligible.isEmpty()) {
        return BatchEjectResult(
            requestedCount = ejecteeIds.size,
            eligibleCount = 0,
            ejectedIds = emptyList(),
            failedIds = emptyList(),
            skippedProtectedIds = skippedProtected,
            packetCount = 0,
        )
    }

    val chunks = eligible.chunked(255)
    val ejected = ArrayList<UUID>(eligible.size)
    val failed = ArrayList<UUID>()

    for (chunk in chunks) {
        val wait = CompletableDeferred<Boolean>()
        ejectGroupWaits.put(groupId, wait)?.cancel()
        circuit!!.send(
            Messages.ejectGroupMemberRequest(
                agentId = agentId,
                sessionId = sessionId,
                groupId = groupId,
                ejecteeIds = chunk,
            ),
        )
        val ok = try {
            withTimeoutOrNull(8_000) { wait.await() } ?: false
        } finally {
            val _ = ejectGroupWaits.remove(groupId, wait)
        }
        if (ok) {
            val _ = ejected.addAll(chunk)
            removeEjectedMembersFromRoster(groupId, chunk.toSet())
        } else {
            val _ = failed.addAll(chunk)
        }
    }

    if (ejected.size == 1) {
        val targetName = names[ejected.first()] ?: "member"
        system(SystemChatReason.EjectedResidentFromGroup(targetName))
    } else if (ejected.isNotEmpty()) {
        system(SystemChatReason.EjectedMembersFromGroup(ejected.size))
    }

    return BatchEjectResult(
        requestedCount = ejecteeIds.size,
        eligibleCount = eligible.size,
        ejectedIds = ejected,
        failedIds = failed,
        skippedProtectedIds = skippedProtected,
        packetCount = chunks.size,
    )
}

private fun ViewerSession.removeEjectedMembersFromRoster(
    groupId: UUID,
    ejectedSet: Set<UUID>,
) {
    if (ejectedSet.isEmpty()) return
    synchronized(memberRosterPublishLock) {
        activeMemberRequests[groupId]?.let { activeReqId ->
            memberBuffers[activeReqId]?.let { buf ->
                synchronized(buf) {
                    for (ejecteeId in ejectedSet) {
                        buf.entries.remove(ejecteeId)?.let { removedMember ->
                            buf.totalContribution = (buf.totalContribution - removedMember.contribution).coerceAtLeast(0)
                            buf.receivedCount = (buf.receivedCount - 1).coerceAtLeast(buf.entries.size)
                            buf.totalCount = (buf.totalCount - 1).coerceAtLeast(buf.receivedCount)
                        }
                        val _ = buf.pendingNameRequests.remove(ejecteeId)
                    }
                }
            }
        }
        val updated = groupMembersBacking.computeIfPresent(groupId) { _, state ->
            var removedContribution = 0
            var removedCount = 0
            val remaining = ArrayList<GroupMember>(state.members.size)
            for (member in state.members) {
                if (member.agentId in ejectedSet) {
                    removedContribution += member.contribution
                    removedCount++
                } else {
                    val _ = remaining.add(member)
                }
            }
            state.copy(
                totalCount = (state.totalCount - removedCount).coerceAtLeast(remaining.size),
                members = remaining,
                totalContribution = state.totalContribution?.let { (it - removedContribution).coerceAtLeast(0) },
            )
        }
        if (updated != null) {
            _groupMembers.value = groupMembersBacking.toMap()
        }
    }
}

/** Ban one or more residents from [groupId] via `GroupBanList`. */
internal suspend fun ViewerSession.banGroupMembersImpl(
    groupId: UUID,
    agentIds: List<UUID>,
    protectedOwnerIds: Set<UUID> = emptySet(),
): Boolean = run {
    groupAdmin.banGroupMembers(groupId, agentIds, protectedOwnerIds)
}

/** Add and/or remove roles for [memberId] in [groupId] (`GroupRoleChanges`, Low 342). */
internal fun ViewerSession.updateMemberRolesImpl(
    groupId: UUID,
    memberId: UUID,
    addRoleIds: Set<UUID>,
    removeRoleIds: Set<UUID>,
    ownerRoleId: UUID = Messages.NULL_UUID,
    targetIsOwner: Boolean = false,
): Boolean = run {
    groupAdmin.updateMemberRoles(
        groupId = groupId,
        memberId = memberId,
        addRoleIds = addRoleIds,
        removeRoleIds = removeRoleIds,
        ownerRoleId = ownerRoleId,
        targetIsOwner = targetIsOwner,
    )
}

/** Add and/or remove roles for multiple [memberIds] in [groupId] (`GroupRoleChanges`, Low 342). */
internal fun ViewerSession.updateMembersRolesImpl(
    groupId: UUID,
    memberIds: List<UUID>,
    addRoleIds: Set<UUID>,
    removeRoleIds: Set<UUID>,
    ownerRoleId: UUID = Messages.NULL_UUID,
    protectedOwnerIds: Set<UUID> = emptySet(),
): app.linkpoint.core.group.GroupAdminController.BatchRoleUpdateResult = run {
    groupAdmin.updateMembersRoles(
        groupId = groupId,
        memberIds = memberIds,
        addRoleIds = addRoleIds,
        removeRoleIds = removeRoleIds,
        ownerRoleId = ownerRoleId,
        protectedOwnerIds = protectedOwnerIds,
    )
}

/** Create a new role in [groupId] (`GroupRoleUpdate`, `CREATE`). */
internal fun ViewerSession.createGroupRoleImpl(
    groupId: UUID,
    name: String,
    title: String,
    description: String,
    powers: Long,
): UUID = run {
    groupAdmin.createGroupRole(groupId, name, title, description, powers)
}

/** Update an existing role in [groupId] (`GroupRoleUpdate`). */
internal fun ViewerSession.updateGroupRoleImpl(
    groupId: UUID,
    roleId: UUID,
    name: String,
    title: String,
    description: String,
    powers: Long,
    updateType: GroupRoleUpdateType = GroupRoleUpdateType.UPDATE_ALL,
) = run {
    groupAdmin.updateGroupRole(groupId, roleId, name, title, description, powers, updateType)
}

/** Delete a non-default role from [groupId] (`GroupRoleUpdate`, `DELETE`). */
internal fun ViewerSession.deleteGroupRoleImpl(
    groupId: UUID,
    roleId: UUID,
    ownerRoleId: UUID = Messages.NULL_UUID,
): Boolean = run {
    groupAdmin.deleteGroupRole(groupId, roleId, ownerRoleId)
}

/** Create a new group (`CreateGroupRequest` -> `CreateGroupReply`, Low 339/340). */
internal suspend fun ViewerSession.createGroupImpl(
    name: String,
    charter: String = "",
    showInList: Boolean = true,
    insigniaId: UUID = Messages.NULL_UUID,
    membershipFee: Int = 0,
    openEnrollment: Boolean = false,
    allowPublish: Boolean = true,
    maturePublish: Boolean = false,
): CreateGroupResult = run {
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
internal fun ViewerSession.recordGroupParcelsErrorImpl(
    groupId: UUID,
    message: String,
) = run {
    groupLandAccounting.recordParcelsError(groupId, message)
}

/** Update the resident's land tier contribution (`SetGroupContribution`, Low 369) and refresh `AgentDataUpdateRequest`. */
internal fun ViewerSession.setGroupContributionImpl(
    groupId: UUID,
    contribution: Int,
): GroupContributionResult = run {
    groupLandAccounting.setGroupContribution(groupId, contribution)
}

/** Record an offline or UI-layer dispatch error on a specific accounting [subView]. */
internal fun ViewerSession.recordGroupAccountingErrorImpl(
    groupId: UUID,
    subView: GroupAccountingSubView,
    message: String,
    intervalDays: Int = GroupLandAccountingController.DEFAULT_INTERVAL_DAYS,
    currentInterval: Int? = null,
) = run {
    groupLandAccounting.recordAccountingError(
        groupId = groupId,
        subView = subView,
        message = message,
        intervalDays = intervalDays,
        currentInterval = currentInterval,
    )
}

/** Request weekly group L$ planning summary (`GroupAccountSummaryRequest`, Low 353), gated on `GP_ACCOUNTING_ACCOUNTABLE`. */
internal fun ViewerSession.requestGroupAccountSummaryImpl(
    groupId: UUID,
    intervalDays: Int = GroupLandAccountingController.DEFAULT_INTERVAL_DAYS,
    currentInterval: Int = 0,
): UUID? = run {
    groupLandAccounting.requestAccountSummary(
        groupId = groupId,
        intervalDays = intervalDays,
        currentInterval = currentInterval,
    )
}

/** Request itemized group L$ accounting details (`GroupAccountDetailsRequest`, Low 355), gated on `GP_ACCOUNTING_ACCOUNTABLE`. */
internal fun ViewerSession.requestGroupAccountDetailsImpl(
    groupId: UUID,
    intervalDays: Int = GroupLandAccountingController.DEFAULT_INTERVAL_DAYS,
    currentInterval: Int = 0,
): UUID? = run {
    groupLandAccounting.requestAccountDetails(
        groupId = groupId,
        intervalDays = intervalDays,
        currentInterval = currentInterval,
    )
}

/** Request group L$ sales and payout transactions (`GroupAccountTransactionsRequest`, Low 357), gated on `GP_ACCOUNTING_ACCOUNTABLE`. */
internal fun ViewerSession.requestGroupAccountTransactionsImpl(
    groupId: UUID,
    intervalDays: Int = GroupLandAccountingController.DEFAULT_INTERVAL_DAYS,
    currentInterval: Int = 0,
): UUID? = run {
    groupLandAccounting.requestAccountTransactions(
        groupId = groupId,
        intervalDays = intervalDays,
        currentInterval = currentInterval,
    )
}

internal fun ViewerSession.createGroupAdmin(): GroupAdminController = run {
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
        onSystemMessage = { msg -> systemRaw(msg) },
        onTypedSystemMessage = ::system,
        onTypedErrorNotice = { reason, msg -> val _ = _notices.tryEmit(ViewerNotice.Error(msg, typedReason = reason)) },
        scope = scope,
        roleMembersFlushWindowMs = groupRosterFlushWindowMs,
        maxCachedGroups = tierDefaults.groupRosterCacheGroupsCap,
        maxMembersPerGroup = tierDefaults.groupRosterMaxMembersPerGroup,
    )
}
