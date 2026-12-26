package app.linkpoint.core

import app.linkpoint.core.ViewerSession.ChatSessionRequestResult
import app.linkpoint.core.ViewerSession.Companion.MAX_INCOMING_OFFER_IDS
import app.linkpoint.core.ViewerSession.Companion.MAX_LOCAL_INVENTORY_TX_IDS
import app.linkpoint.core.ViewerSession.Companion.MAX_PENDING_DECLINED_OFFER_IDS
import app.linkpoint.core.ViewerSession.Companion.PENDING_DECLINED_OFFER_TTL_MS
import app.linkpoint.core.ViewerSession.Companion.RLVA_REACH_TOLERANCE_METERS
import app.linkpoint.core.ViewerSession.Companion.TOUCH_GRAB_UPDATE_MIN_INTERVAL_MS
import app.linkpoint.core.ViewerSession.GroupSessionTransport
import app.linkpoint.core.ViewerSession.InventoryBatchFetchResult
import app.linkpoint.core.ViewerSession.RlvaTouchReach
import app.linkpoint.core.chat.ChatOutboundPipeline
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaterPrim
import app.linkpoint.core.tools.MapTiles
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.put
import java.util.UUID
import kotlin.math.sqrt

internal class ViewerSessionMapLandmarkHandler(
    private val session: ViewerSession,
) {
    /**
     * Returns true when the current agent is authorized to modify [parcel] properties,
     * access/ban lists, or return objects (parcel owner, authorized group officer, or estate owner).
     */
    fun canManageParcel(parcel: ParcelInfo? = session._parcel.value): Boolean = with(session) {
        app.linkpoint.core.model.canManageParcel(
            parcel = parcel,
            selfId = selfId,
            groups = _groups.value,
            estateOwnerId = _estateCovenant.value?.estateOwnerId,
        )
    }

    /**
     * Returns true when the current agent is allowed to terraform [parcel] in [region].
     * Blocks edits when [RegionInfo.blockTerraform] is true and permits edits when
     * [canManageParcel] or [ParcelFlags.ALLOW_TERRAFORM] is true.
     */
    fun canTerraformCurrentParcel(
        parcel: ParcelInfo? = session._parcel.value,
        region: RegionInfo? = session._region.value,
    ): Boolean = with(session) {
        app.linkpoint.core.model.canTerraformParcel(
            region = region,
            parcel = parcel,
            selfId = selfId,
            groups = _groups.value,
            estateOwnerId = _estateCovenant.value?.estateOwnerId,
        )
    }

    /**
     * Returns true when the current agent is authorized to list, edit, or cancel a sale on [parcel]
     * (direct owner or owning-group member with `GP_LAND_SET_SALE_INFO`).
     */
    fun canSetParcelSale(parcel: ParcelInfo? = session._parcel.value): Boolean = with(session) {
        app.linkpoint.core.model.canSetParcelSale(
            parcel = parcel,
            selfId = selfId,
            groups = _groups.value,
        )
    }

    /**
     * Returns true when the current agent is authorized to permanently abandon/release [parcel]
     * (direct owner or owning-group member with `GP_LAND_RELEASE`).
     */
    fun canReleaseParcel(parcel: ParcelInfo? = session._parcel.value): Boolean = with(session) {
        app.linkpoint.core.model.canReleaseParcel(
            parcel = parcel,
            selfId = selfId,
            groups = _groups.value,
        )
    }

    /**
     * Returns true when the current agent is authorized to subdivide or join [parcel]
     * (direct owner, estate owner, or owning-group member with `GP_LAND_DIVIDE_JOIN`).
     */
    fun canDivideOrJoinParcel(parcel: ParcelInfo? = session._parcel.value): Boolean = with(session) {
        app.linkpoint.core.model.canDivideOrJoinParcel(
            parcel = parcel,
            selfId = selfId,
            groups = _groups.value,
            estateOwnerId = _estateCovenant.value?.estateOwnerId,
        )
    }

    /**
     * List, update, or cancel a sale on the current parcel via `ParcelPropertiesUpdate` scoped strictly
     * to [ParcelUpdateFlags.SALE] so unrelated parcel metadata, media URLs, and landing points stay intact.
     */
    fun setParcelForSale(
        forSale: Boolean,
        salePrice: Int,
        authBuyerId: UUID? = null,
    ): Boolean {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED || circuit == null) return false
            val cur = _parcel.value ?: return false
            if (cur.localId < 0 || !canSetParcelSale(cur)) return false
            if (forSale && salePrice < 0) return false
            val updatedFlags =
                if (forSale) {
                    cur.parcelFlags or ParcelFlags.FOR_SALE
                } else {
                    cur.parcelFlags and ParcelFlags.FOR_SALE.inv()
                }
            val effectivePrice = if (forSale) salePrice else 0
            val effectiveBuyer = if (forSale) (authBuyerId ?: Messages.NULL_UUID) else Messages.NULL_UUID
            circuit!!.send(
                Messages.parcelPropertiesUpdate(
                    agentId = agentId,
                    sessionId = sessionId,
                    localId = cur.localId,
                    updateFlags = ParcelUpdateFlags.SALE,
                    parcelFlags = updatedFlags,
                    salePrice = effectivePrice,
                    name = cur.name,
                    description = cur.description,
                    musicUrl = cur.musicUrl,
                    mediaUrl = cur.mediaUrl,
                    mediaId = cur.media?.mediaId ?: UUID(0L, 0L),
                    mediaAutoScale = cur.media?.autoScale ?: true,
                    groupId = cur.groupId ?: UUID(0L, 0L),
                    passPrice = cur.passPrice,
                    passHours = cur.passHours,
                    landingType = cur.landingType,
                    userLocation = cur.userLocation,
                    userLookAt = cur.userLookAt,
                    authBuyerId = effectiveBuyer,
                ),
            )
            val parcelLabel = cur.name.ifBlank { "Parcel" }
            if (forSale) {
                system("Updated parcel sale for \"$parcelLabel\" (L$ $effectivePrice)")
            } else {
                system("Canceled parcel sale for \"$parcelLabel\"")
            }
            return true
        }
    }

    fun requestParcelAccessLists() {
        with(session) {
            requireConnected()
            val localId = _parcel.value?.localId ?: return
            if (localId < 0) return
            circuit!!.send(Messages.parcelAccessListRequest(agentId, sessionId, localId, flags = ParcelAccessFlags.ACCESS, sequenceId = 1))
            circuit!!.send(Messages.parcelAccessListRequest(agentId, sessionId, localId, flags = ParcelAccessFlags.BAN, sequenceId = 2))
        }
    }

    fun updateParcelAccessList(isBanList: Boolean, entries: List<ParcelAccessEntry>): Boolean {
        with(session) {
            val cur = _parcel.value ?: return false
            if (cur.localId < 0 || !canManageParcel(cur)) return false
            requireConnected()
            val flags = if (isBanList) ParcelAccessFlags.BAN else ParcelAccessFlags.ACCESS
            circuit!!.send(Messages.parcelAccessListUpdate(agentId, sessionId, cur.localId, flags, entries))
            requestParcelAccessLists()
            return true
        }
    }

    /**
     * Requests parcel Allowed (`AL_ALLOW_EXPERIENCE`) and Blocked (`AL_BLOCK_EXPERIENCE`)
     * Experience lists for the current parcel. Does nothing on grids without Experience support.
     */
    fun requestParcelExperienceLists() {
        with(session) {
            requireConnected()
            val currentCircuit = circuit ?: return
            val localId = _parcel.value?.localId ?: return
            if (localId < 0) return
            if (!_parcelExperiences.value.capabilitiesAvailable) return
            synchronized(experienceSummariesLock) {
                _parcelExperiences.update { cur ->
                    val switchedParcel = cur.parcelLocalId != localId
                    cur.copy(
                        parcelLocalId = localId,
                        allowedIds = if (switchedParcel) emptyList() else cur.allowedIds,
                        blockedIds = if (switchedParcel) emptyList() else cur.blockedIds,
                        summaries = cur.summaries + experienceSummaryCache.toMap(),
                        loading = true,
                        error = null,
                    )
                }
            }
            currentCircuit.send(
                Messages.parcelAccessListRequest(
                    agentId = agentId,
                    sessionId = sessionId,
                    localId = localId,
                    flags = ParcelAccessFlags.ALLOW_EXPERIENCE,
                    sequenceId = 3,
                ),
            )
            currentCircuit.send(
                Messages.parcelAccessListRequest(
                    agentId = agentId,
                    sessionId = sessionId,
                    localId = localId,
                    flags = ParcelAccessFlags.BLOCK_EXPERIENCE,
                    sequenceId = 4,
                ),
            )
        }
    }

    /**
     * Replaces the current parcel's Allowed (`AL_ALLOW_EXPERIENCE`) or Blocked
     * (`AL_BLOCK_EXPERIENCE`) Experience list via `ParcelAccessListUpdate` and refreshes both lists.
     */
    fun updateParcelExperienceList(blocked: Boolean, experienceIds: List<UUID>): Boolean {
        with(session) {
            val cur = _parcel.value ?: return false
            if (cur.localId < 0 || !canManageParcel(cur)) return false
            if (!_parcelExperiences.value.capabilitiesAvailable) return false
            requireConnected()
            val uniqueIds = experienceIds.filter { it != Messages.NULL_UUID }.distinct()
            val flags = if (blocked) ParcelAccessFlags.BLOCK_EXPERIENCE else ParcelAccessFlags.ALLOW_EXPERIENCE
            val entries = uniqueIds.map { ParcelAccessEntry(agentId = it) }
            circuit!!.send(Messages.parcelAccessListUpdate(agentId, sessionId, cur.localId, flags, entries))
            synchronized(experienceSummariesLock) {
                _parcelExperiences.update { state ->
                    state.copy(
                        parcelLocalId = cur.localId,
                        allowedIds = if (blocked) state.allowedIds.filterNot { it in uniqueIds } else uniqueIds,
                        blockedIds = if (blocked) uniqueIds else state.blockedIds.filterNot { it in uniqueIds },
                        summaries = experienceSummaryCache.toMap(),
                        loaded = true,
                        error = null,
                    )
                }
            }
            if (uniqueIds.isNotEmpty() && !_capabilities.value["GetExperienceInfo"].isNullOrBlank()) {
                val _ = scope.launch(Dispatchers.IO) {
                    fetchUncachedExperienceSummaries(uniqueIds)
                }
            }
            requestParcelExperienceLists()
            return true
        }
    }

    /** Return objects on the current parcel (returnType: 2=Owner, 4=Group, 8=Other, 16=Selected owner list). */
    fun returnParcelObjects(returnType: Long, ownerIds: List<UUID> = emptyList()): Boolean {
        with(session) {
            val cur = _parcel.value ?: return false
            if (cur.localId < 0 || !canManageParcel(cur)) return false
            requireConnected()
            val effectiveReturnType = if (ownerIds.isNotEmpty()) 16L else returnType
            circuit!!.send(Messages.parcelReturnObjects(agentId, sessionId, cur.localId, effectiveReturnType, ownerIds))
            system("Requested object return on parcel")
            return true
        }
    }

    /** Request per-owner prim counts for the current parcel (`ParcelObjectOwnersRequest`, Low 56). */
    fun requestParcelObjectOwners() {
        with(session) {
            requireConnected()
            val localId = _parcel.value?.localId ?: return
            if (localId < 0) return
            circuit!!.send(Messages.parcelObjectOwnersRequest(agentId, sessionId, localId))
        }
    }

    /** Set the parcel's auto-return timer in minutes (`ParcelSetOtherCleanTime`, Low 200; 0 disables). */
    fun setParcelAutoReturn(minutes: Int): Boolean {
        with(session) {
            val cur = _parcel.value ?: return false
            if (cur.localId < 0 || !canManageParcel(cur)) return false
            requireConnected()
            circuit!!.send(Messages.parcelSetOtherCleanTime(agentId, sessionId, cur.localId, minutes.coerceAtLeast(0)))
            return true
        }
    }

    /**
     * Apply a terraform brush centered on [target] (or our avatar's current region position when
     * [target] is null). Uses [height] when provided (e.g. locked Flatten elevation), clamps
     * bounds to the active region size (256m standard or OpenSim varregion), and checks
     * [canTerraformCurrentParcel] before sending `ModifyLand`.
     *
     * Returns `true` if a `ModifyLand` packet was sent, or `false` if terraforming is blocked.
     */
    fun terraformLand(
        action: TerraformAction,
        brushSize: Int = 1,
        seconds: Float = 0.25f,
        radiusMeters: Float = 4f,
        target: Vec3? = null,
        height: Float? = null,
    ): Boolean {
        with(session) {
            if (!canTerraformCurrentParcel()) return false
            requireConnected()
            val localId = _parcel.value?.localId ?: -1
            val pos = target ?: _agentPosition.value
            val (regionMaxX, regionMaxY) = activeRegionBounds()
            val x = (pos?.x ?: 128f).coerceIn(0f, regionMaxX)
            val y = (pos?.y ?: 128f).coerceIn(0f, regionMaxY)
            val z = (height ?: pos?.z ?: 25f).takeIf { it.isFinite() } ?: 25f
            val r = radiusMeters.coerceIn(1f, 16f)
            circuit!!.send(
                Messages.modifyLand(
                    agentId = agentId,
                    sessionId = sessionId,
                    localId = localId,
                    action = action.code,
                    brushSize = brushSize.coerceIn(0, 2),
                    seconds = seconds.coerceIn(0.05f, 2.0f),
                    height = z,
                    west = (x - r).coerceIn(0f, regionMaxX),
                    south = (y - r).coerceIn(0f, regionMaxY),
                    east = (x + r).coerceIn(0f, regionMaxX),
                    north = (y + r).coerceIn(0f, regionMaxY),
                ),
            )
            system("Terraformed land (${action.label})")
            return true
        }
    }

    /** Request the simulator to undo the agent's last terrain brush stroke (`UndoLand`, Low 77). */
    fun undoTerraform() {
        with(session) {
            requireConnected()
            circuit!!.send(Messages.undoLand(agentId, sessionId))
            system("Requested undo for last terrain edit")
        }
    }

    fun replayPendingGroupSessions() {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED) return
            val groupIds = synchronized(reconnectSnapshotLock) {
                val pending = pendingGroupRejoinIds
                pendingGroupRejoinIds = emptyList()
                pending
            }
            val udpOnlyIds = if (!_capabilities.value["ChatSessionRequest"].isNullOrBlank()) {
                startedGroupSessions.entries
                    .filter { it.value == GroupSessionTransport.UDP_FALLBACK }
                    .map { it.key }
            } else {
                emptyList()
            }
            val toStart = LinkedHashSet<UUID>()
            toStart.addAll(groupIds.takeLast(MAX_ACTIVE_GROUP_SESSIONS))
            toStart.addAll(udpOnlyIds)
            for (groupId in toStart.toList().takeLast(MAX_ACTIVE_GROUP_SESSIONS)) {
                if (_state.value != ConnectionState.CONNECTED) return
                startGroupSession(groupId)
            }
        }
    }

    /** Send a message to a group chat session (`IM_SESSION_SEND`, dialog = 17), starting the session lazily if needed. */
    fun sendGroupChat(groupId: UUID, text: String) {
        with(session) {
            requireConnected()
            if (groupId == UUID(0, 0)) return
            val t = text.trim()
            if (t.isEmpty()) return
            recordUserActivity()
            val needsUpgrade = startedGroupSessions[groupId] == GroupSessionTransport.UDP_FALLBACK &&
                !_capabilities.value["ChatSessionRequest"].isNullOrBlank()
            if (groupId !in _activeGroupSessions.value || !startedGroupSessions.containsKey(groupId) || needsUpgrade) {
                startGroupSession(groupId)
            }
            val chunks = ChatOutboundPipeline.prepareOutbound(t, channel = 0, options = chatOutboundOptionsBacking.copy(wrapOutgoingOoc = false))
            if (chunks.isEmpty()) return
            val selfFullName = login!!.fullName
            for (chunk in chunks) {
                appendGroupChatEntry(groupId, agentId, selfFullName, chunk, outgoing = true, fromLocalSend = true)
                circuit!!.send(
                    Messages.instantMessage(
                        agentId = agentId,
                        sessionId = sessionId,
                        fromName = selfFullName,
                        toId = groupId,
                        text = chunk,
                        dialog = ImDialog.SESSION_SEND,
                        sessionIdForIm = groupId,
                    ),
                )
            }
        }
    }

    /** Explicitly leave an active group chat session (`IM_SESSION_LEAVE`, dialog = 18). */
    fun leaveGroupSession(groupId: UUID) {
        with(session) {
            requireConnected()
            val wasActive = synchronized(groupSessionOrder) {
                val removed = groupSessionOrder.remove(groupId)
                _activeGroupSessions.value = groupSessionOrder.toSet()
                removed
            }
            val _ = startedGroupSessions.remove(groupId)
            unmarkGroupSessionReady(groupId)
            synchronized(groupSessionRosterLock) {
                if (groupSessionRostersBacking.remove(groupId) != null) {
                    _groupSessionRosters.value = groupSessionRostersBacking.toMap()
                }
            }
            if (wasActive) {
                circuit!!.send(
                    Messages.instantMessage(
                        agentId = agentId,
                        sessionId = sessionId,
                        fromName = login!!.fullName,
                        toId = groupId,
                        text = "",
                        dialog = ImDialog.SESSION_LEAVE,
                        sessionIdForIm = groupId,
                    ),
                )
            }
        }
    }

    /**
     * Start an ad-hoc multi-resident conference chat session (`IM_SESSION_CONFERENCE_START`, dialog = 14)
     * with two or more invitees packed into the binary bucket. Returns the new conference session UUID,
     * or `null` if fewer than 2 valid invitees were supplied.
     */
    fun startConferenceSession(
        participantIds: Collection<UUID>,
        title: String? = null,
        initialMessage: String = "",
    ): UUID? {
        with(session) {
            requireConnected()
            val invitees = LinkedHashSet<UUID>()
            for (id in participantIds) {
                if (id != Messages.NULL_UUID && id != agentId) invitees.add(id)
            }
            if (invitees.size < 2) return null
            val confSessionId = UUID.randomUUID()
            val selfFullName = login!!.fullName
            val participantNames = LinkedHashMap<UUID, String>(invitees.size + 1)
            participantNames[agentId] = selfFullName
            for (id in invitees) {
                participantNames[id] = resolveConferenceParticipantName(id)
            }
            val cleanTitle = title?.trim()?.takeIf { it.isNotEmpty() } ?: run {
                val previewNames = invitees.mapNotNull { id ->
                    participantNames[id]?.takeIf { it != "—" }
                }.take(3)
                if (previewNames.isNotEmpty()) {
                    val suffix = if (invitees.size > previewNames.size) " +${invitees.size - previewNames.size}" else ""
                    "Conference: ${previewNames.joinToString(", ")}$suffix"
                } else {
                    "Conference (${invitees.size + 1})"
                }
            }
            val allParticipants = buildSet {
                add(agentId)
                addAll(invitees)
            }
            _conferenceSessions.update { cur ->
                cur + (
                    confSessionId to ConferenceSession(
                        sessionId = confSessionId,
                        title = cleanTitle,
                        participantIds = allParticipants,
                        participantNames = participantNames,
                        startedAtMs = clock(),
                        hostInitiated = true,
                    )
                    )
            }
            val trimmedInitial = initialMessage.trim()
            circuit!!.send(
                Messages.instantMessage(
                    agentId = agentId,
                    sessionId = sessionId,
                    fromName = selfFullName,
                    toId = invitees.first(),
                    text = trimmedInitial,
                    dialog = ImDialog.SESSION_CONFERENCE_START,
                    sessionIdForIm = confSessionId,
                    binaryBucket = Messages.conferenceBucket(invitees),
                ),
            )
            if (trimmedInitial.isNotEmpty()) {
                appendConferenceChatEntry(
                    confSessionId = confSessionId,
                    fromId = agentId,
                    fromName = selfFullName,
                    text = trimmedInitial,
                    outgoing = true,
                    fromLocalSend = true,
                )
            }
            return confSessionId
        }
    }

    /** Send a message to an active ad-hoc conference session (`IM_SESSION_SEND`, dialog = 17). */
    fun sendConferenceChat(conferenceSessionId: UUID, text: String) {
        with(session) {
            requireConnected()
            if (conferenceSessionId == Messages.NULL_UUID) return
            val t = text.trim()
            if (t.isEmpty()) return
            if (conferenceSessionId !in _conferenceSessions.value) return
            recordUserActivity()
            val chunks = ChatOutboundPipeline.prepareOutbound(t, channel = 0, options = chatOutboundOptionsBacking.copy(wrapOutgoingOoc = false))
            if (chunks.isEmpty()) return
            val selfFullName = login!!.fullName
            for (chunk in chunks) {
                appendConferenceChatEntry(
                    confSessionId = conferenceSessionId,
                    fromId = agentId,
                    fromName = selfFullName,
                    text = chunk,
                    outgoing = true,
                    fromLocalSend = true,
                )
                circuit!!.send(
                    Messages.instantMessage(
                        agentId = agentId,
                        sessionId = sessionId,
                        fromName = selfFullName,
                        toId = conferenceSessionId,
                        text = chunk,
                        dialog = ImDialog.SESSION_SEND,
                        sessionIdForIm = conferenceSessionId,
                    ),
                )
            }
        }
    }

    /**
     * Accept an incoming [PendingOffer.ConferenceInvitation], registering the conference session
     * and posting `ChatSessionRequest` with method `"accept invitation"` when advertised.
     */
    fun acceptConferenceInvitation(invitation: PendingOffer.ConferenceInvitation) {
        with(session) {
            requireConnected()
            val confId = invitation.sessionId
            if (confId == Messages.NULL_UUID) return
            val selfFullName = login!!.fullName
            val participantIds = buildSet {
                add(agentId)
                invitation.fromId?.takeIf { it != Messages.NULL_UUID }?.let { add(it) }
                invitation.initialParticipants.filter { it != Messages.NULL_UUID }.forEach { add(it) }
            }
            val participantNames = LinkedHashMap<UUID, String>(participantIds.size)
            participantNames[agentId] = selfFullName
            for (pid in participantIds) {
                if (pid == agentId) continue
                participantNames[pid] = if (pid == invitation.fromId && invitation.fromName.isNotBlank() && invitation.fromName != "—") {
                    invitation.fromName
                } else {
                    resolveConferenceParticipantName(pid)
                }
            }
            _conferenceSessions.update { cur ->
                if (cur.containsKey(confId)) {
                    cur
                } else {
                    cur + (
                        confId to ConferenceSession(
                            sessionId = confId,
                            title = invitation.sessionName.ifBlank { "${invitation.fromName.ifBlank { "Resident" }}'s Conference" },
                            participantIds = participantIds,
                            participantNames = participantNames,
                            startedAtMs = clock(),
                            hostInitiated = false,
                        )
                        )
                }
            }
            if (invitation.text.isNotBlank() && _conferenceChat.value[confId].isNullOrEmpty()) {
                appendConferenceChatEntry(
                    confSessionId = confId,
                    fromId = invitation.fromId,
                    fromName = invitation.fromName.ifBlank { "—" },
                    text = invitation.text,
                    outgoing = false,
                )
                markConferenceRead(confId)
            }
            _capabilities.value["ChatSessionRequest"]?.let { capUrl ->
                scope.launch { postChatSessionRequest(capUrl, "accept invitation", confId) }
            }
            _offers.update { list -> list.filterNot { it.id == invitation.id } }
            resolveNotificationsByReference(invitation.id.toString(), NotificationStatus.RESOLVED, "Joined")
        }
    }

    /** Decline an incoming [PendingOffer.ConferenceInvitation] without joining the session. */
    fun declineConferenceInvitation(invitation: PendingOffer.ConferenceInvitation) {
        with(session) {
            requireConnected()
            val confId = invitation.sessionId
            val capUrl = _capabilities.value["ChatSessionRequest"]
            if (capUrl != null) {
                scope.launch { postChatSessionRequest(capUrl, "decline invitation", confId) }
            } else if (confId != Messages.NULL_UUID) {
                circuit?.send(
                    Messages.instantMessage(
                        agentId = agentId,
                        sessionId = sessionId,
                        fromName = login!!.fullName,
                        toId = confId,
                        text = "",
                        dialog = ImDialog.SESSION_LEAVE,
                        sessionIdForIm = confId,
                    ),
                )
            }
            _offers.update { list -> list.filterNot { it.id == invitation.id } }
            resolveNotificationsByReference(invitation.id.toString(), NotificationStatus.DISMISSED, "Declined")
        }
    }

    /** Explicitly leave an active ad-hoc conference session (`IM_SESSION_LEAVE`, dialog = 18). */
    fun leaveConferenceSession(conferenceSessionId: UUID) {
        with(session) {
            requireConnected()
            val wasActive = _conferenceSessions.value.containsKey(conferenceSessionId)
            _conferenceSessions.update { it - conferenceSessionId }
            _conferenceChat.update { it - conferenceSessionId }
            synchronized(unreadCursorLock) { conferenceReadCursorIds.remove(conferenceSessionId) }
            recomputeChatUnreadState()
            if (wasActive) {
                circuit!!.send(
                    Messages.instantMessage(
                        agentId = agentId,
                        sessionId = sessionId,
                        fromName = login!!.fullName,
                        toId = conferenceSessionId,
                        text = "",
                        dialog = ImDialog.SESSION_LEAVE,
                        sessionIdForIm = conferenceSessionId,
                    ),
                )
            }
        }
    }

    /**
     * Invite additional residents into an active ad-hoc conference session by posting
     * `ChatSessionRequest` with `method = "invite"`, `session-id = conferenceSessionId`, and
     * `params = filteredIds`. Newly accepted participants are merged into [conferenceSessions]
     * via incoming `ChatterBoxSessionAgentListUpdates`.
     */
    suspend fun inviteToConferenceSession(
        conferenceSessionId: UUID,
        participantIds: Collection<UUID>,
    ): ChatSessionRequestResult {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED) {
                return ChatSessionRequestResult(
                    ok = false,
                    errorDetail = "Not connected",
                )
            }
            if (conferenceSessionId == Messages.NULL_UUID) {
                return ChatSessionRequestResult(
                    ok = false,
                    errorDetail = "Invalid conference session",
                )
            }
            val conference = _conferenceSessions.value[conferenceSessionId]
                ?: return ChatSessionRequestResult(
                    ok = false,
                    errorDetail = "Conference session is no longer active",
                )
            val capUrl = _capabilities.value["ChatSessionRequest"]?.takeIf { it.isNotBlank() }
                ?: return ChatSessionRequestResult(
                    ok = false,
                    errorDetail = "ChatSessionRequest capability unavailable",
                )
            val filteredIds = LinkedHashSet<UUID>(participantIds.size)
            for (id in participantIds) {
                if (id != Messages.NULL_UUID && id != agentId && id !in conference.participantIds) {
                    val _ = filteredIds.add(id)
                }
            }
            if (filteredIds.isEmpty()) {
                return ChatSessionRequestResult(
                    ok = false,
                    errorDetail = "No eligible participants to invite",
                )
            }
            return postChatSessionRequest(
                capUrl = capUrl,
                method = "invite",
                groupSessionId = conferenceSessionId,
                params = filteredIds.toList(),
            )
        }
    }

    /** Accept the inventory attachment on a received [GroupNotice] (`IM_GROUP_NOTICE_INVENTORY_ACCEPTED`, dialog = 33). */
    fun acceptGroupNoticeAttachment(notice: GroupNotice) {
        with(session) {
            requireConnected()
            if (!notice.hasAttachment || notice.attachmentState != NoticeAttachmentState.AVAILABLE) return
            val targetFolder = defaultFolderForAssetType(notice.attachmentAssetType ?: -1)
            sendAcceptAndAwaitInventoryDelivery(targetFolders = listOf(targetFolder)) {
                circuit!!.send(
                    Messages.instantMessage(
                        agentId = agentId,
                        sessionId = sessionId,
                        fromName = login!!.fullName,
                        toId = notice.groupId,
                        text = "",
                        dialog = ImDialog.GROUP_NOTICE_INVENTORY_ACCEPTED,
                        sessionIdForIm = notice.id,
                        binaryBucket = Messages.uuidBytes(targetFolder),
                    ),
                )
            }
            _groupNotices.update { list ->
                list.map { if (it.id == notice.id) it.copy(attachmentState = NoticeAttachmentState.ACCEPTED) else it }
            }
            resolveNotificationsByReference(
                referenceId = notice.id.toString(),
                status = NotificationStatus.RESOLVED,
                resolutionSummary = "Saved to Inventory",
            )
        }
    }

    /** Decline the inventory attachment on a received [GroupNotice] (`IM_GROUP_NOTICE_INVENTORY_DECLINED`, dialog = 34). */
    fun declineGroupNoticeAttachment(notice: GroupNotice) {
        with(session) {
            requireConnected()
            if (!notice.hasAttachment || notice.attachmentState != NoticeAttachmentState.AVAILABLE) return
            circuit!!.send(
                Messages.instantMessage(
                    agentId = agentId,
                    sessionId = sessionId,
                    fromName = login!!.fullName,
                    toId = notice.groupId,
                    text = "",
                    dialog = ImDialog.GROUP_NOTICE_INVENTORY_DECLINED,
                    sessionIdForIm = notice.id,
                ),
            )
            _groupNotices.update { list ->
                list.map { if (it.id == notice.id) it.copy(attachmentState = NoticeAttachmentState.DECLINED) else it }
            }
            resolveNotificationsByReference(
                referenceId = notice.id.toString(),
                status = NotificationStatus.RESOLVED,
                resolutionSummary = "Declined",
            )
        }
    }

    fun parseLlsdInventoryItem(
        im: Map<String, Any?>,
        requiredParentId: UUID? = null,
        fallbackItemId: UUID? = null,
    ): InventoryItem? = with(session) {
        inventoryFetchHandler.parseLlsdInventoryItem(
            im = im,
            requiredParentId = requiredParentId,
            fallbackItemId = fallbackItemId,
        )
    }

    /**
     * Fetch individual unloaded inventory items by ID through `FetchInventory2` (batched), falling
     * back to AISv3 `GET /item/{id}` when `FetchInventory2` is unavailable or leaves items unresolved.
     * Merges fetched items into [_inventory] without marking their parent folders as loaded.
     */
    suspend fun fetchInventoryItems(
        itemIds: Collection<UUID>,
        forceRefresh: Boolean = false,
    ): List<InventoryItem> = with(session) {
        inventoryFetchHandler.fetchInventoryItems(itemIds, forceRefresh)
    }

    suspend fun fetchInventoryFoldersBatch(
        folderIds: List<UUID>,
        requireAllRequested: Boolean = false,
    ): InventoryBatchFetchResult = with(session) {
        inventoryFetchHandler.fetchInventoryFoldersBatch(folderIds, requireAllRequested)
    }

    suspend fun fetchInventorySubtreesInternal(
        roots: List<UUID>,
        scopePins: MutableSet<UUID>,
    ) = with(session) {
        inventoryFetchHandler.fetchInventorySubtreesInternal(roots, scopePins)
    }

    fun applyFetchedInventoryBatchForTest(
        folderUpdates: List<InventoryFolder>,
        newItems: Map<UUID, List<InventoryItem>>,
        refreshedParents: Set<UUID> = newItems.keys,
    ) = with(session) {
        inventoryFetchHandler.applyFetchedInventoryBatchForTest(
            folderUpdates = folderUpdates,
            newItems = newItems,
            refreshedParents = refreshedParents,
        )
    }

    fun clearOfferProvenance() {
        with(session) {
            val jobsToCancel = synchronized(offerProvenanceLock) {
                knownInventoryIds.clear()
                incomingOfferObjectIds.clear()
                pendingDeclinedOfferObjectIds.clear()
                activeOfflineDeclinedOfferLookups.clear()
                localInventoryTransactions.clear()
                val snapshot = offlineDeclinedOfferResolveJobs.values.toList()
                offlineDeclinedOfferResolveJobs.clear()
                snapshot
            }
            for (job in jobsToCancel) {
                job.cancel()
            }
        }
    }

    private fun addKnownInventoryIdLocked(id: UUID) {
        with(session) {
            if (id == Messages.NULL_UUID) return
            if (id in knownInventoryIds) return
            val limit = maxKnownInventoryIds.coerceAtLeast(1)
            while (knownInventoryIds.size >= limit) {
                val oldest = knownInventoryIds.iterator().next()
                val _ = knownInventoryIds.remove(oldest)
            }
            val _ = knownInventoryIds.add(id)
        }
    }

    fun recordKnownInventoryIds(ids: Iterable<UUID>) {
        with(session) {
            synchronized(offerProvenanceLock) {
                for (id in ids) {
                    addKnownInventoryIdLocked(id)
                }
            }
        }
    }

    fun recordLocalInventoryIds(vararg ids: UUID) {
        with(session) {
            synchronized(offerProvenanceLock) {
                for (id in ids) {
                    if (id != Messages.NULL_UUID) {
                        addKnownInventoryIdLocked(id)
                        val _ = incomingOfferObjectIds.remove(id)
                        val _ = pendingDeclinedOfferObjectIds.remove(id)
                    }
                }
            }
        }
    }

    fun recordLocalInventoryTransaction(txId: UUID) {
        with(session) {
            if (txId == Messages.NULL_UUID) return
            synchronized(offerProvenanceLock) {
                if (localInventoryTransactions.size >= MAX_LOCAL_INVENTORY_TX_IDS && txId !in localInventoryTransactions) {
                    val oldest = localInventoryTransactions.iterator().next()
                    localInventoryTransactions.remove(oldest)
                }
                localInventoryTransactions += txId
            }
        }
    }

    fun recordIncomingOfferDelivery(
        folders: List<InventoryFolder>,
        items: List<InventoryItem>,
        transactionId: UUID,
    ): List<UUID> {
        with(session) {
            val inv = _inventory.value
            val newlyDeliveredIds = ArrayList<UUID>(folders.size + items.size)
            synchronized(offerProvenanceLock) {
                val isLocalCreate = transactionId != Messages.NULL_UUID && localInventoryTransactions.remove(transactionId)
                if (isLocalCreate) {
                    for (folder in folders) {
                        if (folder.id != Messages.NULL_UUID) {
                            addKnownInventoryIdLocked(folder.id)
                            val _ = incomingOfferObjectIds.remove(folder.id)
                            val _ = pendingDeclinedOfferObjectIds.remove(folder.id)
                        }
                    }
                    for (item in items) {
                        if (item.id != Messages.NULL_UUID) {
                            addKnownInventoryIdLocked(item.id)
                            val _ = incomingOfferObjectIds.remove(item.id)
                            val _ = pendingDeclinedOfferObjectIds.remove(item.id)
                        }
                    }
                    return emptyList()
                }
                for (folder in folders) {
                    val fid = folder.id
                    if (fid == Messages.NULL_UUID) continue
                    val alreadyKnown = fid in knownInventoryIds || inv.folders.containsKey(fid)
                    val isProtected = folder.typeDefault != -1 || isProtectedSystemFolder(fid, inv)
                    addKnownInventoryIdLocked(fid)
                    if (!alreadyKnown && !isProtected) {
                        addIncomingOfferObjectIdLocked(fid)
                        newlyDeliveredIds += fid
                    }
                }
                for (item in items) {
                    val iid = item.id
                    if (iid == Messages.NULL_UUID) continue
                    val alreadyKnown = iid in knownInventoryIds || synchronized(inventoryLock) { iid in itemParentIndex }
                    addKnownInventoryIdLocked(iid)
                    if (!alreadyKnown) {
                        addIncomingOfferObjectIdLocked(iid)
                        newlyDeliveredIds += iid
                    }
                }
            }
            return newlyDeliveredIds
        }
    }

    private fun addIncomingOfferObjectIdLocked(id: UUID) {
        with(session) {
            if (id in incomingOfferObjectIds) return
            while (incomingOfferObjectIds.size >= MAX_INCOMING_OFFER_IDS) {
                val oldest = incomingOfferObjectIds.iterator().next()
                incomingOfferObjectIds.remove(oldest)
            }
            incomingOfferObjectIds += id
        }
    }

    private fun pruneExpiredPendingDeclinedOffersLocked(nowMs: Long) {
        with(session) {
            val iter = pendingDeclinedOfferObjectIds.entries.iterator()
            while (iter.hasNext()) {
                val (id, pending) = iter.next()
                if (pending.expiresAtMs <= nowMs && id !in activeOfflineDeclinedOfferLookups) {
                    iter.remove()
                }
            }
        }
    }

    private fun recordPendingDeclinedOfferObjectIdLocked(
        id: UUID,
        assetType: Int,
        allowFetchedInventory: Boolean,
        nowMs: Long,
    ) {
        with(session) {
            if (id == Messages.NULL_UUID) return
            pruneExpiredPendingDeclinedOffersLocked(nowMs)
            val _ = pendingDeclinedOfferObjectIds.remove(id)
            while (pendingDeclinedOfferObjectIds.size >= MAX_PENDING_DECLINED_OFFER_IDS) {
                val evictKey = pendingDeclinedOfferObjectIds.keys.firstOrNull { it !in activeOfflineDeclinedOfferLookups }
                    ?: pendingDeclinedOfferObjectIds.keys.iterator().next()
                val _ = pendingDeclinedOfferObjectIds.remove(evictKey)
            }
            pendingDeclinedOfferObjectIds[id] = PendingDeclinedOffer(
                assetType = assetType,
                expiresAtMs = nowMs + PENDING_DECLINED_OFFER_TTL_MS,
                allowFetchedInventory = allowFetchedInventory,
            )
        }
    }

    fun trashPendingDeclinedOffers(
        candidateIds: List<UUID>,
        fromFetchedInventory: Boolean,
    ) {
        with(session) {
            if (candidateIds.isEmpty()) return
            val nowMs = clock()
            val matched = ArrayList<Pair<UUID, Int>>()
            synchronized(offerProvenanceLock) {
                if (pendingDeclinedOfferObjectIds.isEmpty()) return
                pruneExpiredPendingDeclinedOffersLocked(nowMs)
                for (id in candidateIds) {
                    val pending = pendingDeclinedOfferObjectIds[id] ?: continue
                    if (fromFetchedInventory && !pending.allowFetchedInventory) continue
                    val _ = pendingDeclinedOfferObjectIds.remove(id)
                    val _ = incomingOfferObjectIds.remove(id)
                    matched += id to pending.assetType
                }
            }
            for ((oid, assetType) in matched) {
                trashVerifiedDeclinedAvatarOffer(assetType, oid)
            }
        }
    }

    private fun forgetIncomingOfferObjectId(rootId: UUID) {
        with(session) {
            if (rootId == Messages.NULL_UUID) return
            val inv = _inventory.value
            val idsToForget = HashSet<UUID>()
            idsToForget += rootId
            if (inv.folders.containsKey(rootId)) {
                val subtree = inv.subtreeFolderIds(rootId)
                idsToForget.addAll(subtree)
                for (fid in subtree) {
                    inv.items[fid]?.forEach { idsToForget += it.id }
                }
            }
            synchronized(offerProvenanceLock) {
                val _ = incomingOfferObjectIds.removeAll(idsToForget)
                for (id in idsToForget) {
                    val _ = pendingDeclinedOfferObjectIds.remove(id)
                    addKnownInventoryIdLocked(id)
                }
            }
        }
    }

    /**
     * Start a throttled, cancellable background crawler that indexes unloaded inventory folders in
     * batches of up to [batchSize] (default 8) with at most [maxConcurrentBatches] (default 2)
     * in-flight HTTP requests at a time. Automatically stops on disconnect, tier budget ceiling,
     * or [stopInventoryCrawl].
     *
     * On [DeviceTier.CONSTRAINED], [essentialOnly] defaults to `true` so automatic crawling fetches
     * only essential system folders (`Received Items`, `Current Outfit`, `Favorites`, `Landmarks`),
     * leaving all other folders to load on demand when opened.
     */
    fun startInventoryCrawl(
        batchSize: Int = 8,
        maxConcurrentBatches: Int = 2,
        batchDelayMs: Long = 50L,
        essentialOnly: Boolean? = null,
        includeLibrary: Boolean = false,
    ) = with(session) {
        inventoryFetchHandler.startInventoryCrawl(batchSize, maxConcurrentBatches, batchDelayMs, essentialOnly, includeLibrary)
    }

    fun mergeLiveInventoryUpdate(
        folders: List<InventoryFolder>,
        items: List<InventoryItem>,
        replaceItemIds: Set<UUID> = emptySet(),
    ) = with(session) {
        inventoryFetchHandler.mergeLiveInventoryUpdate(folders, items, replaceItemIds)
    }

    /** Ask the grid for a resident's profile; null if it does not answer in time. */
    suspend fun requestProfile(avatarId: UUID): AvatarProfile? {
        with(session) {
            requireConnected()
            synchronized(avatarGroupsLock) {
                if (avatarGroupsBacking.remove(avatarId) != null) {
                    _avatarGroups.value = avatarGroupsBacking.toMap()
                }
            }
            requestNames(listOf(avatarId))
            val wait = profileWaits.getOrPut(avatarId) { CompletableDeferred() }
            circuit!!.send(Messages.avatarPropertiesRequest(agentId, sessionId, avatarId))
            val p = withTimeoutOrNull(15_000) { wait.await() } ?: run {
                profileWaits.remove(avatarId)
                return null
            }
            return AvatarProfile(
                id = p.avatarId,
                about = p.aboutText,
                bornOn = p.bornOn,
                partnerId = p.partnerId.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L },
                profileUrl = p.profileUrl,
                flags = p.flags,
                imageId = p.imageId.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L },
                flAbout = p.flAboutText,
                flImageId = p.flImageId.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L },
            )
        }
    }

    /** Claim the exact pending lure once, including against stale callbacks from prior sessions. */
    private fun claimPendingLure(lure: PendingOffer.Lure): Boolean {
        with(session) {
            while (true) {
                val current = _offers.value
                if (lure !in current) return false
                if (_offers.compareAndSet(current, current.filterNot { it == lure })) return true
            }
        }
    }

    fun acceptOffer(offer: PendingOffer) {
        with(session) {
            requireConnected()
            when (offer) {
                is PendingOffer.Lure -> {
                    if (!checkManualTeleportAllowedWhileSeated()) return
                    if (!rlva.canAcceptTeleportLure(offer.fromAgentId)) {
                        _notices.tryEmit(ViewerNotice.Error("Teleport lures are restricted by RLVa", typedReason = SessionNoticeReason.RlvaTeleportLureRestricted))
                        return
                    }
                    val acceptedAgent = agentIdBacking ?: return
                    val acceptedSession = sessionIdBacking ?: return
                    if (!claimPendingLure(offer)) return
                    val lure = offer.id
                    recordDepartureForHistory()
                    val attempt = startTeleportSession(offer.fromName.ifBlank { "Destination" }).attemptId
                    scope.launch {
                        settleChildren()
                        if (_state.value != ConnectionState.CONNECTED ||
                            agentIdBacking != acceptedAgent || sessionIdBacking != acceptedSession ||
                            _teleportSession.value?.attemptId != attempt
                        ) return@launch
                        sendTeleportRequest(Messages.teleportLureRequest(acceptedAgent, acceptedSession, lure))
                    }
                }

                is PendingOffer.TeleportRequest -> {
                    offerTeleport(offer.fromId, "Here is a teleport to my location")
                }

                is PendingOffer.Friend -> {
                    val inv = _inventory.value
                    val cards = inv.personalSystemFolderId(2) ?: inv.rootId ?: UUID(0, 0)
                    circuit!!.send(Messages.acceptFriendship(agentId, sessionId, offer.id, cards))
                }

                is PendingOffer.InventoryOffer -> {
                    val expectedObjectId = offer.objectId?.takeIf { it != Messages.NULL_UUID }
                    val alreadyInCache = !offer.isTaskOffer && expectedObjectId != null && hasInventoryObjectInCache(expectedObjectId)
                    if (!offer.isTaskOffer) {
                        offer.objectId?.let { forgetIncomingOfferObjectId(it) }
                    }
                    val destFolder = defaultFolderForAssetType(offer.assetType)
                    val dialog = if (offer.isTaskOffer) ImDialog.TASK_INVENTORY_ACCEPTED else ImDialog.INVENTORY_ACCEPTED
                    val foldersToRefresh = if (offer.isTaskOffer) {
                        listOf(destFolder)
                    } else {
                        listOf(destFolder, receivedItemsOrObjectsFolderId())
                    }.filter { it != Messages.NULL_UUID }.distinct()
                    val sendAcceptPacket = {
                        circuit!!.send(
                            Messages.instantMessage(
                                agentId = agentId,
                                sessionId = sessionId,
                                fromName = login!!.fullName,
                                toId = offer.fromId,
                                text = "",
                                dialog = dialog,
                                sessionIdForIm = offer.id,
                                binaryBucket = Messages.uuidBytes(destFolder),
                            ),
                        )
                    }
                    if (alreadyInCache) {
                        sendAcceptPacket()
                    } else {
                        sendAcceptAndAwaitInventoryDelivery(
                            targetFolders = foldersToRefresh,
                            expectedObjectId = expectedObjectId,
                            sendAccept = sendAcceptPacket,
                        )
                    }
                }

                is PendingOffer.GroupInvitation -> {
                    circuit!!.send(
                        Messages.instantMessage(
                            agentId = agentId,
                            sessionId = sessionId,
                            fromName = login!!.fullName,
                            toId = offer.groupId,
                            text = "",
                            dialog = ImDialog.GROUP_INVITATION_ACCEPT,
                            sessionIdForIm = offer.id,
                        ),
                    )
                    if (offer.useOfflineCap) {
                        _capabilities.value["ChatSessionRequest"]?.let { capUrl ->
                            scope.launch { postChatSessionRequest(capUrl, "accept invitation", offer.id) }
                        }
                    }
                    if (offer.groupId != UUID(0, 0)) {
                        val resolvedName = resolveGroupNameOrNull(offer.groupId) ?: offer.groupName
                        _groups.update { list ->
                            if (list.any { it.id == offer.groupId }) {
                                list
                            } else {
                                (list + GroupInfo(offer.groupId, resolvedName, acceptNotices = true)).sortedBy { it.name.lowercase() }
                            }
                        }
                        if (resolvedName == "—") requestGroupNames(listOf(offer.groupId))
                    }
                    circuit!!.send(Messages.agentDataUpdateRequest(agentId, sessionId))
                    if (offer.membershipFee > 0) {
                        circuit!!.send(Messages.moneyBalanceRequest(agentId, sessionId))
                    }
                }

                is PendingOffer.ConferenceInvitation -> {
                    acceptConferenceInvitation(offer)
                    return
                }
            }
            if (offer !is PendingOffer.Lure) {
                _offers.update { list -> list.filterNot { it.id == offer.id } }
            }
            if (offer is PendingOffer.Lure) {
                recordResolvedLure(offer, LureResponseStatus.ACCEPTED)
            }
            resolveNotificationsByReference(offer.id.toString(), NotificationStatus.RESOLVED, "Accepted")
        }
    }

    fun declineOffer(offer: PendingOffer) {
        with(session) {
            requireConnected()
            when (offer) {
                is PendingOffer.Lure -> {
                    // Lure refusal requires no TeleportLureRequest; claim the pending offer once.
                    if (!claimPendingLure(offer)) return
                }

                is PendingOffer.Friend -> {
                    circuit!!.send(Messages.declineFriendship(agentId, sessionId, offer.id))
                }

                is PendingOffer.InventoryOffer -> {
                    if (offer.isTaskOffer) {
                        circuit!!.send(
                            Messages.instantMessage(
                                agentId = agentId,
                                sessionId = sessionId,
                                fromName = login!!.fullName,
                                toId = offer.fromId,
                                text = "",
                                dialog = ImDialog.TASK_INVENTORY_DECLINED,
                                sessionIdForIm = offer.id,
                            ),
                        )
                    } else {
                        // Avatar inventory offers are pre-placed in the recipient's inventory by the simulator;
                        // move refused non-system personal items/folders to Trash when newly delivered in this
                        // session, when already present from an offline offer, or once the delivery packet arrives.
                        // Record pending declined state before sending INVENTORY_DECLINED so any subsequent
                        // delivery or clock advance observes the decline timestamp.
                        trashDeclinedAvatarOffer(offer.assetType, offer.objectId, isOffline = offer.isOffline)
                        circuit!!.send(
                            Messages.instantMessage(
                                agentId = agentId,
                                sessionId = sessionId,
                                fromName = login!!.fullName,
                                toId = offer.fromId,
                                text = "",
                                dialog = ImDialog.INVENTORY_DECLINED,
                                sessionIdForIm = offer.id,
                            ),
                        )
                    }
                }

                is PendingOffer.GroupInvitation -> {
                    circuit!!.send(
                        Messages.instantMessage(
                            agentId = agentId,
                            sessionId = sessionId,
                            fromName = login!!.fullName,
                            toId = offer.groupId,
                            text = "",
                            dialog = ImDialog.GROUP_INVITATION_DECLINE,
                            sessionIdForIm = offer.id,
                        ),
                    )
                    if (offer.useOfflineCap) {
                        _capabilities.value["ChatSessionRequest"]?.let { capUrl ->
                            scope.launch { postChatSessionRequest(capUrl, "decline invitation", offer.id) }
                        }
                    }
                }

                is PendingOffer.TeleportRequest -> {
                    // Teleport request refusal requires no wire packet; remove from banner cleanly.
                }

                is PendingOffer.ConferenceInvitation -> {
                    declineConferenceInvitation(offer)
                    return
                }
            }
            if (offer !is PendingOffer.Lure) {
                _offers.update { list -> list.filterNot { it.id == offer.id } }
            }
            if (offer is PendingOffer.Lure) {
                recordResolvedLure(offer, LureResponseStatus.DECLINED)
            }
            resolveNotificationsByReference(offer.id.toString(), NotificationStatus.DISMISSED, "Declined")
        }
    }

    fun autoDeclineInventoryOffer(m: Incoming.InstantMessage, replyText: String = "") {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED) return
            val activeCircuit = circuit ?: return
            val isTask = m.dialog == ImDialog.TASK_INVENTORY_OFFERED
            if (!isTask) {
                val parsed = Messages.parseInventoryOfferBucket(m.binaryBucket)
                trashDeclinedAvatarOffer(parsed.assetType, parsed.objectId, isOffline = m.offline != 0)
            }
            val replyDialog = if (isTask) ImDialog.TASK_INVENTORY_DECLINED else ImDialog.INVENTORY_DECLINED
            activeCircuit.send(
                Messages.instantMessage(
                    agentId = agentId,
                    sessionId = sessionId,
                    fromName = login?.fullName ?: selfName ?: "",
                    toId = m.fromAgentId,
                    text = replyText,
                    dialog = replyDialog,
                    sessionIdForIm = m.sessionId,
                ),
            )
        }
    }

    private fun trashDeclinedAvatarOffer(
        assetType: Int,
        objectId: UUID?,
        isOffline: Boolean = false,
    ) {
        with(session) {
            val oid = objectId ?: return
            if (oid == Messages.NULL_UUID) return
            val inv = _inventory.value
            val trashId = trashFolderId() ?: return
            if (oid == trashId || isProtectedSystemFolder(oid, inv) || inv.isLibraryFolder(oid) || inv.isCurrentOutfitFolder(oid)) return
            val existingItem = inv.findItem(oid)
            if (existingItem != null && (inv.isLibraryItem(existingItem) || inv.isItemInCurrentOutfit(existingItem))) return
            val isPresentInPersonalInventory = inv.folders.containsKey(oid) || existingItem != null
            val nowMs = clock()
            var shouldScheduleOfflineLookup = false
            val shouldTrashNow = synchronized(offerProvenanceLock) {
                if (incomingOfferObjectIds.remove(oid)) {
                    val _ = pendingDeclinedOfferObjectIds.remove(oid)
                    true
                } else if (isOffline && isPresentInPersonalInventory) {
                    val _ = pendingDeclinedOfferObjectIds.remove(oid)
                    true
                } else {
                    val alreadyKnown = isPresentInPersonalInventory ||
                        oid in knownInventoryIds ||
                        synchronized(inventoryLock) { oid in itemParentIndex }
                    if (isOffline || !alreadyKnown) {
                        recordPendingDeclinedOfferObjectIdLocked(
                            id = oid,
                            assetType = assetType,
                            allowFetchedInventory = isOffline,
                            nowMs = nowMs,
                        )
                    }
                    if (isOffline && activeOfflineDeclinedOfferLookups.add(oid)) {
                        shouldScheduleOfflineLookup = true
                    }
                    false
                }
            }
            if (shouldTrashNow) {
                trashVerifiedDeclinedAvatarOffer(assetType, oid)
            } else if (shouldScheduleOfflineLookup) {
                scheduleOfflineDeclinedOfferResolution(oid, assetType)
            }
        }
    }

    private fun scheduleOfflineDeclinedOfferResolution(oid: UUID, assetType: Int) {
        with(session) {
            val job = scope.launch(start = CoroutineStart.LAZY) {
                offlineDeclinedOfferResolveSemaphore.withPermit {
                    resolveOfflineDeclinedOffer(oid, assetType)
                }
            }
            val shouldStart = synchronized(offerProvenanceLock) {
                if (oid in activeOfflineDeclinedOfferLookups) {
                    offlineDeclinedOfferResolveJobs[oid] = job
                    true
                } else {
                    false
                }
            }
            if (!shouldStart) {
                job.cancel()
                return
            }
            val _ = job.invokeOnCompletion {
                synchronized(offerProvenanceLock) {
                    if (offlineDeclinedOfferResolveJobs.remove(oid, job)) {
                        val _ = activeOfflineDeclinedOfferLookups.remove(oid)
                    }
                }
            }
            val _ = job.start()
        }
    }

    private suspend fun resolveOfflineDeclinedOffer(oid: UUID, assetType: Int) {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED || circuit == null) return
            if (!isPendingDeclinedOffer(oid)) return

            if (assetType != 8) {
                if (!hasItemFetchCapability()) {
                    awaitCapabilitiesIfPending()
                }
                if (_state.value != ConnectionState.CONNECTED || circuit == null) return
                if (!isPendingDeclinedOffer(oid)) return
                if (hasItemFetchCapability()) {
                    try {
                        val _ = fetchInventoryItems(listOf(oid))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        // Best-effort direct item lookup; fall back to destination folders below.
                    }
                }
                if (!isPendingDeclinedOffer(oid)) return
                if (_inventory.value.findItem(oid) != null) {
                    trashPendingDeclinedOffers(listOf(oid), fromFetchedInventory = true)
                    return
                }
            }

            val candidateFolders = listOf(
                defaultFolderForAssetType(assetType),
                receivedItemsOrObjectsFolderId(),
            ).filter { it != Messages.NULL_UUID }.distinct()
            for (folderId in candidateFolders) {
                if (_state.value != ConnectionState.CONNECTED || circuit == null) return
                if (!isPendingDeclinedOffer(oid)) return
                try {
                    fetchInventoryFolder(folderId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // Best-effort background fallback; try next candidate folder without surfacing an error dialog.
                }
            }
        }
    }

    private fun trashVerifiedDeclinedAvatarOffer(assetType: Int, oid: UUID) {
        with(session) {
            if (oid == Messages.NULL_UUID) return
            val inv = _inventory.value
            val trashId = trashFolderId() ?: return
            if (oid == trashId || isProtectedSystemFolder(oid, inv) || inv.isLibraryFolder(oid) || inv.isCurrentOutfitFolder(oid)) return
            val existingItem = inv.findItem(oid)
            if (existingItem != null && (inv.isLibraryItem(existingItem) || inv.isItemInCurrentOutfit(existingItem))) return
            if (assetType == 8 || inv.folders.containsKey(oid)) {
                if (inv.folders.containsKey(oid)) {
                    scope.launch {
                        try {
                            val _ = moveInventoryFolderInternal(oid, trashId, allowTrash = true)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            _notices.tryEmit(ViewerNotice.Error(e.message ?: "Could not move folder", typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.MOVE_FOLDER, e.message?.takeIf { it.isNotBlank() })))
                        }
                    }
                } else {
                    scope.launch {
                        try {
                            inventoryRepository().moveCategory(oid.toString(), trashId.toString())
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            _notices.tryEmit(ViewerNotice.Error(e.message ?: "Could not move folder", typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.MOVE_FOLDER, e.message?.takeIf { it.isNotBlank() })))
                        }
                    }
                }
            } else {
                scope.launch {
                    try {
                        moveInventoryItemInternal(oid, trashId, allowTrash = true)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        _notices.tryEmit(ViewerNotice.Error(e.message ?: "Could not move item", typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.MOVE_ITEM, e.message?.takeIf { it.isNotBlank() })))
                    }
                }
            }
        }
    }

    /**
     * Answer a button dialog by choosing the button at [buttonIndex] (an index into
     * [ScriptDialog.buttons], wire order). Sends ScriptDialogReply, which the simulator
     * delivers to the script as a listen event on the dialog channel. Returns false —
     * and leaves the dialog queued — when the index names no button, the dialog is a
     * text box (answer it with [answerDialogText]), or the label cannot travel in the
     * reply's Variable 1 field.
     */
    fun answerDialog(
        dialog: ScriptDialog,
        buttonIndex: Int,
        recordInMacro: Boolean = true,
    ): Boolean {
        with(session) {
            requireConnected()
            if (dialog.isTextBox) return false
            if (isMuted(dialog.objectId, dialog.objectName) || isMuted(dialog.ownerId, dialog.ownerName)) return false
            val label = dialog.effectiveButtons.getOrNull(buttonIndex) ?: return false
            if (label.toByteArray(Charsets.UTF_8).size > ScriptDialog.MAX_REPLY_BYTES) return false
            circuit!!.send(Messages.scriptDialogReply(agentId, sessionId, dialog.objectId, dialog.channel, buttonIndex, label))
            _dialogs.update { list -> list - dialog }
            recordDialogHistory(dialog, ScriptDialogHistoryOutcome.SELECTED, selectedResponse = label)
            if (recordInMacro) {
                _scriptDialogRecording.value = scriptDialogMacroEngine.recordButtonStep(dialog, label)
            }
            resolveNotificationsByReference(scriptDialogRefId(dialog), NotificationStatus.RESOLVED, "Selected: $label")
            return true
        }
    }

    /**
     * Answer a text-box dialog with the typed [text]: it goes back as the label of the
     * marker button, which is how llTextBox receives it. Empty text (`""`) is valid and
     * encodes as a 1-byte NUL-terminated Variable 1 field (used by scripts to clear
     * hovertext, titles, or filters). Text past [ScriptDialog.MAX_REPLY_BYTES] UTF-8
     * bytes cannot travel in the reply field and returns false, leaving the dialog queued.
     */
    fun answerDialogText(
        dialog: ScriptDialog,
        text: String,
        recordInMacro: Boolean = true,
    ): Boolean {
        with(session) {
            requireConnected()
            if (!dialog.isTextBox) return false
            if (isMuted(dialog.objectId, dialog.objectName) || isMuted(dialog.ownerId, dialog.ownerName)) return false
            if (text.toByteArray(Charsets.UTF_8).size > ScriptDialog.MAX_REPLY_BYTES) return false
            circuit!!.send(Messages.scriptDialogReply(agentId, sessionId, dialog.objectId, dialog.channel, dialog.textBoxIndex, text))
            _dialogs.update { list -> list - dialog }
            recordDialogHistory(dialog, ScriptDialogHistoryOutcome.REPLIED, selectedResponse = text)
            if (recordInMacro) {
                _scriptDialogRecording.value = scriptDialogMacroEngine.recordTextStep(dialog, text)
            }
            resolveNotificationsByReference(scriptDialogRefId(dialog), NotificationStatus.RESOLVED, "Replied")
            return true
        }
    }

    /** Close a dialog without answering it. Nothing is sent; the script's listen times out on its own. */
    fun dismissDialog(dialog: ScriptDialog) {
        with(session) {
            _dialogs.update { list -> list - dialog }
            recordDialogHistory(dialog, ScriptDialogHistoryOutcome.DISMISSED)
            resolveNotificationsByReference(scriptDialogRefId(dialog), NotificationStatus.DISMISSED, "Dismissed")
        }
    }

    /**
     * Side-effect-free RLVa touch reachability query (`@fartouch`).
     *
     * Reuses the exact avatar position resolution, target position resolution, HUD and
     * self-attachment exemptions, and [RLVA_REACH_TOLERANCE_METERS] tolerance enforced by
     * [touchObject] and [beginTouchObject] without emitting error notices.
     */
    fun queryRlvaTouchReach(
        localId: Long,
        position: Vec3 = Vec3.ZERO,
        rlvaEnabled: Boolean = session.rlva.enabled,
    ): RlvaTouchReach {
        with(session) {
            if (!rlvaEnabled || !rlva.enabled) return RlvaTouchReach(allowed = true)
            val maxTouch = rlva.maxTouchDistanceMeters() ?: return RlvaTouchReach(allowed = true)
            val sceneObj = scene.get(localId)
            val attachRoot = sceneObj?.let { scene.attachmentRoot(it) }
            val (selfAvatar, ownPos) = resolveSelfAvatarAndPosition()
            val isHudOrSelfAttached = sceneObj != null && (
                AttachmentPoints.isHud(sceneObj.attachmentPoint) ||
                    (attachRoot != null && AttachmentPoints.isHud(attachRoot.attachmentPoint)) ||
                    (selfAvatar != null && (sceneObj.parentId == selfAvatar.localId || attachRoot?.parentId == selfAvatar.localId))
                )
            if (isHudOrSelfAttached) {
                return RlvaTouchReach(
                    allowed = true,
                    maxDistanceMeters = maxTouch,
                    exemptAsHudOrSelfAttachment = true,
                )
            }
            val targetPos = if (position != Vec3.ZERO) position else sceneObj?.let { scene.worldTransform(it)?.first }
            if (targetPos != null && ownPos != null) {
                val dx = targetPos.x - ownPos.x
                val dy = targetPos.y - ownPos.y
                val dz = targetPos.z - ownPos.z
                val dist = kotlin.math.sqrt(dx * dx + dy * dy + dz * dz)
                if (dist > maxTouch + RLVA_REACH_TOLERANCE_METERS) {
                    return RlvaTouchReach(
                        allowed = false,
                        maxDistanceMeters = maxTouch,
                        avatarDistanceMeters = dist,
                    )
                }
                return RlvaTouchReach(
                    allowed = true,
                    maxDistanceMeters = maxTouch,
                    avatarDistanceMeters = dist,
                )
            }
            return RlvaTouchReach(allowed = true, maxDistanceMeters = maxTouch)
        }
    }

    private fun checkTouchAllowed(localId: Long, position: Vec3): Boolean {
        with(session) {
            val reach = queryRlvaTouchReach(localId, position)
            if (!reach.allowed) {
                val maxTouch = reach.maxDistanceMeters ?: 0f
                _notices.tryEmit(ViewerNotice.Error("Object is too far to touch (RLVa limit: %.1f m)".format(maxTouch), typedReason = SessionNoticeReason.RlvaTouchDistanceExceeded(maxTouch)))
                return false
            }
            return true
        }
    }

    /**
     * Begin a sustained touch grab on an object face (`ObjectGrab`, Low 117). Pair with
     * [updateTouchObject] while dragging and [endTouchObject] on release or cancel.
     */
    fun beginTouchObject(
        localId: Long,
        faceIndex: Int,
        position: Vec3,
        uv: Vec3,
        st: Vec3,
        normal: Vec3 = Vec3.ZERO,
        binormal: Vec3 = Vec3.ZERO,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        with(session) {
            requireConnected()
            if (!checkTouchAllowed(localId, position)) return false
            val previous = synchronized(touchGrabLock) {
                val prev = activeTouchGrab
                val objectId = scene.get(localId)?.fullId ?: Messages.NULL_UUID
                activeTouchGrab = ActiveTouchGrab(
                    localId = localId,
                    objectId = objectId,
                    lastUpdateMs = nowMs,
                    faceIndex = faceIndex,
                    position = position,
                    uv = uv,
                    st = st,
                    normal = normal,
                    binormal = binormal,
                )
                prev
            }
            val c = circuit!!
            if (previous != null) {
                c.send(
                    Messages.objectDeGrab(
                        agentId,
                        sessionId,
                        previous.localId,
                        previous.faceIndex,
                        previous.position,
                        previous.uv,
                        previous.st,
                        previous.normal,
                        previous.binormal,
                    ),
                )
            }
            c.send(Messages.objectGrab(agentId, sessionId, localId, faceIndex, position, uv, st, normal, binormal))
            return true
        }
    }

    /**
     * Stream updated surface coordinates for an active touch grab (`ObjectGrabUpdate`, Low 118),
     * throttled to at most 20 updates/second ([TOUCH_GRAB_UPDATE_MIN_INTERVAL_MS]) to avoid
     * flooding the simulator circuit during drag gestures.
     *
     * Re-checks RLVa touch reach on every update; if the avatar or grabbed object moves out of
     * allowed reach, aborts the grab with [endTouchObject] and emits an RLVa reach notice.
     */
    fun updateTouchObject(
        localId: Long,
        faceIndex: Int,
        position: Vec3,
        uv: Vec3,
        st: Vec3,
        normal: Vec3 = Vec3.ZERO,
        binormal: Vec3 = Vec3.ZERO,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        with(session) {
            val c = circuit ?: return false
            val currentGrab = synchronized(touchGrabLock) {
                activeTouchGrab?.takeIf { it.localId == localId }
            } ?: return false
            val reachCheckPos = if (faceIndex >= 0) position else Vec3.ZERO
            if (!checkTouchAllowed(localId, reachCheckPos)) {
                val _ = endTouchObject(
                    localId = currentGrab.localId,
                    faceIndex = currentGrab.faceIndex,
                    position = currentGrab.position,
                    uv = currentGrab.uv,
                    st = currentGrab.st,
                    normal = currentGrab.normal,
                    binormal = currentGrab.binormal,
                )
                return false
            }
            val updateInfo = synchronized(touchGrabLock) {
                val current = activeTouchGrab ?: return false
                if (current.localId != localId) return false
                val elapsedMs = nowMs - current.lastUpdateMs
                if (elapsedMs < TOUCH_GRAB_UPDATE_MIN_INTERVAL_MS) return false
                activeTouchGrab = current.copy(
                    lastUpdateMs = nowMs,
                    faceIndex = faceIndex,
                    position = position,
                    uv = uv,
                    st = st,
                    normal = normal,
                    binormal = binormal,
                )
                current.objectId to elapsedMs.coerceAtLeast(0L)
            }
            c.send(
                Messages.objectGrabUpdate(
                    agentId = agentId,
                    sessionId = sessionId,
                    objectId = updateInfo.first,
                    faceIndex = faceIndex,
                    position = position,
                    uv = uv,
                    st = st,
                    timeSinceLastMs = updateInfo.second,
                    normal = normal,
                    binormal = binormal,
                ),
            )
            return true
        }
    }

    /**
     * Release any active touch grab with `ObjectDeGrab` and clear local grab tracking.
     * Invoked during session disconnect/teardown before closing the UDP circuit.
     */
    fun releaseActiveTouchGrab() {
        with(session) {
            val grab = synchronized(touchGrabLock) {
                val current = activeTouchGrab
                activeTouchGrab = null
                current
            } ?: return
            val c = circuit ?: return
            c.send(
                Messages.objectDeGrab(
                    agentId,
                    sessionId,
                    grab.localId,
                    grab.faceIndex,
                    grab.position,
                    grab.uv,
                    grab.st,
                    grab.normal,
                    grab.binormal,
                ),
            )
        }
    }

    /**
     * Release an active touch grab (`ObjectDeGrab`, Low 119). Safe to call on gesture cancel
     * or renderer pause; always clears local grab tracking even if disconnected.
     */
    fun endTouchObject(
        localId: Long,
        faceIndex: Int,
        position: Vec3,
        uv: Vec3,
        st: Vec3,
        normal: Vec3 = Vec3.ZERO,
        binormal: Vec3 = Vec3.ZERO,
    ): Boolean {
        with(session) {
            synchronized(touchGrabLock) {
                if (activeTouchGrab?.localId == localId) {
                    activeTouchGrab = null
                }
            }
            val c = circuit ?: return false
            c.send(Messages.objectDeGrab(agentId, sessionId, localId, faceIndex, position, uv, st, normal, binormal))
            return true
        }
    }

    /**
     * Touch an object face: ObjectGrab immediately followed by ObjectDeGrab, the
     * pair a tap means (Lumiya's TouchObjectFace). This is the wire half of HUD
     * interaction — the renderer picks the object/face and computes the
     * SurfaceInfo ([position], [uv], [st], [normal], [binormal] — see
     * [Messages.objectGrab]) — and it works for any object, HUD or in-world.
     */
    fun touchObject(
        localId: Long,
        faceIndex: Int,
        position: Vec3,
        uv: Vec3,
        st: Vec3,
        normal: Vec3 = Vec3.ZERO,
        binormal: Vec3 = Vec3.ZERO,
    ): Boolean {
        with(session) {
            requireConnected()
            if (!checkTouchAllowed(localId, position)) return false
            circuit!!.send(Messages.objectGrab(agentId, sessionId, localId, faceIndex, position, uv, st, normal, binormal))
            circuit!!.send(Messages.objectDeGrab(agentId, sessionId, localId, faceIndex, position, uv, st, normal, binormal))
            return true
        }
    }

    /** Request names for a batch of group UUIDs (nil and already-cached UUIDs skipped). */
    fun requestGroupNames(ids: Collection<UUID>) {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED || ids.isEmpty()) return
            requestGroupNames(ids.toList())
        }
    }

    /** Request an agent's display/legacy name via `UUIDNameRequest` if not yet cached. */
    fun requestAgentName(id: UUID) {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED) return
            if (id.mostSignificantBits == 0L && id.leastSignificantBits == 0L) return
            requestNames(listOf(id))
        }
    }

    /**
     * Request simulator metadata (name, description, owner, touch/sit labels) for an in-world
     * object. Sends `ObjectSelect` + `ObjectDeselect` for [localId] (and
     * `RequestObjectPropertiesFamily` when [fullId] is known) once per object unless [force] is set.
     */
    fun requestObjectProperties(localId: Long, fullId: UUID? = null, force: Boolean = false) {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED || localId <= 0L) return
            val c = circuit ?: return
            val resolvedFullId = fullId ?: scene.get(localId)?.fullId
            scene.get(localId)?.ownerId?.let { requestAgentName(it) }
            if (!force && !requestedObjectProps.add(localId)) return
            c.send(Messages.objectSelect(agentId, sessionId, listOf(localId)))
            c.send(Messages.objectDeselect(agentId, sessionId, listOf(localId)))
            if (resolvedFullId != null && (resolvedFullId.mostSignificantBits != 0L || resolvedFullId.leastSignificantBits != 0L)) {
                c.send(Messages.requestObjectPropertiesFamily(agentId, sessionId, resolvedFullId))
            }
        }
    }

    /** Lookup cached [ObjectPropertiesInfo] for an object by its full UUID or localId. */
    fun objectPropertiesFor(localId: Long, fullId: UUID? = null): ObjectPropertiesInfo? {
        with(session) {
            val id = fullId ?: scene.get(localId)?.fullId ?: return null
            return objectPropertiesBacking[id]
        }
    }

    fun handleObjectProperties(m: Incoming.ObjectProperties) {
        with(session) {
            if (m.items.isEmpty()) return
            val missingAgents = ArrayList<UUID>()
            val missingGroups = ArrayList<UUID>()
            var namesChanged = false
            var ownersChanged = false
            var groupOwnedChanged = false
            for (item in m.items) {
                val merged = objectPropertiesBacking.compute(item.objectId) { _, existing ->
                    if (existing == null) {
                        item
                    } else {
                        val hasAuthoritativeMasks = item.baseMask != 0L || item.ownerMask != 0L
                        item.copy(
                            name = item.name.ifBlank { existing.name },
                            description = item.description.ifBlank { existing.description },
                            ownerId = when {
                                item.ownerId != null -> item.ownerId
                                item.groupId != null -> null
                                else -> existing.ownerId
                            },
                            creatorId = item.creatorId ?: existing.creatorId,
                            groupId = if (item.groupId != null || hasAuthoritativeMasks) item.groupId else existing.groupId,
                            lastOwnerId = item.lastOwnerId ?: existing.lastOwnerId,
                            baseMask = if (hasAuthoritativeMasks) item.baseMask else existing.baseMask,
                            ownerMask = if (hasAuthoritativeMasks) item.ownerMask else existing.ownerMask,
                            groupMask = if (hasAuthoritativeMasks) item.groupMask else existing.groupMask,
                            everyoneMask = if (hasAuthoritativeMasks) item.everyoneMask else existing.everyoneMask,
                            nextOwnerMask = if (hasAuthoritativeMasks) item.nextOwnerMask else existing.nextOwnerMask,
                            saleType = item.saleType,
                            salePrice = item.salePrice,
                            touchName = item.touchName,
                            sitName = item.sitName,
                            creationDate = if (item.creationDate != 0L) item.creationDate else existing.creationDate,
                        )
                    }
                }!!
                if (merged.name.isNotBlank() && names[item.objectId] != merged.name) {
                    names[item.objectId] = merged.name
                    namesChanged = true
                }
                val validOwner = merged.ownerId?.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L }
                val validGroup = merged.groupId?.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L }
                if (validOwner != null) {
                    if (objectOwnersBacking.put(item.objectId, validOwner) != validOwner) ownersChanged = true
                    if (groupOwnedObjectsBacking.remove(item.objectId)) groupOwnedChanged = true
                    scene.applyObjectOwner(item.objectId, validOwner)
                    if (!names.containsKey(validOwner)) missingAgents += validOwner
                } else if (validGroup != null) {
                    if (objectOwnersBacking.put(item.objectId, validGroup) != validGroup) ownersChanged = true
                    if (groupOwnedObjectsBacking.add(item.objectId)) groupOwnedChanged = true
                    missingGroups += validGroup
                }
                merged.creatorId?.let { cid ->
                    if ((cid.mostSignificantBits != 0L || cid.leastSignificantBits != 0L) && !names.containsKey(cid)) {
                        missingAgents += cid
                    }
                }
                merged.lastOwnerId?.let { lid ->
                    if ((lid.mostSignificantBits != 0L || lid.leastSignificantBits != 0L) && !names.containsKey(lid)) {
                        missingAgents += lid
                    }
                }
            }
            objectPropertiesDirty.set(false)
            _objectProperties.value = objectPropertiesBacking.toMap()
            if (ownersChanged) {
                objectOwnersDirty.set(false)
                _objectOwners.value = objectOwnersBacking.toMap()
            }
            if (groupOwnedChanged) {
                groupOwnedObjectsDirty.set(false)
                _groupOwnedObjects.value = groupOwnedObjectsBacking.toSet()
            }
            if (namesChanged) {
                knownNamesDirty.set(false)
                _knownNames.value = names.toMap()
            }
            if (missingGroups.isNotEmpty()) requestGroupNames(missingGroups.distinct())
            if (missingAgents.isNotEmpty()) requestNames(missingAgents.distinct())
        }
    }

    fun handleObjectPropertiesFamily(m: Incoming.ObjectPropertiesFamily) {
        with(session) {
            val nilId = UUID(0, 0)
            var anyDirty = false
            if (m.objectId != nilId) {
                val ownerOrNull = m.ownerId.takeIf { it != nilId }
                val groupOrNull = m.groupId.takeIf { it != nilId }
                val lastOwnerOrNull = m.lastOwnerId.takeIf { it != nilId }
                objectPropertiesBacking.compute(m.objectId) { _, existing ->
                    if (existing == null) {
                        ObjectInspectInfo(
                            objectId = m.objectId,
                            ownerId = ownerOrNull,
                            groupId = groupOrNull,
                            lastOwnerId = lastOwnerOrNull,
                            baseMask = m.baseMask,
                            ownerMask = m.ownerMask,
                            groupMask = m.groupMask,
                            everyoneMask = m.everyoneMask,
                            nextOwnerMask = m.nextOwnerMask,
                            saleType = m.saleType,
                            salePrice = m.salePrice,
                            name = m.name,
                            description = m.description,
                        )
                    } else {
                        existing.copy(
                            name = m.name.ifBlank { existing.name },
                            description = m.description.ifBlank { existing.description },
                            ownerId = ownerOrNull ?: existing.ownerId,
                            groupId = groupOrNull ?: existing.groupId,
                            lastOwnerId = lastOwnerOrNull ?: existing.lastOwnerId,
                            baseMask = if (m.baseMask != 0L) m.baseMask else existing.baseMask,
                            ownerMask = if (m.ownerMask != 0L) m.ownerMask else existing.ownerMask,
                            groupMask = if (m.groupMask != 0L) m.groupMask else existing.groupMask,
                            everyoneMask = if (m.everyoneMask != 0L) m.everyoneMask else existing.everyoneMask,
                            nextOwnerMask = if (m.nextOwnerMask != 0L) m.nextOwnerMask else existing.nextOwnerMask,
                            saleType = m.saleType,
                            salePrice = m.salePrice,
                        )
                    }
                }
                objectPropertiesDirty.set(true)
                anyDirty = true
            }
            if (m.name.isNotBlank()) {
                val trimmed = m.name.trim()
                if (names.put(m.objectId, trimmed) != trimmed) {
                    knownNamesDirty.set(true)
                    anyDirty = true
                }
            }
            // Killer Frost water prims: a marked prim's description carries
            // its water settings; parse them only for objects whose marker
            // the tracker saw (replies for other objects are ignored here).
            if (waterPrimTracker.isMarked(m.objectId)) {
                _waterPrims.update { it + (m.objectId to WaterPrim.parseDescription(m.description)) }
            }
            if (m.ownerId != nilId) {
                if (objectOwnersBacking.put(m.objectId, m.ownerId) != m.ownerId) {
                    objectOwnersDirty.set(true)
                    anyDirty = true
                }
                if (groupOwnedObjectsBacking.remove(m.objectId)) {
                    groupOwnedObjectsDirty.set(true)
                    anyDirty = true
                }
                scene.applyObjectOwner(m.objectId, m.ownerId)
                if (!names.containsKey(m.ownerId) && !requestedNames.contains(m.ownerId)) {
                    pendingOwnerNameRequests.add(m.ownerId)
                    anyDirty = true
                }
            } else if (m.groupId != nilId) {
                if (objectOwnersBacking.put(m.objectId, m.groupId) != m.groupId) {
                    objectOwnersDirty.set(true)
                    anyDirty = true
                }
                if (groupOwnedObjectsBacking.add(m.objectId)) {
                    groupOwnedObjectsDirty.set(true)
                    anyDirty = true
                }
                if (!groupNames.containsKey(m.groupId) && !requestedGroupNames.contains(m.groupId)) {
                    pendingGroupNameRequests.add(m.groupId)
                    anyDirty = true
                }
            }
            if (anyDirty) {
                scheduleObjectMetadataFlush()
            }
        }
    }

    fun scheduleObjectMetadataFlush() {
        with(session) {
            if (!objectMetadataFlushScheduled.compareAndSet(false, true)) return
            synchronized(objectMetadataFlushLock) {
                if (!objectMetadataFlushScheduled.get()) return
                objectMetadataFlushJob?.cancel()
                objectMetadataFlushJob = scope.launch {
                    delay(objectMetadataFlushWindowMs)
                    flushPendingObjectMetadata(fromScheduledJob = true)
                }
            }
        }
    }

    fun flushPendingObjectMetadata(fromScheduledJob: Boolean) {
        with(session) {
            synchronized(objectMetadataFlushLock) {
                if (fromScheduledJob && !objectMetadataFlushScheduled.get()) return
                objectMetadataFlushScheduled.set(false)
                if (!fromScheduledJob) {
                    objectMetadataFlushJob?.cancel()
                }
                objectMetadataFlushJob = null
            }
            if (objectPropertiesDirty.getAndSet(false)) {
                _objectProperties.value = objectPropertiesBacking.toMap()
            }
            if (knownNamesDirty.getAndSet(false)) {
                _knownNames.value = names.toMap()
            }
            if (avatarNamesDirty.getAndSet(false)) {
                _avatarNames.value = displayNameCache.snapshot()
            }
            if (objectOwnersDirty.getAndSet(false)) {
                _objectOwners.value = objectOwnersBacking.toMap()
            }
            if (groupOwnedObjectsDirty.getAndSet(false)) {
                _groupOwnedObjects.value = groupOwnedObjectsBacking.toSet()
            }
            if (pendingOwnerNameRequests.isNotEmpty()) {
                val batch = ArrayList<UUID>(pendingOwnerNameRequests.size)
                val iterator = pendingOwnerNameRequests.iterator()
                while (iterator.hasNext()) {
                    val id = iterator.next()
                    iterator.remove()
                    batch += id
                }
                if (batch.isNotEmpty()) requestNames(batch)
            }
            if (pendingGroupNameRequests.isNotEmpty()) {
                val batch = ArrayList<UUID>(pendingGroupNameRequests.size)
                val iterator = pendingGroupNameRequests.iterator()
                while (iterator.hasNext()) {
                    val id = iterator.next()
                    iterator.remove()
                    batch += id
                }
                if (batch.isNotEmpty()) requestGroupNames(batch)
            }
        }
    }

    fun resetObjectMetadataState(clearKnownNames: Boolean = true) {
        with(session) {
            synchronized(objectMetadataFlushLock) {
                objectMetadataFlushScheduled.set(false)
                objectMetadataFlushJob?.cancel()
                objectMetadataFlushJob = null
            }
            objectPropertiesDirty.set(false)
            knownNamesDirty.set(false)
            avatarNamesDirty.set(false)
            objectOwnersDirty.set(false)
            groupOwnedObjectsDirty.set(false)
            pendingOwnerNameRequests.clear()
            pendingGroupNameRequests.clear()
            objectPropertiesBacking.clear()
            objectOwnersBacking.clear()
            groupOwnedObjectsBacking.clear()
            synchronized(payPricesLock) {
                payPricesBacking.clear()
                _payPrices.value = emptyMap()
            }
            _objectProperties.value = emptyMap()
            _objectOwners.value = emptyMap()
            _groupOwnedObjects.value = emptySet()
            if (clearKnownNames) {
                _knownNames.value = emptyMap()
                _avatarNames.value = emptyMap()
            }
        }
    }

    fun handleGroupMembersReply(m: Incoming.GroupMembersReply) {
        with(session) {
            val expectedReq = activeMemberRequests[m.groupId]
            if (expectedReq != null && expectedReq != m.requestId) return
            val buf = memberBuffers.computeIfAbsent(m.requestId) {
                MemberRosterBuffer(groupId = m.groupId, requestId = m.requestId)
            }
            val maxMembersPerGroup = tierDefaults.groupRosterMaxMembersPerGroup.coerceAtLeast(1)
            val initialNameLookupCap = tierDefaults.groupRosterInitialNameLookupCap.coerceAtLeast(0)
            val isComplete = synchronized(buf) {
                for (member in m.members) {
                    val existing = buf.entries[member.agentId]
                    if (existing != null) {
                        buf.totalContribution += (member.contribution - existing.contribution)
                        buf.entries[member.agentId] = member
                    } else {
                        buf.receivedCount++
                        buf.totalContribution += member.contribution
                        if (buf.entries.size < maxMembersPerGroup) {
                            buf.entries[member.agentId] = member
                            if (buf.queuedNameRequestCount < initialNameLookupCap && buf.pendingNameRequests.add(member.agentId)) {
                                buf.queuedNameRequestCount++
                            }
                        } else {
                            buf.truncated = true
                        }
                    }
                }
                val total = maxOf(buf.totalCount, m.totalMemberCount, buf.receivedCount)
                buf.totalCount = total
                m.members.isEmpty() || buf.receivedCount >= total
            }
            if (isComplete) {
                var nameBatch: List<UUID> = emptyList()
                synchronized(memberRosterPublishLock) {
                    val currentExpected = activeMemberRequests[m.groupId]
                    if (currentExpected != null && currentExpected != m.requestId) return
                    val _ = dirtyMemberGroups.remove(m.groupId, m.requestId)
                    val _ = memberBuffers.remove(m.requestId)
                    val (snapshot, total, totalContribution, truncated, drainedNames) = synchronized(buf) {
                        val membersSnapshot = ArrayList(buf.entries.values)
                        val finalTotal = maxOf(buf.totalCount, buf.receivedCount, membersSnapshot.size)
                        val names = if (buf.pendingNameRequests.isNotEmpty()) {
                            ArrayList(buf.pendingNameRequests).also { buf.pendingNameRequests.clear() }
                        } else {
                            emptyList()
                        }
                        GroupRosterSnapshot(
                            members = membersSnapshot,
                            totalCount = finalTotal,
                            totalContribution = buf.totalContribution,
                            truncated = buf.truncated,
                            pendingNames = names,
                        )
                    }
                    nameBatch = drainedNames
                    groupMembersBacking[m.groupId] = GroupMembersState(
                        groupId = m.groupId,
                        totalCount = total,
                        members = snapshot,
                        loading = false,
                        complete = true,
                        truncated = truncated,
                        totalContribution = totalContribution,
                    )
                    _groupMembers.value = groupMembersBacking.toMap()
                }
                if (nameBatch.isNotEmpty()) requestNames(nameBatch)
                cancelGroupMembersFlushIfIdle()
            } else {
                val currentExpected = activeMemberRequests[m.groupId]
                if (currentExpected == null || currentExpected == m.requestId) {
                    dirtyMemberGroups[m.groupId] = m.requestId
                    scheduleGroupMembersFlush()
                }
            }
        }
    }

    fun handleGroupRoleDataReply(m: Incoming.GroupRoleDataReply) {
        with(session) {
            val expectedReq = activeRoleRequests[m.groupId]
            if (expectedReq != null && expectedReq != m.requestId) return
            val buf = roleBuffers.computeIfAbsent(m.requestId) {
                RoleRosterBuffer(groupId = m.groupId, requestId = m.requestId)
            }
            val isComplete = synchronized(buf) {
                for (role in m.roles) {
                    buf.entries[role.roleId] = role
                }
                buf.totalCount = maxOf(buf.totalCount, m.totalRoleCount)
                m.roles.isEmpty() || buf.entries.size >= m.totalRoleCount
            }
            if (isComplete) {
                synchronized(roleRosterPublishLock) {
                    val currentExpected = activeRoleRequests[m.groupId]
                    if (currentExpected != null && currentExpected != m.requestId) return
                    val _ = dirtyRoleGroups.remove(m.groupId, m.requestId)
                    val _ = roleBuffers.remove(m.requestId)
                    val snapshot = synchronized(buf) { ArrayList(buf.entries.values) }
                    groupRolesBacking[m.groupId] = snapshot
                    _groupRoles.value = groupRolesBacking.toMap()
                }
                cancelGroupRolesFlushIfIdle()
            } else {
                val currentExpected = activeRoleRequests[m.groupId]
                if (currentExpected == null || currentExpected == m.requestId) {
                    dirtyRoleGroups[m.groupId] = m.requestId
                    scheduleGroupRolesFlush()
                }
            }
        }
    }

    private fun scheduleGroupMembersFlush() {
        with(session) {
            if (!memberRosterFlushScheduled.compareAndSet(false, true)) return
            synchronized(memberRosterFlushLock) {
                if (!memberRosterFlushScheduled.get()) return
                memberRosterFlushJob?.cancel()
                memberRosterFlushJob = scope.launch {
                    delay(groupRosterFlushWindowMs)
                    flushPendingGroupMembers(fromScheduledJob = true)
                }
            }
        }
    }

    fun cancelGroupMembersFlushIfIdle() {
        with(session) {
            if (dirtyMemberGroups.isNotEmpty()) return
            synchronized(memberRosterFlushLock) {
                if (dirtyMemberGroups.isEmpty()) {
                    memberRosterFlushScheduled.set(false)
                    memberRosterFlushJob?.cancel()
                    memberRosterFlushJob = null
                }
            }
        }
    }

    private fun flushPendingGroupMembers(fromScheduledJob: Boolean) {
        with(session) {
            synchronized(memberRosterFlushLock) {
                if (fromScheduledJob && !memberRosterFlushScheduled.get()) return
                memberRosterFlushScheduled.set(false)
                if (!fromScheduledJob) {
                    memberRosterFlushJob?.cancel()
                }
                memberRosterFlushJob = null
            }
            if (dirtyMemberGroups.isEmpty()) return
            val pending = dirtyMemberGroups.entries.map { it.key to it.value }
            val pendingNames = ArrayList<UUID>()
            for ((groupId, reqId) in pending) {
                synchronized(memberRosterPublishLock) {
                    if (!dirtyMemberGroups.remove(groupId, reqId)) return@synchronized
                    val expected = activeMemberRequests[groupId]
                    if (expected != null && expected != reqId) return@synchronized
                    val buf = memberBuffers[reqId] ?: return@synchronized
                    val (snapshot, total, totalContribution, truncated) = synchronized(buf) {
                        val membersSnapshot = ArrayList(buf.entries.values)
                        val currentTotal = maxOf(buf.totalCount, buf.receivedCount, membersSnapshot.size)
                        if (buf.pendingNameRequests.isNotEmpty()) {
                            val _ = pendingNames.addAll(buf.pendingNameRequests)
                            buf.pendingNameRequests.clear()
                        }
                        GroupRosterSnapshot(
                            members = membersSnapshot,
                            totalCount = currentTotal,
                            totalContribution = buf.totalContribution,
                            truncated = buf.truncated,
                            pendingNames = emptyList(),
                        )
                    }
                    groupMembersBacking[groupId] = GroupMembersState(
                        groupId = groupId,
                        totalCount = total,
                        members = snapshot,
                        loading = true,
                        complete = false,
                        truncated = truncated,
                        totalContribution = totalContribution,
                    )
                    _groupMembers.value = groupMembersBacking.toMap()
                }
            }
            if (pendingNames.isNotEmpty()) {
                requestNames(pendingNames)
            }
        }
    }

    private fun scheduleGroupRolesFlush() {
        with(session) {
            if (!roleRosterFlushScheduled.compareAndSet(false, true)) return
            synchronized(roleRosterFlushLock) {
                if (!roleRosterFlushScheduled.get()) return
                roleRosterFlushJob?.cancel()
                roleRosterFlushJob = scope.launch {
                    delay(groupRosterFlushWindowMs)
                    flushPendingGroupRoles(fromScheduledJob = true)
                }
            }
        }
    }

    fun cancelGroupRolesFlushIfIdle() {
        with(session) {
            if (dirtyRoleGroups.isNotEmpty()) return
            synchronized(roleRosterFlushLock) {
                if (dirtyRoleGroups.isEmpty()) {
                    roleRosterFlushScheduled.set(false)
                    roleRosterFlushJob?.cancel()
                    roleRosterFlushJob = null
                }
            }
        }
    }

    private fun flushPendingGroupRoles(fromScheduledJob: Boolean) {
        with(session) {
            synchronized(roleRosterFlushLock) {
                if (fromScheduledJob && !roleRosterFlushScheduled.get()) return
                roleRosterFlushScheduled.set(false)
                if (!fromScheduledJob) {
                    roleRosterFlushJob?.cancel()
                }
                roleRosterFlushJob = null
            }
            if (dirtyRoleGroups.isEmpty()) return
            val pending = dirtyRoleGroups.entries.map { it.key to it.value }
            for ((groupId, reqId) in pending) {
                synchronized(roleRosterPublishLock) {
                    if (!dirtyRoleGroups.remove(groupId, reqId)) return@synchronized
                    val expected = activeRoleRequests[groupId]
                    if (expected != null && expected != reqId) return@synchronized
                    val buf = roleBuffers[reqId] ?: return@synchronized
                    val snapshot = synchronized(buf) { ArrayList(buf.entries.values) }
                    groupRolesBacking[groupId] = snapshot
                    _groupRoles.value = groupRolesBacking.toMap()
                }
            }
        }
    }

    /**
     * Immediately publish any coalesced group member, group role, and group role-member snapshots
     * and dispatch batched member name lookups. Invoked automatically on the coalescing window;
     * also callable from deterministic unit tests.
     */
    fun flushPendingGroupRosters() {
        with(session) {
            flushPendingGroupMembers(fromScheduledJob = false)
            flushPendingGroupRoles(fromScheduledJob = false)
            groupAdmin.flushPendingRoleMembers()
        }
    }

    fun resetGroupRosterCoalescingState() {
        with(session) {
            synchronized(memberRosterFlushLock) {
                memberRosterFlushScheduled.set(false)
                memberRosterFlushJob?.cancel()
                memberRosterFlushJob = null
            }
            synchronized(roleRosterFlushLock) {
                roleRosterFlushScheduled.set(false)
                roleRosterFlushJob?.cancel()
                roleRosterFlushJob = null
            }
            synchronized(memberRosterPublishLock) {
                dirtyMemberGroups.clear()
                activeMemberRequests.clear()
                memberBuffers.clear()
                groupMembersBacking.clear()
                _groupMembers.value = emptyMap()
            }
            synchronized(roleRosterPublishLock) {
                dirtyRoleGroups.clear()
                activeRoleRequests.clear()
                roleBuffers.clear()
                groupRolesBacking.clear()
                _groupRoles.value = emptyMap()
            }
        }
    }

    fun refreshBalance() {
        with(session) {
            requireConnected()
            val c = checkNotNull(circuit) { "Not connected to Second Life" }
            c.send(Messages.moneyBalanceRequest(agentId, sessionId))
        }
    }

    /**
     * Returns true when [regionName] matches the region the avatar currently stands in and we hold
     * a valid region handle, enabling an Aurora-style zero-screen instant intra-region jump.
     */
    fun isSameRegionDestination(regionName: String): Boolean {
        with(session) {
            val cur = _region.value ?: return false
            val target = regionName.trim()
            return cur.handle != 0L && !cur.name.isNullOrBlank() && cur.name.equals(target, ignoreCase = true)
        }
    }

    private fun currentLocationSnapshot(): TeleportHistoryEntry? {
        with(session) {
            val cur = _region.value ?: return null
            if (cur.handle == 0L) return null
            val pos = _agentPosition.value
            val x = pos?.x ?: 128f
            val y = pos?.y ?: 128f
            val z = pos?.z ?: 30f
            return TeleportHistoryEntry(
                regionName = cur.name?.takeIf { it.isNotBlank() } ?: "Region",
                regionHandle = cur.handle,
                x = x,
                y = y,
                z = z,
                timestampMs = clock(),
            )
        }
    }

    fun recordDepartureForHistory() {
        with(session) {
            val snap = currentLocationSnapshot() ?: return
            _teleportHistory.update { st ->
                val updatedRecent = TeleportHistoryFilter.mergeRecent(
                    incoming = listOf(snap),
                    existing = st.recentLocations,
                )
                val last = st.backStack.lastOrNull()
                if (last != null &&
                    last.regionHandle == snap.regionHandle &&
                    kotlin.math.abs(last.x - snap.x) < 1f &&
                    kotlin.math.abs(last.y - snap.y) < 1f &&
                    kotlin.math.abs(last.z - snap.z) < 1f
                ) {
                    st.copy(forwardStack = emptyList(), recentLocations = updatedRecent)
                } else {
                    st.copy(
                        backStack = (st.backStack + snap).takeLast(32),
                        forwardStack = emptyList(),
                        recentLocations = updatedRecent,
                    )
                }
            }
        }
    }

    fun checkManualTeleportAllowedWhileSeated(): Boolean {
        with(session) {
            val blocked = synchronized(sitStateLock) {
                val parented = scene.findByFullId(agentId)?.let { it.parentId != 0L } == true
                // pendingGroundSitAfterStand covers the arrival window where a ground sit
                // requested during a teleport has been queued for the destination but not yet
                // re-latched: the avatar is committed to sitting, so @unsit=n blocks manual
                // teleports and lures exactly as it does once seated.
                (_isSeated.value || parented || pendingGroundSitAfterStand) && !rlva.canUnsit()
            }
            if (blocked) {
                _notices.tryEmit(ViewerNotice.Error("Teleporting while seated is restricted by RLVa", typedReason = SessionNoticeReason.RlvaTeleportSeatedRestricted))
                return false
            }
            return true
        }
    }

    /**
     * Instant same-region teleport (Aurora-Viewer fast local jump): skips MapNameRequest,
     * child-circuit settling, and any loading overlay while preserving all GPU/scene state.
     */
    fun teleportLocal(x: Float, y: Float, z: Float, recordHistory: Boolean = true): Boolean {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED) return false
            if (!checkManualTeleportAllowedWhileSeated()) return false
            if (!rlva.canTeleportLocation()) {
                _notices.tryEmit(ViewerNotice.Error("Teleporting by location is restricted by RLVa", typedReason = SessionNoticeReason.RlvaTeleportLocationRestricted))
                return false
            }
            val cur = _region.value ?: return false
            if (cur.handle == 0L) return false
            if (recordHistory) recordDepartureForHistory()
            sendTeleportRequest(
                Messages.teleportLocationRequest(
                    agentId,
                    sessionId,
                    cur.handle,
                    x.coerceIn(0f, 256f),
                    y.coerceIn(0f, 256f),
                    z.coerceIn(0f, 4096f),
                ),
            )
            return true
        }
    }

    /**
     * Teleport directly to a known 64-bit [regionHandle] at local coordinates ([x], [y], [z]).
     * Takes the zero-screen fast path when [regionHandle] matches the current region.
     */
    fun teleportByRegionHandle(
        regionHandle: Long,
        x: Float,
        y: Float,
        z: Float,
        destinationLabel: String = "Map Destination",
        recordHistory: Boolean = true,
    ): Boolean {
        with(session) {
            requireConnected()
            if (!checkManualTeleportAllowedWhileSeated()) return false
            if (!rlva.canTeleportLocation()) {
                _notices.tryEmit(ViewerNotice.Error("Teleporting by location is restricted by RLVa", typedReason = SessionNoticeReason.RlvaTeleportLocationRestricted))
                return false
            }
            if (regionHandle == 0L) return false
            val clampedX = x.coerceIn(0f, 256f)
            val clampedY = y.coerceIn(0f, 256f)
            val clampedZ = z.coerceIn(0f, 4096f)
            if (_region.value?.handle == regionHandle) {
                return teleportLocal(clampedX, clampedY, clampedZ, recordHistory = recordHistory)
            }
            val (gridX, gridY) = MapTiles.regionHandleToGrid(regionHandle)
            val health = MapTiles.regionHealth(
                mapBlocksBacking[gridX to gridY],
                _mapBlocksFetchedAtMs.value,
                clock(),
            )
            if (health == MapTiles.RegionHealth.OFFLINE) {
                val attempt = startTeleportSession(destinationLabel, TeleportPresentationMode.BANNER_REMOTE).attemptId
                val classified = TeleportMessages.classifyFailure(TeleportMessages.CODE_NO_HOST)
                failTeleportSession(
                    classified.message,
                    attemptId = attempt,
                    reasonCode = TeleportMessages.CODE_NO_HOST,
                )
                return false
            }
            if (recordHistory) recordDepartureForHistory()
            startTeleportSession(destinationLabel, TeleportPresentationMode.BANNER_REMOTE)
            scope.launch {
                settleChildren()
                sendTeleportRequest(
                    Messages.teleportLocationRequest(
                        agentId,
                        sessionId,
                        regionHandle,
                        clampedX,
                        clampedY,
                        clampedZ,
                    ),
                )
            }
            return true
        }
    }

    /**
     * Script-forced RLVa `@tpto` teleport to [regionHandle] at local ([localX], [localY], [localZ]).
     * Bypasses user `@tploc` restrictions, uses the fast local path when targeting the current
     * region, and runs the full remote teleport session + child-circuit settling for other regions.
     */
    fun forceTeleportByRegionHandle(
        regionHandle: Long,
        localX: Float,
        localY: Float,
        localZ: Float,
        destinationLabel: String = "RLVa Forced Teleport",
    ): Boolean {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED) return false
            if (regionHandle == 0L) return false
            if (!localX.isFinite() || !localY.isFinite() || !localZ.isFinite()) return false
            val clampedX = localX.coerceIn(0f, 256f)
            val clampedY = localY.coerceIn(0f, 256f)
            val clampedZ = localZ.coerceIn(0f, 4096f)
            if (_region.value?.handle == regionHandle) {
                recordDepartureForHistory()
                sendTeleportRequest(
                    Messages.teleportLocationRequest(
                        agentId,
                        sessionId,
                        regionHandle,
                        clampedX,
                        clampedY,
                        clampedZ,
                    ),
                )
                return true
            }
            recordDepartureForHistory()
            startTeleportSession(destinationLabel, TeleportPresentationMode.BANNER_REMOTE)
            scope.launch {
                settleChildren()
                sendTeleportRequest(
                    Messages.teleportLocationRequest(
                        agentId,
                        sessionId,
                        regionHandle,
                        clampedX,
                        clampedY,
                        clampedZ,
                    ),
                )
            }
            return true
        }
    }

    /**
     * Teleport directly to a nearby avatar in the current region (`TeleportLocationRequest`
     * with a 1.5 m personal-space offset toward the viewer's current position).
     * Uses high-precision scene coordinates when the avatar is within draw distance, falling
     * back to the simulator's `CoarseLocationUpdate` radar position.
     */
    fun teleportToAvatar(targetId: UUID): Boolean {
        with(session) {
            requireConnected()
            if (targetId == agentId) return false
            if (!checkManualTeleportAllowedWhileSeated()) return false
            val targetPos = resolveAvatarWorldPosition(targetId)
            if (targetPos == null) {
                _notices.tryEmit(ViewerNotice.Error("Resident is not in the current region", typedReason = SessionNoticeReason.ResidentNotInRegion))
                return false
            }
            val coarseAv = _nearby.value.firstOrNull { it.id == targetId }
            val tx = targetPos.x
            val ty = targetPos.y
            val tz = targetPos.z
            val myPos = _agentPosition.value
            val mx = myPos?.x ?: 128f
            val my = myPos?.y ?: 128f
            val dx = mx - tx
            val dy = my - ty
            val len = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
            val offsetX = if (len > 0.1f) (dx / len) * 1.5f else -1.5f
            val offsetY = if (len > 0.1f) (dy / len) * 1.5f else 0f
            val destX = (tx + offsetX).coerceIn(1f, 255f)
            val destY = (ty + offsetY).coerceIn(1f, 255f)
            val destZ = tz.coerceIn(1f, 4095f)
            val ok = teleportLocal(destX, destY, destZ)
            if (ok) {
                val targetName = names[targetId] ?: coarseAv?.name ?: "resident"
                system("Teleporting to $targetName (${destX.toInt()}, ${destY.toInt()}, ${destZ.toInt()})")
            }
            return ok
        }
    }

    /** Navigate one step backward in the session's [teleportHistory]. */
    fun teleportBack(): Boolean {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED) {
                failTeleportSession("Not connected to Second Life")
                return false
            }
            val st = _teleportHistory.value
            val target = st.backStack.lastOrNull() ?: return false
            if (!checkManualTeleportAllowedWhileSeated()) return false
            if (!rlva.canTeleportLocation()) {
                _notices.tryEmit(ViewerNotice.Error("Teleporting by location is restricted by RLVa", typedReason = SessionNoticeReason.RlvaTeleportLocationRestricted))
                return false
            }
            val curSnap = currentLocationSnapshot()
            _teleportHistory.value = st.copy(
                backStack = st.backStack.dropLast(1),
                forwardStack = if (curSnap != null) (st.forwardStack + curSnap).takeLast(32) else st.forwardStack,
            )
            return teleportByRegionHandle(
                regionHandle = target.regionHandle,
                x = target.x,
                y = target.y,
                z = target.z,
                destinationLabel = "${target.regionName} (${target.x.toInt()}, ${target.y.toInt()}, ${target.z.toInt()})",
                recordHistory = false,
            )
        }
    }

    /** Navigate one step forward in the session's [teleportHistory]. */
    fun teleportForward(): Boolean {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED) {
                failTeleportSession("Not connected to Second Life")
                return false
            }
            val st = _teleportHistory.value
            val target = st.forwardStack.lastOrNull() ?: return false
            if (!checkManualTeleportAllowedWhileSeated()) return false
            if (!rlva.canTeleportLocation()) {
                _notices.tryEmit(ViewerNotice.Error("Teleporting by location is restricted by RLVa", typedReason = SessionNoticeReason.RlvaTeleportLocationRestricted))
                return false
            }
            val curSnap = currentLocationSnapshot()
            _teleportHistory.value = st.copy(
                backStack = if (curSnap != null) (st.backStack + curSnap).takeLast(32) else st.backStack,
                forwardStack = st.forwardStack.dropLast(1),
            )
            return teleportByRegionHandle(
                regionHandle = target.regionHandle,
                x = target.x,
                y = target.y,
                z = target.z,
                destinationLabel = "${target.regionName} (${target.x.toInt()}, ${target.y.toInt()}, ${target.z.toInt()})",
                recordHistory = false,
            )
        }
    }

    /** Teleport to a saved recent [TeleportHistoryEntry], using region handle when known. */
    fun teleportToHistoryEntry(entry: TeleportHistoryEntry): Boolean {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED) {
                failTeleportSession("Not connected to Second Life")
                return false
            }
            if (!checkManualTeleportAllowedWhileSeated()) return false
            if (!rlva.canTeleportLocation()) {
                _notices.tryEmit(ViewerNotice.Error("Teleporting by location is restricted by RLVa", typedReason = SessionNoticeReason.RlvaTeleportLocationRestricted))
                return false
            }
            val label = "${entry.regionName} (${entry.x.toInt()}, ${entry.y.toInt()}, ${entry.z.toInt()})"
            if (entry.regionHandle != 0L) {
                return teleportByRegionHandle(
                    regionHandle = entry.regionHandle,
                    x = entry.x,
                    y = entry.y,
                    z = entry.z,
                    destinationLabel = label,
                    recordHistory = true,
                )
            }
            if (entry.regionName.isBlank()) return false
            scope.launch {
                val _ = runCatching { teleport(entry.regionName, entry.x, entry.y, entry.z) }
            }
            return true
        }
    }

    /**
     * Teleport to a region by name.
     * - Same-region destinations take the zero-screen fast path directly via `TeleportLocationRequest`.
     * - Cross-region destinations look up the grid handle and show a lightweight non-blocking banner.
     */
    suspend fun teleport(regionName: String, x: Float = 128f, y: Float = 128f, z: Float = 30f) {
        with(session) {
            requireConnected()
            if (!checkManualTeleportAllowedWhileSeated()) return
            if (!rlva.canTeleportLocation()) {
                _notices.tryEmit(ViewerNotice.Error("Teleporting by location is restricted by RLVa", typedReason = SessionNoticeReason.RlvaTeleportLocationRestricted))
                return
            }
            val trimmed = regionName.trim()
            if (isSameRegionDestination(trimmed) && teleportLocal(x, y, z)) {
                return
            }
            recordDepartureForHistory()
            // Session 236: capture this attempt's epoch — the lookup failures below must not
            // clobber a newer retry's session if one started while this lookup was in flight.
            val attempt = startTeleportSession(trimmed, TeleportPresentationMode.BANNER_REMOTE).attemptId
            pendingMapNameTarget = trimmed
            val wait = CompletableDeferred<List<MapBlockInfo>>().also { mapReply = it }
            circuit!!.send(Messages.mapNameRequest(agentId, sessionId, trimmed))
            val blocks = try {
                withTimeoutOrNull(15_000) { wait.await() } ?: throw java.io.IOException("The grid did not answer the region lookup")
            } catch (e: Exception) {
                failTeleportSession(e.message ?: "The grid did not answer the region lookup", attemptId = attempt)
                throw e
            } finally {
                if (mapReply === wait) {
                    mapReply = null
                    pendingMapNameTarget = null
                }
            }
            val block = blocks.firstOrNull { it.name.equals(trimmed, true) }
            if (block == null) {
                val err = IllegalArgumentException("No region named \"$regionName\"")
                failTeleportSession(err.message ?: "No region named \"$regionName\"", attemptId = attempt)
                throw err
            }
            if (block.access == 254) {
                val classified = TeleportMessages.classifyFailure(TeleportMessages.CODE_NO_HOST)
                failTeleportSession(
                    classified.message,
                    attemptId = attempt,
                    reasonCode = TeleportMessages.CODE_NO_HOST,
                )
                return
            }
            val handle = ((block.x * 256L) shl 32) or (block.y * 256L)
            if (_region.value?.handle == handle && handle != 0L) {
                cancelTeleportSession()
                sendTeleportRequest(Messages.teleportLocationRequest(agentId, sessionId, handle, x, y, z))
                return
            }
            settleChildren()
            sendTeleportRequest(Messages.teleportLocationRequest(agentId, sessionId, handle, x, y, z))
        }
    }

    fun teleportHome() {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED) {
                failTeleportSession("Not connected to Second Life")
                return
            }
            if (!checkManualTeleportAllowedWhileSeated()) return
            if (!rlva.canTeleportLocation() || !rlva.canTeleportLandmark()) {
                _notices.tryEmit(ViewerNotice.Error("Teleporting home is restricted by RLVa", typedReason = SessionNoticeReason.RlvaTeleportHomeRestricted))
                return
            }
            recordDepartureForHistory()
            startTeleportSession("Home", TeleportPresentationMode.BANNER_REMOTE)
            scope.launch {
                settleChildren()
                val currentAgentId = agentIdBacking ?: return@launch
                val currentSessionId = sessionIdBacking ?: return@launch
                if (_state.value != ConnectionState.CONNECTED) return@launch
                sendTeleportRequest(Messages.teleportHome(currentAgentId, currentSessionId))
            }
        }
    }
}
