package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.PresenceConfig
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.tools.PresenceTransitionReason
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withLock
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID
import java.util.concurrent.TimeoutException
import javax.net.ssl.SSLException

/**
 * Immediately apply a quick hover-height adjustment (in meters, clamped to [-2.00, +2.00])
 * to the local avatar in the scene and optionally sync it to the grid:
 * - When the `AgentPreferences` capability is advertised, posts `hover_height` via HTTP LLSD
 *   without mutating `VisualParam` bytes or sending `AgentSetAppearance` (matching
 *   `LLVOAvatarSelf::sendHoverHeight`).
 * - When `AgentPreferences` is absent (e.g. legacy OpenSimulator regions), falls back to
 *   sending `AgentSetAppearance` with the trailing `AppearanceHover` block.
 */
internal fun ViewerSession.setLocalHoverHeightImpl(zMeters: Float, syncToGrid: Boolean = true) = hoverHeightSync.setLocalHoverHeight(zMeters, syncToGrid)

/**
 * Best-effort sync of the active viewer language and script-visibility flag to the simulator
 * via the `UpdateAgentLanguage` capability (matching Second Life's `LLAgentLanguage::update`).
 *
 * Quietly no-ops when disconnected, when `UpdateAgentLanguage` is not advertised (e.g. legacy
 * OpenSim regions), or when [language] is blank. Preserves the server-issued capability URL
 * verbatim and never blocks login, teleport, or local language switching.
 */
internal fun ViewerSession.updateAgentLanguageImpl(language: String, isPublic: Boolean) {
    agentLanguageCoordinator.updateAgentLanguage(language, isPublic)
}

/**
 * Update the resident's server-synced account maturity preference (`access_prefs.max`)
 * via `UpdateAgentInformation`, falling back to `AgentPreferences` when absent or rejected.
 *
 * Never submits a rating above `agent_access_max`, always applies the server-confirmed
 * `access_prefs.max` value on HTTP 2xx, and rolls back with a user-facing error on failure.
 */
internal suspend fun ViewerSession.updateAccountMaturityImpl(target: MaturityRating): Result<MaturityRating> = run {
    maturityUpdateMutex.withLock {
        val previous = _accountMaturity.value
        if (_state.value != ConnectionState.CONNECTED) {
            val msg = "Connect to a grid before changing account maturity."
            _accountMaturity.value = previous.copy(
                updating = false,
                lastError = msg,
                lastErrorReason = AccountMaturityError.Disconnected,
            )
            return@withLock Result.failure(IllegalStateException(msg))
        }
        val maxAllowed = previous.maxAllowed
        if (maxAllowed == null) {
            val msg = "This grid does not report an account maturity limit."
            _accountMaturity.value = previous.copy(
                updating = false,
                lastError = msg,
                lastErrorReason = AccountMaturityError.MissingGridLimit,
            )
            return@withLock Result.failure(IllegalStateException(msg))
        }
        if (target.level > maxAllowed.level) {
            val msg = "Requested rating (${target.label}) exceeds account eligibility (${maxAllowed.label})."
            _accountMaturity.value = previous.copy(
                updating = false,
                lastError = msg,
                lastErrorReason = AccountMaturityError.ExceedsEligibility(
                    requested = target,
                    maxAllowed = maxAllowed,
                ),
            )
            return@withLock Result.failure(IllegalArgumentException(msg))
        }
        val primaryUrl = _capabilities.value["UpdateAgentInformation"]?.takeIf { it.isNotBlank() }
        val fallbackUrl = _capabilities.value["AgentPreferences"]?.takeIf { it.isNotBlank() }
        val endpoints = listOfNotNull(primaryUrl, fallbackUrl).distinct()
        if (endpoints.isEmpty()) {
            val msg = "This grid does not advertise maturity preference updates."
            _accountMaturity.value = previous.copy(
                updating = false,
                lastError = msg,
                lastErrorReason = AccountMaturityError.UnsupportedCapabilities,
            )
            return@withLock Result.failure(IllegalStateException(msg))
        }

        _accountMaturity.value = previous.copy(updating = true, lastError = null, lastErrorReason = null)
        val payload = Llsd.toXml(
            mapOf("access_prefs" to mapOf("max" to target.code)),
        ).toByteArray(Charsets.UTF_8)

        var lastFailureMessage = "Failed to update account maturity."
        var lastFailureReason: AccountMaturityError = AccountMaturityError.UpdateFailed
        for (endpoint in endpoints) {
            try {
                val resp = withContext(Dispatchers.IO) {
                    http.post(
                        url = endpoint,
                        body = payload,
                        contentType = "application/llsd+xml",
                        headers = mapOf("Accept" to "application/llsd+xml"),
                        timeoutMs = 15_000,
                    )
                }
                if (resp.ok) {
                    val responseMap = runCatching {
                        Llsd.parseXml(resp.body.toString(Charsets.UTF_8)).asLlsdMap()
                    }.getOrNull()
                    val accessPrefs = responseMap?.get("access_prefs")?.asLlsdMap()
                    val confirmedRaw = accessPrefs?.get("max")?.toString()
                        ?: responseMap?.get("max")?.toString()
                    val parsedConfirmed = MaturityRating.fromWire(confirmedRaw) ?: target
                    val confirmed = if (parsedConfirmed.level > maxAllowed.level) maxAllowed else parsedConfirmed
                    _accountMaturity.value = previous.copy(
                        current = confirmed,
                        maxAllowed = maxAllowed,
                        serverBacked = true,
                        canUpdate = true,
                        updating = false,
                        lastError = null,
                        lastErrorReason = null,
                        lastConfirmedAtMs = clock(),
                    )
                    return@withLock Result.success(confirmed)
                }
                lastFailureMessage = "Maturity update rejected (HTTP ${resp.status})."
                lastFailureReason = AccountMaturityError.HttpRejected(resp.status)
            } catch (e: kotlinx.coroutines.CancellationException) {
                _accountMaturity.value = previous.copy(updating = false)
                throw e
            } catch (e: Exception) {
                val diagnosticDetail = e.message?.trim()?.takeIf { it.isNotEmpty() }
                lastFailureMessage = diagnosticDetail ?: "Failed to update account maturity."
                lastFailureReason = classifyAccountMaturityException(e)
            }
        }

        _accountMaturity.value = previous.copy(
            updating = false,
            lastError = lastFailureMessage,
            lastErrorReason = lastFailureReason,
        )
        Result.failure(java.io.IOException(lastFailureMessage))
    }
}

/** Request the resident's server-backed privacy preferences (`UserInfoRequest`, Low 399). */
internal fun ViewerSession.requestUserInfoImpl() {
    if (tearingDown || _state.value != ConnectionState.CONNECTED) return
    val identity = snapshotSessionIdentity() ?: return
    val root = circuit ?: return
    root.send(Messages.userInfoRequest(identity.agentId, identity.sessionId))
}

/**
 * Update the resident's server-synced account privacy preferences (`IMViaEMail` and
 * `DirectoryVisibility`) via `UpdateUserInfo` (Low 401), always sending both fields from the
 * latest [UserInfoState] so toggling one never resets the other.
 */
internal suspend fun ViewerSession.updateUserInfoImpl(
    imViaEmail: Boolean? = null,
    onlyFriendsOnline: Boolean? = null,
    timeoutMs: Long = 10_000L,
): Result<UserInfoState> = userInfoUpdateMutex.withLock {
    val previous = _userInfo.value
    if (tearingDown || _state.value != ConnectionState.CONNECTED) {
        val msg = "Connect to a grid before changing account privacy."
        _userInfo.value = previous.copy(
            updating = false,
            lastError = msg,
            lastErrorReason = UserInfoError.Disconnected,
        )
        return@withLock Result.failure(IllegalStateException(msg))
    }
    val identity = snapshotSessionIdentity()
    val root = circuit
    if (identity == null || root == null) {
        val msg = "Connect to a grid before changing account privacy."
        _userInfo.value = previous.copy(
            updating = false,
            lastError = msg,
            lastErrorReason = UserInfoError.Disconnected,
        )
        return@withLock Result.failure(IllegalStateException(msg))
    }

    val targetImViaEmail = imViaEmail ?: previous.imViaEmail
    val targetVisibility = onlyFriendsOnline?.let { UserInfoState.directoryVisibilityFor(it) }
        ?: previous.directoryVisibility.ifBlank { UserInfoState.DIRECTORY_VISIBILITY_ALL }

    val wait = CompletableDeferred<Incoming.UserInfoReply>()
    userInfoReplyWait?.cancel()
    userInfoReplyWait = wait
    _userInfo.value = previous.copy(
        imViaEmail = targetImViaEmail,
        directoryVisibility = targetVisibility,
        updating = true,
        lastError = null,
        lastErrorReason = null,
    )

    try {
        root.send(
            Messages.updateUserInfo(
                agentId = identity.agentId,
                sessionId = identity.sessionId,
                imViaEmail = targetImViaEmail,
                directoryVisibility = targetVisibility,
            ),
        )
        val reply = withTimeoutOrNull(timeoutMs.coerceAtLeast(1L)) { wait.await() }
        if (reply != null) {
            val confirmed = UserInfoState(
                imViaEmail = reply.imViaEmail,
                directoryVisibility = reply.directoryVisibility.ifBlank { UserInfoState.DIRECTORY_VISIBILITY_ALL },
                email = reply.email,
                loaded = true,
                updating = false,
                lastError = null,
                lastErrorReason = null,
                lastConfirmedAtMs = clock(),
            )
            _userInfo.value = confirmed
            Result.success(confirmed)
        } else {
            val msg = "Timed out waiting for simulator UserInfoReply."
            _userInfo.value = previous.copy(
                updating = false,
                lastError = msg,
                lastErrorReason = UserInfoError.Timeout,
            )
            Result.failure(java.io.IOException(msg))
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        _userInfo.value = previous.copy(updating = false)
        throw e
    } catch (e: Exception) {
        val diagnosticDetail = e.message?.trim()?.takeIf { it.isNotEmpty() }
        val msg = diagnosticDetail ?: "Failed to update account privacy."
        _userInfo.value = previous.copy(
            updating = false,
            lastError = msg,
            lastErrorReason = classifyUserInfoException(e),
        )
        Result.failure(e)
    } finally {
        if (userInfoReplyWait === wait) {
            userInfoReplyWait = null
        }
    }
}

private fun classifyAccountMaturityException(error: Throwable): AccountMaturityError {
    val visited = HashSet<Throwable>()
    var current: Throwable? = error
    var depth = 0
    while (current != null && depth < 6 && visited.add(current)) {
        when (current) {
            is SocketTimeoutException,
            is TimeoutCancellationException,
            is TimeoutException,
            is InterruptedIOException,
            -> return AccountMaturityError.Timeout

            is UnknownHostException,
            is ConnectException,
            is NoRouteToHostException,
            is SocketException,
            is SSLException,
            -> return AccountMaturityError.NetworkUnavailable
        }
        current = current.cause
        depth++
    }
    return AccountMaturityError.UpdateFailed
}

private fun classifyUserInfoException(error: Throwable): UserInfoError {
    val visited = HashSet<Throwable>()
    var current: Throwable? = error
    var depth = 0
    while (current != null && depth < 6 && visited.add(current)) {
        when (current) {
            is SocketTimeoutException,
            is TimeoutCancellationException,
            is TimeoutException,
            is InterruptedIOException,
            -> return UserInfoError.Timeout

            is UnknownHostException,
            is ConnectException,
            is NoRouteToHostException,
            is SocketException,
            is SSLException,
            -> return UserInfoError.NetworkUnavailable
        }
        current = current.cause
        depth++
    }
    return UserInfoError.UpdateFailed
}

/** Start or stop one or more avatar animations via `AgentAnimation` (used by client-side AO & presence). */
internal fun ViewerSession.sendAnimationsImpl(
    updates: List<Pair<UUID, Boolean>>,
    autoStopOneShots: Boolean = false,
) {
    if (updates.isEmpty() || tearingDown || _state.value != ConnectionState.CONNECTED) return
    val identity = snapshotSessionIdentity() ?: return
    val root = circuit ?: return
    val epoch = _simulatorAnimationEpoch.value
    fun isCurrent(): Boolean = !tearingDown && _state.value == ConnectionState.CONNECTED &&
        circuit === root && snapshotSessionIdentity() == identity && _simulatorAnimationEpoch.value == epoch
    localOneShotAnimationCoordinator.sendLocalCommands(
        updates = updates,
        autoStopOneShots = autoStopOneShots,
        send = {
            if (!isCurrent()) {
                false
            } else {
                localAnimationTracker.recordUpdates(updates)
                root.send(Messages.agentAnimations(identity.agentId, identity.sessionId, updates))
                true
            }
        },
        stop = { animationId ->
            // The coordinator serializes this with reset/retrigger. Never send
            // via a replacement session or circuit, even if the UUID matches.
            if (isCurrent()) {
                localAnimationTracker.recordUpdate(animationId, false)
                root.send(Messages.agentAnimation(identity.agentId, identity.sessionId, animationId, start = false))
            }
        },
    )
}

/**
 * Broadcast a 3D sound trigger (`SoundTrigger`, High 29) at the resident's current position
 * and region handle, matching [executeGestureSteps]. Returns `true` if the packet was sent.
 */
internal fun ViewerSession.playSoundInWorldImpl(soundId: UUID, gain: Float = 1.0f): Boolean {
    if (soundId == Messages.NULL_UUID || _state.value != ConnectionState.CONNECTED) return false
    val c = circuit ?: return false
    val here = _agentPosition.value ?: Vec3(128f, 128f, 30f)
    val regionHandle = _region.value?.handle ?: 0L
    val clampedGain = if (gain.isFinite()) gain.coerceIn(0f, 1f) else 1.0f
    c.send(Messages.soundTrigger(soundId, agentId, agentId, Messages.NULL_UUID, regionHandle, here, clampedGain))
    return true
}

/** Update resident presence (`ONLINE`, `AWAY`, `BUSY`) and sync `AgentControl.AWAY` + SL built-in animations. */
internal fun ViewerSession.setPresenceImpl(status: PresenceStatus) {
    synchronized(presenceInactivityLock) {
        presenceInactivityTracker.onManualStatusSelected(status, monotonicClock())
        _autoAwayActive.value = false
    }
    val prev = _presenceConfig.value.status
    if (prev == status) {
        syncPresenceInactivityMonitor()
        return
    }
    applyPresenceStatusTransition(status)
    syncPresenceInactivityMonitor()
}

/**
 * Applies an automatic presence status transition driven by Android OS Do Not Disturb sync
 * without treating it as a manual override.
 */
internal fun ViewerSession.setPresenceFromOsDndImpl(status: PresenceStatus) {
    synchronized(presenceInactivityLock) {
        presenceInactivityTracker.onManualStatusSelected(status, monotonicClock())
        _autoAwayActive.value = false
    }
    val prev = _presenceConfig.value.status
    if (prev == status) {
        syncPresenceInactivityMonitor()
        return
    }
    val reason = when (status) {
        PresenceStatus.BUSY -> PresenceTransitionReason.AUTO_BUSY_OS_DND
        PresenceStatus.ONLINE -> PresenceTransitionReason.AUTO_RESTORE_ONLINE
        PresenceStatus.AWAY -> PresenceTransitionReason.AUTO_AWAY_BACKGROUND
    }
    applyPresenceStatusTransition(status, reason = reason)
    syncPresenceInactivityMonitor(resetActivityClock = status == PresenceStatus.ONLINE)
}

/** Update persisted Away/Busy/auto-away and granular auto-response settings. */
internal fun ViewerSession.updatePresenceConfigImpl(config: PresenceConfig) {
    val prevStatus = _presenceConfig.value.status
    if (prevStatus != config.status) {
        synchronized(presenceInactivityLock) {
            presenceInactivityTracker.onManualStatusSelected(config.status, monotonicClock())
            _autoAwayActive.value = false
        }
    }
    _presenceConfig.value = config
    if (prevStatus != config.status) {
        syncEffectiveDoNotDisturb()
        if (config.status == PresenceStatus.ONLINE) {
            presenceAutoReplyPolicy.clearHistory()
        }
    }
    if (prevStatus != config.status && _state.value == ConnectionState.CONNECTED) {
        val anims = ArrayList<Pair<UUID, Boolean>>(2)
        if (prevStatus == PresenceStatus.AWAY) anims += (PresenceStatus.AWAY_ANIM_ID to false)
        if (prevStatus == PresenceStatus.BUSY) anims += (PresenceStatus.BUSY_ANIM_ID to false)
        if (config.status == PresenceStatus.AWAY) anims += (PresenceStatus.AWAY_ANIM_ID to true)
        if (config.status == PresenceStatus.BUSY) anims += (PresenceStatus.BUSY_ANIM_ID to true)
        if (anims.isNotEmpty()) sendAnimations(anims)
        sendAgentUpdate()
    }
    if (prevStatus == config.status) {
        evaluateBackgroundAutoAwayIfConnected()
    }
    syncPresenceInactivityMonitor()
}

internal fun ViewerSession.evaluateBackgroundAutoAwayIfConnected() {
    if (_state.value != ConnectionState.CONNECTED || _inForeground.value) return
    val bgAway = synchronized(presenceInactivityLock) {
        presenceInactivityTracker.setForeground(false)
        val triggered = presenceInactivityTracker.evaluateBackgroundAutoAway(
            config = _presenceConfig.value,
            currentStatus = _presenceConfig.value.status,
            nowMs = monotonicClock(),
        )
        _autoAwayActive.value = presenceInactivityTracker.autoAwayActive
        triggered
    }
    if (bgAway != null) {
        applyPresenceStatusTransition(
            status = bgAway,
            reason = PresenceTransitionReason.AUTO_AWAY_BACKGROUND,
        )
    }
}

/**
 * Records active resident input (chat, IM, avatar movement, or foreground UI interaction).
 * Automatically clears automatic Away back to [PresenceStatus.ONLINE] while leaving manual Away
 * and manual Busy untouched.
 */
internal fun ViewerSession.recordUserActivityImpl() {
    val restoredStatus = synchronized(presenceInactivityLock) {
        val status = presenceInactivityTracker.recordActivity(
            nowMs = monotonicClock(),
            currentStatus = _presenceConfig.value.status,
        )
        _autoAwayActive.value = presenceInactivityTracker.autoAwayActive
        status
    }
    if (restoredStatus != null) {
        applyPresenceStatusTransition(
            status = restoredStatus,
            reason = PresenceTransitionReason.AUTO_RESTORE_ONLINE,
        )
        syncPresenceInactivityMonitor()
    }
}

internal fun ViewerSession.checkPresenceInactivityNow(): Boolean {
    if (_state.value != ConnectionState.CONNECTED) return false
    val config = _presenceConfig.value
    val nextStatus = synchronized(presenceInactivityLock) {
        val triggered = presenceInactivityTracker.evaluateTimeout(config, config.status, monotonicClock())
        _autoAwayActive.value = presenceInactivityTracker.autoAwayActive
        triggered
    } ?: return false
    applyPresenceStatusTransition(
        status = nextStatus,
        reason = PresenceTransitionReason.AUTO_AWAY_INACTIVITY,
    )
    syncPresenceInactivityMonitor()
    return true
}

internal fun ViewerSession.applyPresenceStatusTransition(
    status: PresenceStatus,
    reason: PresenceTransitionReason = PresenceTransitionReason.MANUAL,
) {
    val prev = _presenceConfig.value.status
    if (prev == status) return
    _presenceConfig.update { it.copy(status = status) }
    syncEffectiveDoNotDisturb()
    if (status == PresenceStatus.ONLINE) {
        presenceAutoReplyPolicy.clearHistory()
    }
    if (_state.value == ConnectionState.CONNECTED) {
        val anims = ArrayList<Pair<UUID, Boolean>>(2)
        if (prev == PresenceStatus.AWAY) anims += (PresenceStatus.AWAY_ANIM_ID to false)
        if (prev == PresenceStatus.BUSY) anims += (PresenceStatus.BUSY_ANIM_ID to false)
        if (status == PresenceStatus.AWAY) anims += (PresenceStatus.AWAY_ANIM_ID to true)
        if (status == PresenceStatus.BUSY) anims += (PresenceStatus.BUSY_ANIM_ID to true)
        if (anims.isNotEmpty()) sendAnimations(anims)
        sendAgentUpdate()
    }
    val formatted = presenceNoticeFormatter.formatStatusTransition(status, reason)
    system(SystemChatReason.PresenceTransition(status, reason, formatted), diagnosticText = formatted)
}

internal fun ViewerSession.syncPresenceInactivityMonitor(resetActivityClock: Boolean = false) {
    synchronized(presenceInactivityLock) {
        if (resetActivityClock && !presenceInactivityTracker.autoAwayActive) {
            presenceInactivityTracker.reset(monotonicClock())
        }
        val config = _presenceConfig.value
        val shouldMonitor = _state.value == ConnectionState.CONNECTED &&
            config.status == PresenceStatus.ONLINE &&
            config.normalizedAutoAwayTimeoutSeconds() > 0
        if (!shouldMonitor) {
            presenceInactivityJob?.cancel()
            presenceInactivityJob = null
            drainPresenceInactivityWake()
            return
        }
        if (presenceInactivityJob?.isActive != true) {
            drainPresenceInactivityWake()
            presenceInactivityJob = launchPresenceInactivityMonitor()
        } else {
            val _ = presenceInactivityWake.trySend(Unit)
        }
    }
}

private fun ViewerSession.launchPresenceInactivityMonitor(): Job = run {
    scope.launch {
        while (currentCoroutineContext().isActive) {
            if (_state.value != ConnectionState.CONNECTED) return@launch
            val config = _presenceConfig.value
            val now = monotonicClock()
            val (nextStatus, remainingMs) = synchronized(presenceInactivityLock) {
                val triggered = presenceInactivityTracker.evaluateTimeout(config, config.status, now)
                if (triggered != null) {
                    _autoAwayActive.value = presenceInactivityTracker.autoAwayActive
                    triggered to null
                } else {
                    null to presenceInactivityTracker.remainingTimeoutMs(config, config.status, now)
                }
            }
            if (nextStatus != null) {
                applyPresenceStatusTransition(
                    status = nextStatus,
                    reason = PresenceTransitionReason.AUTO_AWAY_INACTIVITY,
                )
                return@launch
            }
            if (remainingMs == null) return@launch
            val _ = withTimeoutOrNull(remainingMs.coerceAtLeast(1L)) {
                presenceInactivityWake.receive()
            }
            _presenceInactivityMonitorWakeCount.update { it + 1L }
        }
    }
}

internal fun ViewerSession.maybeSendPresenceAutoReply(
    m: Incoming.InstantMessage,
    isMuted: Boolean,
    addLocalEcho: Boolean,
) {
    if (m.offline != 0 || m.fromGroup || m.dialog != ImDialog.MESSAGE_FROM_AGENT) return
    if (_state.value != ConnectionState.CONNECTED) return
    val from = m.fromAgentId
    if (!RlvaImGate.canSendIm(rlva, from, m.fromName)) return
    val isFriend = _friends.value.any { it.id == from }
    val isVipFriend = isFriend && from in _vipFriendIds.value
    val decision = presenceAutoReplyPolicy.evaluateReply(
        config = _presenceConfig.value,
        senderId = from,
        selfId = selfId,
        fromGroup = false,
        isStandardAgentIm = true,
        nowMs = clock(),
        isFriend = isFriend,
        isMuted = isMuted,
        isVipFriend = isVipFriend,
    ) ?: return
    circuit?.send(
        Messages.instantMessage(
            agentId = agentId,
            sessionId = sessionId,
            fromName = selfName ?: "",
            toId = from,
            text = decision.message,
            dialog = ImDialog.BUSY_AUTO_RESPONSE,
            sessionIdForIm = m.sessionId,
        ),
    )
    if (addLocalEcho) {
        val _ = appendLiveChat { id ->
            ChatEntry(
                id,
                ChatKind.IM,
                from,
                selfName ?: presenceNoticeFormatter.fallbackSelfSenderName(),
                presenceNoticeFormatter.formatAutoReplyEcho(decision),
                1,
                m.sessionId,
                true,
                clock(),
                peerName = m.fromName.takeIf { it.isNotBlank() },
            )
        }
    }
}

internal fun ViewerSession.replayPresenceAnimationsIfNeeded() {
    if (_state.value != ConnectionState.CONNECTED) return
    val animId = when (_presenceConfig.value.status) {
        PresenceStatus.AWAY -> PresenceStatus.AWAY_ANIM_ID
        PresenceStatus.BUSY -> PresenceStatus.BUSY_ANIM_ID
        PresenceStatus.ONLINE -> return
    }
    sendAnimations(listOf(animId to true))
    sendAgentUpdate()
}
