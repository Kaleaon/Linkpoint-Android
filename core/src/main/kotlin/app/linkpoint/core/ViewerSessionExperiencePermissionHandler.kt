package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.REGION_DEPARTURE_EXPIRY_SUMMARY
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.put
import java.util.UUID

internal class ViewerSessionExperiencePermissionHandler(
    private val session: ViewerSession,
) {
    /** Answer a ScriptQuestion runtime permission prompt (Grant or Deny) and log a nearby-chat audit entry. */
    fun answerScriptPermission(prompt: ScriptPermissionPrompt, grant: Boolean) {
        with(session) {
            requireConnected()
            val answerBits = if (grant) prompt.questions else 0
            circuit!!.send(Messages.scriptAnswerYes(agentId, sessionId, prompt.taskId, prompt.itemId, answerBits))
            if (grant) {
                avatarHealthCoordinator.recordGrantedScriptObject(prompt.taskId)
            }
            _scriptPermissions.update { list -> list - prompt }
            val action = if (grant) "Granted" else "Denied"
            val perms = prompt.permissionLabels.joinToString(", ")
            val obj = prompt.objectName.ifBlank { "Scripted Object" }
            val owner = prompt.objectOwner.ifBlank { "Unknown" }
            val prefix = if (prompt.requiresCaution) "[Script Security Audit] " else "[Script Permissions] "
            system("$prefix$action $perms for $obj (Owner: $owner)")
            resolveNotificationsByReference(
                referenceId = scriptPermissionRefId(prompt),
                status = NotificationStatus.RESOLVED,
                resolutionSummary = action,
            )
        }
    }

    /**
     * Silently dismiss a ScriptQuestion runtime permission prompt locally without sending
     * `ScriptAnswerYes` (works even while disconnected so stale prompts can always be closed).
     */
    fun ignoreScriptPermission(prompt: ScriptPermissionPrompt) {
        with(session) {
            val removed = mutableListOf<ScriptPermissionPrompt>()
            _scriptPermissions.update { list ->
                removed.clear()
                list.filterNot { candidate ->
                    val matches = candidate.taskId == prompt.taskId && candidate.itemId == prompt.itemId
                    if (matches) removed += candidate
                    matches
                }
            }
            val perms = prompt.permissionLabels.joinToString(", ")
            val obj = prompt.objectName.ifBlank { "Scripted Object" }
            val owner = prompt.objectOwner.ifBlank { "Unknown" }
            val prefix = if (prompt.requiresCaution) "[Script Security Audit] " else "[Script Permissions] "
            system("${prefix}Ignored $perms for $obj (Owner: $owner)")
            val refsToResolve = buildSet {
                add(scriptPermissionRefId(prompt))
                for (r in removed) add(scriptPermissionRefId(r))
            }
            for (refId in refsToResolve) {
                resolveNotificationsByReference(
                    referenceId = refId,
                    status = NotificationStatus.DISMISSED,
                    resolutionSummary = "Ignored",
                )
            }
        }
    }

    /**
     * Answer an incoming Second Life Experience permission prompt (`ALLOW`, `IGNORE`, or `BLOCK`).
     *
     * - [ExperiencePermissionDecision.IGNORE] dismisses the prompt locally without a server write.
     * - [ExperiencePermissionDecision.ALLOW] transmits UDP `ScriptAnswerYes` (Low 132) with the
     *   requested permission bitmask so the simulator grants the Experience permission.
     * - [ExperiencePermissionDecision.BLOCK] sends an `ExperiencePreferences` HTTP `PUT` request
     *   blocking the Experience (obeying [endpointPolicy] and [Caps.MAX_CAPABILITY_RESPONSE_BYTES])
     *   and transmits UDP `ScriptAnswerYes` (Low 132) with zero permissions.
     *
     * If the session is not connected or the capability call fails, the prompt remains actionable
     * in [experiencePermissions] and a [Result.failure] is returned so the UI can display an inline
     * error notice.
     */
    suspend fun answerExperiencePermission(
        prompt: ExperiencePermissionPrompt,
        decision: ExperiencePermissionDecision,
    ): Result<Unit> {
        with(session) {
            val expTitle = prompt.displayTitle
            val objLabel = prompt.displayObjectName
            val ownerLabel = prompt.displayOwner
            val refId = experiencePermissionRefId(prompt)

            if (decision == ExperiencePermissionDecision.IGNORE) {
                _experiencePermissions.update { list -> list.filterNot { it.experienceId == prompt.experienceId } }
                val objectSuffix = if (objLabel.isNotBlank()) " (Object: $objLabel)" else ""
                system("[Experience Permissions] Ignored $expTitle$objectSuffix")
                resolveNotificationsByReference(
                    referenceId = refId,
                    status = NotificationStatus.DISMISSED,
                    resolutionSummary = "Ignored",
                )
                return Result.success(Unit)
            }

            if (_state.value != ConnectionState.CONNECTED) {
                return Result.failure(IllegalStateException("Session is reconnecting. Try again once connected."))
            }
            val activeCircuit = circuit
                ?: return Result.failure(IllegalStateException("Session is reconnecting. Try again once connected."))

            if (decision == ExperiencePermissionDecision.BLOCK) {
                val capUrl = _capabilities.value["ExperiencePreferences"]?.takeIf { it.isNotBlank() }
                    ?: return Result.failure(IllegalStateException("This grid does not advertise ExperiencePreferences."))
                val payload = ExperienceProtocol.encodeExperiencePreferencesPutPayload(
                    prompt.experienceId,
                    AgentExperienceAction.BLOCK,
                ) ?: return Result.failure(IllegalStateException("Failed to encode ExperiencePreferences payload."))

                val response = try {
                    endpointPolicy.validateUrl(capUrl, allowUnresolvedHost = true)
                    withContext(Dispatchers.IO) {
                        http.put(
                            url = capUrl,
                            body = payload,
                            contentType = "application/llsd+xml",
                            headers = mapOf("Accept" to "application/llsd+xml"),
                            timeoutMs = 15_000,
                            maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = e.message?.takeIf { it.isNotBlank() } ?: "Failed to update Experience permissions."
                    return Result.failure(IllegalStateException(msg, e))
                }

                if (!response.ok) {
                    return Result.failure(
                        HttpStatusException(
                            response.status,
                            "Experience permission update failed (HTTP ${response.status}).",
                        ),
                    )
                }
            }

            val taskId = prompt.taskId ?: prompt.objectId
            val itemId = prompt.itemId
            if (taskId != null && itemId != null) {
                val answerBits = if (decision == ExperiencePermissionDecision.ALLOW) prompt.questions else 0
                activeCircuit.send(Messages.scriptAnswerYes(agentId, sessionId, taskId, itemId, answerBits))
            }

            _experiencePermissions.update { list -> list.filterNot { it.experienceId == prompt.experienceId } }
            val managementAction = when (decision) {
                ExperiencePermissionDecision.ALLOW -> AgentExperienceAction.ALLOW
                ExperiencePermissionDecision.BLOCK -> AgentExperienceAction.BLOCK
                ExperiencePermissionDecision.IGNORE -> null
            }
            if (prompt.summary != null) {
                val _ = experienceSummaryCache.putIfAbsent(prompt.experienceId, prompt.summary)
            }
            if (managementAction != null) {
                applyLocalExperienceDecision(prompt.experienceId, managementAction)
            }
            val action = when (decision) {
                ExperiencePermissionDecision.ALLOW -> "Allowed"
                ExperiencePermissionDecision.BLOCK -> "Blocked"
                ExperiencePermissionDecision.IGNORE -> "Ignored"
            }
            val details = buildList {
                if (objLabel.isNotBlank()) add("Object: $objLabel")
                if (ownerLabel != "—") add("Owner: $ownerLabel")
            }.joinToString(", ")
            val detailSuffix = if (details.isNotEmpty()) " ($details)" else ""
            system("[Experience Permissions] $action $expTitle$detailSuffix")
            resolveNotificationsByReference(
                referenceId = refId,
                status = NotificationStatus.RESOLVED,
                resolutionSummary = action,
            )
            return Result.success(Unit)
        }
    }

    /**
     * Lazily fetches the resident's allowed and blocked Experience UUID lists from
     * `GetExperiences` (falling back to `AgentExperiences` if advertised) and batch-enriches any
     * uncached entries via `GetExperienceInfo`.
     * Does not issue capability requests when [force] is `false` and the list is already loaded,
     * or when the active grid does not advertise `GetExperiences` / `AgentExperiences`.
     */
    suspend fun refreshAgentExperiences(force: Boolean = false): Result<Unit> = with(session) {
        agentExperiencesMutex.withLock {
            val caps = awaitSettledCapabilities(listOf("GetExperiences", "AgentExperiences", "ExperiencePreferences"))
            val current = _agentExperiences.value
            val listCapUrl = caps["GetExperiences"]?.takeIf { it.isNotBlank() }
                ?: caps["AgentExperiences"]?.takeIf { it.isNotBlank() }
            val prefsCapUrl = caps["ExperiencePreferences"]?.takeIf { it.isNotBlank() }
            val hasListCap = listCapUrl != null
            val canManage = prefsCapUrl != null

            if (_state.value != ConnectionState.CONNECTED) {
                val err = "Session is reconnecting. Try again once connected."
                _agentExperiences.update {
                    it.copy(
                        loading = false,
                        error = err,
                        capabilitiesAvailable = hasListCap || canManage,
                        canManage = canManage,
                    )
                }
                return@withLock Result.failure(IllegalStateException(err))
            }

            if (!hasListCap) {
                _agentExperiences.update {
                    it.copy(
                        loading = false,
                        error = null,
                        capabilitiesAvailable = canManage,
                        canManage = canManage,
                    )
                }
                return@withLock Result.success(Unit)
            }

            if (!force && current.loaded && current.error == null) {
                fetchUncachedExperienceSummaries(current.allowedIds + current.blockedIds)
                return@withLock Result.success(Unit)
            }

            _agentExperiences.update {
                it.copy(
                    loading = true,
                    error = null,
                    capabilitiesAvailable = true,
                    canManage = canManage,
                )
            }

            val response = try {
                endpointPolicy.validateUrl(listCapUrl, allowUnresolvedHost = true)
                withContext(Dispatchers.IO) {
                    http.get(
                        url = listCapUrl,
                        headers = mapOf("Accept" to "application/llsd+xml"),
                        timeoutMs = 15_000,
                        maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                    )
                }
            } catch (e: CancellationException) {
                _agentExperiences.update { it.copy(loading = false) }
                throw e
            } catch (e: Exception) {
                val msg = e.message?.takeIf { it.isNotBlank() } ?: "Failed to load Experiences."
                _agentExperiences.update { it.copy(loading = false, error = msg) }
                return@withLock Result.failure(IllegalStateException(msg, e))
            }

            if (!response.ok) {
                val msg = "Failed to load Experiences (HTTP ${response.status})."
                _agentExperiences.update { it.copy(loading = false, error = msg) }
                return@withLock Result.failure(HttpStatusException(response.status, msg))
            }

            val parsed = runCatching { Llsd.parseXml(response.body) }.getOrNull()
            val lists = ExperienceProtocol.parseAgentExperiences(parsed)
            if (lists == null) {
                val msg = "Simulator returned an unreadable GetExperiences response."
                _agentExperiences.update { it.copy(loading = false, error = msg) }
                return@withLock Result.failure(IllegalStateException(msg))
            }

            synchronized(experienceSummariesLock) {
                _agentExperiences.update {
                    it.copy(
                        allowedIds = lists.allowed,
                        blockedIds = lists.blocked,
                        summaries = experienceSummaryCache.toMap(),
                        loading = false,
                        loaded = true,
                        error = null,
                        capabilitiesAvailable = true,
                        canManage = canManage,
                    )
                }
            }

            fetchUncachedExperienceSummaries(lists.allowed + lists.blocked)
            Result.success(Unit)
        }
    }

    /**
     * Submits a management action (`ALLOW`, `BLOCK`, or `FORGET`) for [experienceId] to
     * `ExperiencePreferences` via HTTP `PUT` (`ALLOW`/`BLOCK`) or HTTP `DELETE` (`FORGET`).
     * On HTTP 2xx, updates local allowed/blocked lists immediately and logs an audit line to
     * nearby system chat. On failure, leaves existing lists untouched.
     */
    suspend fun updateAgentExperience(
        experienceId: UUID,
        action: AgentExperienceAction,
    ): Result<Unit> {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED) {
                return Result.failure(IllegalStateException("Session is reconnecting. Try again once connected."))
            }
            val capUrl = _capabilities.value["ExperiencePreferences"]?.takeIf { it.isNotBlank() }
                ?: return Result.failure(IllegalStateException("This grid does not advertise ExperiencePreferences."))

            val response = try {
                if (action == AgentExperienceAction.FORGET) {
                    val deleteUrl = ExperienceProtocol.buildExperiencePreferencesDeleteUrl(capUrl, experienceId)
                    endpointPolicy.validateUrl(deleteUrl, allowUnresolvedHost = true)
                    withContext(Dispatchers.IO) {
                        http.delete(
                            url = deleteUrl,
                            headers = mapOf("Accept" to "application/llsd+xml"),
                            timeoutMs = 15_000,
                            maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                        )
                    }
                } else {
                    val payload = ExperienceProtocol.encodeExperiencePreferencesPutPayload(experienceId, action)
                        ?: return Result.failure(IllegalStateException("Failed to encode ExperiencePreferences payload."))
                    endpointPolicy.validateUrl(capUrl, allowUnresolvedHost = true)
                    withContext(Dispatchers.IO) {
                        http.put(
                            url = capUrl,
                            body = payload,
                            contentType = "application/llsd+xml",
                            headers = mapOf("Accept" to "application/llsd+xml"),
                            timeoutMs = 15_000,
                            maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message?.takeIf { it.isNotBlank() } ?: "Failed to update Experience permissions."
                return Result.failure(IllegalStateException(msg, e))
            }

            if (!response.ok) {
                return Result.failure(
                    HttpStatusException(
                        response.status,
                        "Experience permission update failed (HTTP ${response.status}).",
                    ),
                )
            }

            applyLocalExperienceDecision(experienceId, action)
            val cached = experienceSummaryCache[experienceId]
            val title = cached?.name?.takeIf { it.isNotBlank() } ?: experienceId.toString()
            val owner = cached?.ownerName?.takeIf { it.isNotBlank() }
            val verb = when (action) {
                AgentExperienceAction.ALLOW -> "Allowed"
                AgentExperienceAction.BLOCK -> "Blocked"
                AgentExperienceAction.FORGET -> "Forgot"
            }
            val ownerSuffix = if (owner != null) " (Owner: $owner)" else ""
            system("[Experience Permissions] $verb $title$ownerSuffix")

            if (action == AgentExperienceAction.ALLOW || action == AgentExperienceAction.BLOCK) {
                val matchingPrompts = _experiencePermissions.value.filter { it.experienceId == experienceId }
                if (matchingPrompts.isNotEmpty()) {
                    _experiencePermissions.update { list -> list.filterNot { it.experienceId == experienceId } }
                    for (prompt in matchingPrompts) {
                        resolveNotificationsByReference(
                            referenceId = experiencePermissionRefId(prompt),
                            status = NotificationStatus.RESOLVED,
                            resolutionSummary = verb,
                        )
                    }
                }
            }
            return Result.success(Unit)
        }
    }

    private fun applyLocalExperienceDecision(
        experienceId: UUID,
        action: AgentExperienceAction,
    ) {
        with(session) {
            synchronized(experienceSummariesLock) {
                _agentExperiences.update { state ->
                    val nextAllowed = when (action) {
                        AgentExperienceAction.ALLOW -> (state.allowedIds.filterNot { it == experienceId } + experienceId)
                        AgentExperienceAction.BLOCK, AgentExperienceAction.FORGET -> state.allowedIds.filterNot { it == experienceId }
                    }
                    val nextBlocked = when (action) {
                        AgentExperienceAction.BLOCK -> (state.blockedIds.filterNot { it == experienceId } + experienceId)
                        AgentExperienceAction.ALLOW, AgentExperienceAction.FORGET -> state.blockedIds.filterNot { it == experienceId }
                    }
                    state.copy(
                        allowedIds = nextAllowed,
                        blockedIds = nextBlocked,
                        summaries = experienceSummaryCache.toMap(),
                    )
                }
            }
        }
    }

    fun onExperiencePermissionRequest(rawPrompt: ExperiencePermissionPrompt) {
        with(session) {
            if (isMuted(rawPrompt.objectId, rawPrompt.objectName) || isMuted(rawPrompt.ownerId, rawPrompt.ownerName)) {
                return
            }
            val cachedSummary = experienceSummaryCache[rawPrompt.experienceId]?.let { cached ->
                val resolvedCachedOwner = cached.ownerName.ifBlank {
                    cached.ownerId?.let { names[it] }.orEmpty()
                }
                if (resolvedCachedOwner != cached.ownerName) {
                    cached.copy(ownerName = resolvedCachedOwner).also { updated ->
                        experienceSummaryCache[rawPrompt.experienceId] = updated
                        publishExperienceSummariesSnapshot()
                    }
                } else {
                    cached
                }
            }
            val resolvedOwnerName = rawPrompt.ownerName.ifBlank {
                cachedSummary?.ownerName?.takeIf { it.isNotBlank() }
                    ?: (rawPrompt.ownerId ?: cachedSummary?.ownerId)?.let { names[it] }.orEmpty()
            }
            val prompt = rawPrompt.copy(
                summary = cachedSummary ?: rawPrompt.summary,
                experienceName = cachedSummary?.name?.ifBlank { rawPrompt.experienceName } ?: rawPrompt.experienceName,
                description = cachedSummary?.description?.ifBlank { rawPrompt.description } ?: rawPrompt.description,
                ownerId = rawPrompt.ownerId ?: cachedSummary?.ownerId,
                ownerName = resolvedOwnerName,
            )
            if (prompt.ownerId != null && prompt.ownerName.isBlank()) {
                requestNames(listOf(prompt.ownerId))
            }
            recordExperiencePermissionNotification(prompt)
            _experiencePermissions.update { queue ->
                val existing = queue.firstOrNull { it.experienceId == prompt.experienceId }
                val merged = if (existing?.summary != null && prompt.summary == null) {
                    prompt.copy(summary = existing.summary)
                } else {
                    prompt
                }
                (queue.filterNot { it.experienceId == prompt.experienceId } + merged).takeLast(16)
            }
            if (prompt.summary == null) {
                enrichExperiencePermissionPrompt(prompt)
            }
        }
    }

    private fun enrichExperiencePermissionPrompt(prompt: ExperiencePermissionPrompt) {
        with(session) {
            val cached = experienceSummaryCache[prompt.experienceId]
            if (cached != null) {
                applyCachedSummariesToPrompts(mapOf(prompt.experienceId to cached))
                return
            }
            if (_capabilities.value["GetExperienceInfo"].isNullOrBlank()) return
            val _ = scope.launch(Dispatchers.IO) {
                fetchUncachedExperienceSummaries(listOf(prompt.experienceId))
            }
        }
    }

    /**
     * Fetches and caches metadata for a single Second Life Experience via `GetExperienceInfo`,
     * returning the cached [ExperienceSummary] when already known.
     */
    suspend fun requestExperienceSummary(experienceId: UUID): ExperienceSummary? {
        with(session) {
            experienceSummaryCache[experienceId]?.let { return it }
            fetchUncachedExperienceSummaries(listOf(experienceId))
            return experienceSummaryCache[experienceId]
        }
    }

    suspend fun fetchUncachedExperienceSummaries(experienceIds: Collection<UUID>) {
        with(session) {
            val capUrl = _capabilities.value["GetExperienceInfo"]?.takeIf { it.isNotBlank() } ?: return
            val uncached = LinkedHashSet<UUID>()
            for (id in experienceIds) {
                if (!experienceSummaryCache.containsKey(id) && experienceFetchInFlight.add(id)) {
                    uncached += id
                }
            }
            if (uncached.isEmpty()) return

            val fetchedById = HashMap<UUID, ExperienceSummary>()
            val missingOwnerIds = LinkedHashSet<UUID>()
            try {
                for (batch in uncached.chunked(20)) {
                    try {
                        val requestUrl = ExperienceProtocol.buildGetExperienceInfoBatchUrl(capUrl, batch)
                        endpointPolicy.validateUrl(requestUrl, allowUnresolvedHost = true)
                        val resp = withContext(Dispatchers.IO) {
                            http.get(
                                url = requestUrl,
                                headers = mapOf("Accept" to "application/llsd+xml"),
                                timeoutMs = 15_000,
                                maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                            )
                        }
                        if (!resp.ok) continue
                        val parsed = Llsd.parseXml(resp.body)
                        val summaries = ExperienceProtocol.parseExperienceSummaries(parsed, batch)
                        for (summary in summaries) {
                            val resolvedOwnerName = summary.ownerName.ifBlank {
                                summary.ownerId?.let { names[it] }.orEmpty()
                            }
                            val enrichedSummary = if (resolvedOwnerName != summary.ownerName) {
                                summary.copy(ownerName = resolvedOwnerName)
                            } else {
                                summary
                            }
                            if (enrichedSummary.ownerId != null && enrichedSummary.ownerName.isBlank()) {
                                missingOwnerIds += enrichedSummary.ownerId
                            }
                            experienceSummaryCache[enrichedSummary.experienceId] = enrichedSummary
                            fetchedById[enrichedSummary.experienceId] = enrichedSummary
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Best-effort metadata lookup: fall back to raw object name and Experience UUID.
                    }
                }
            } finally {
                experienceFetchInFlight.removeAll(uncached)
            }

            if (fetchedById.isNotEmpty()) {
                publishExperienceSummariesSnapshot()
                applyCachedSummariesToPrompts(fetchedById)
            }
            if (missingOwnerIds.isNotEmpty()) {
                requestNames(missingOwnerIds.toList())
            }
        }
    }

    fun publishExperienceSummariesSnapshot() {
        with(session) {
            synchronized(experienceSummariesLock) {
                val snapshot = experienceSummaryCache.toMap()
                _agentExperiences.update { it.copy(summaries = snapshot) }
                _parcelExperiences.update { it.copy(summaries = snapshot) }
                _regionExperiences.update { it.copy(summaries = snapshot) }
            }
        }
    }

    /**
     * Fetches the region/estate Key (`trusted`), Allowed, and Blocked Experience UUID lists from
     * `RegionExperiences` via HTTP GET and batch-enriches uncached entries via `GetExperienceInfo`.
     * Does not issue capability requests when the active grid does not advertise `RegionExperiences`.
     */
    suspend fun refreshRegionExperiences(force: Boolean = false): Result<Unit> = with(session) {
        regionExperiencesMutex.withLock {
            val caps = awaitSettledCapabilities(listOf("RegionExperiences"))
            val current = _regionExperiences.value
            val capUrl = caps["RegionExperiences"]?.takeIf { it.isNotBlank() }
            val hasFindByName = !caps["FindExperienceByName"].isNullOrBlank()

            if (_state.value != ConnectionState.CONNECTED) {
                val err = "Session is reconnecting. Try again once connected."
                _regionExperiences.update {
                    it.copy(
                        loading = false,
                        error = err,
                        capabilitiesAvailable = capUrl != null,
                        findByNameAvailable = hasFindByName,
                    )
                }
                return@withLock Result.failure(IllegalStateException(err))
            }

            if (capUrl == null) {
                _regionExperiences.update {
                    it.copy(
                        loading = false,
                        error = null,
                        capabilitiesAvailable = false,
                        findByNameAvailable = hasFindByName,
                    )
                }
                return@withLock Result.success(Unit)
            }

            if (!force && current.loaded && current.error == null) {
                fetchUncachedExperienceSummaries(current.keyIds + current.allowedIds + current.blockedIds)
                return@withLock Result.success(Unit)
            }

            _regionExperiences.update {
                it.copy(
                    loading = true,
                    error = null,
                    capabilitiesAvailable = true,
                    findByNameAvailable = hasFindByName,
                )
            }

            val response = try {
                endpointPolicy.validateUrl(capUrl, allowUnresolvedHost = true)
                withContext(Dispatchers.IO) {
                    http.get(
                        url = capUrl,
                        headers = mapOf("Accept" to "application/llsd+xml"),
                        timeoutMs = 15_000,
                        maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                    )
                }
            } catch (e: CancellationException) {
                _regionExperiences.update { it.copy(loading = false) }
                throw e
            } catch (e: Exception) {
                val msg = e.message?.takeIf { it.isNotBlank() } ?: "Failed to load region Experiences."
                _regionExperiences.update { it.copy(loading = false, error = msg) }
                return@withLock Result.failure(IllegalStateException(msg, e))
            }

            if (!response.ok) {
                val msg = "Failed to load region Experiences (HTTP ${response.status})."
                _regionExperiences.update { it.copy(loading = false, error = msg) }
                return@withLock Result.failure(HttpStatusException(response.status, msg))
            }

            val parsed = runCatching { Llsd.parseXml(response.body) }.getOrNull()
            val lists = ExperienceProtocol.parseRegionExperiences(parsed)
            if (lists == null) {
                val msg = "Simulator returned an unreadable RegionExperiences response."
                _regionExperiences.update { it.copy(loading = false, error = msg) }
                return@withLock Result.failure(IllegalStateException(msg))
            }

            synchronized(experienceSummariesLock) {
                _regionExperiences.update {
                    it.copy(
                        keyIds = lists.key,
                        allowedIds = lists.allowed,
                        blockedIds = lists.blocked,
                        summaries = experienceSummaryCache.toMap(),
                        loading = false,
                        loaded = true,
                        error = null,
                        capabilitiesAvailable = true,
                        findByNameAvailable = hasFindByName,
                    )
                }
            }

            fetchUncachedExperienceSummaries(lists.key + lists.allowed + lists.blocked)
            Result.success(Unit)
        }
    }

    /**
     * Submits updated Key (`trusted`), Allowed, and Blocked Experience UUID lists to the
     * `RegionExperiences` capability via HTTP POST and updates local state on HTTP 2xx.
     */
    suspend fun updateRegionExperiences(
        keyIds: List<UUID>,
        allowedIds: List<UUID>,
        blockedIds: List<UUID>,
    ): Result<Unit> = with(session) {
        regionExperiencesMutex.withLock {
            if (_state.value != ConnectionState.CONNECTED) {
                return@withLock Result.failure(IllegalStateException("Session is reconnecting. Try again once connected."))
            }
            val capUrl = _capabilities.value["RegionExperiences"]?.takeIf { it.isNotBlank() }
                ?: return@withLock Result.failure(IllegalStateException("This grid does not advertise RegionExperiences."))

            val cleanKey = keyIds.filter { it != Messages.NULL_UUID }.distinct()
            val cleanAllowed = allowedIds.filter { it != Messages.NULL_UUID }.distinct()
            val cleanBlocked = blockedIds.filter { it != Messages.NULL_UUID }.distinct()
            val payload = ExperienceProtocol.encodeRegionExperiencesPayload(
                key = cleanKey,
                allowed = cleanAllowed,
                blocked = cleanBlocked,
            )

            val response = try {
                endpointPolicy.validateUrl(capUrl, allowUnresolvedHost = true)
                withContext(Dispatchers.IO) {
                    http.post(
                        url = capUrl,
                        body = payload,
                        contentType = "application/llsd+xml",
                        headers = mapOf("Accept" to "application/llsd+xml"),
                        timeoutMs = 15_000,
                        maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message?.takeIf { it.isNotBlank() } ?: "Failed to update region Experiences."
                return@withLock Result.failure(IllegalStateException(msg, e))
            }

            if (!response.ok) {
                return@withLock Result.failure(
                    HttpStatusException(
                        response.status,
                        "Region Experiences update failed (HTTP ${response.status}).",
                    ),
                )
            }

            val parsed = runCatching { Llsd.parseXml(response.body) }.getOrNull()
            val rootMap = parsed.asLlsdMap()
            val failedMessage = (rootMap?.get("failed") as? String)?.takeIf { it.isNotBlank() }
                ?: (rootMap?.get("error") as? String)?.takeIf { it.isNotBlank() }
            if (failedMessage != null) {
                return@withLock Result.failure(IllegalStateException(failedMessage))
            }

            val returnedLists = if (
                rootMap != null &&
                (rootMap.containsKey("trusted") || rootMap.containsKey("allowed") || rootMap.containsKey("blocked"))
            ) {
                ExperienceProtocol.parseRegionExperiences(rootMap)
            } else {
                null
            }
            val nextKey = returnedLists?.key ?: cleanKey
            val nextAllowed = returnedLists?.allowed ?: cleanAllowed
            val nextBlocked = returnedLists?.blocked ?: cleanBlocked

            synchronized(experienceSummariesLock) {
                _regionExperiences.update {
                    it.copy(
                        keyIds = nextKey,
                        allowedIds = nextAllowed,
                        blockedIds = nextBlocked,
                        summaries = experienceSummaryCache.toMap(),
                        loading = false,
                        loaded = true,
                        error = null,
                    )
                }
            }

            fetchUncachedExperienceSummaries(nextKey + nextAllowed + nextBlocked)
            Result.success(Unit)
        }
    }

    /**
     * Queries `FindExperienceByName` for Experiences matching [query], caches returned metadata
     * into the session-scoped `GetExperienceInfo` cache, and returns the parsed summaries.
     */
    suspend fun findExperiencesByName(
        query: String,
        page: Int = 1,
        pageSize: Int = 20,
    ): Result<List<ExperienceSummary>> {
        with(session) {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) return Result.success(emptyList())
            if (_state.value != ConnectionState.CONNECTED) {
                return Result.failure(IllegalStateException("Session is reconnecting. Try again once connected."))
            }
            val capUrl = _capabilities.value["FindExperienceByName"]?.takeIf { it.isNotBlank() }
                ?: return Result.failure(IllegalStateException("This grid does not advertise FindExperienceByName."))

            val requestUrl = ExperienceProtocol.buildFindExperienceByNameUrl(
                capUrl = capUrl,
                query = trimmed,
                page = page,
                pageSize = pageSize,
            )
            val response = try {
                endpointPolicy.validateUrl(requestUrl, allowUnresolvedHost = true)
                withContext(Dispatchers.IO) {
                    http.get(
                        url = requestUrl,
                        headers = mapOf("Accept" to "application/llsd+xml"),
                        timeoutMs = 15_000,
                        maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message?.takeIf { it.isNotBlank() } ?: "Failed to search Experiences."
                return Result.failure(IllegalStateException(msg, e))
            }

            if (!response.ok) {
                return Result.failure(
                    HttpStatusException(
                        response.status,
                        "Experience search failed (HTTP ${response.status}).",
                    ),
                )
            }

            val parsed = runCatching { Llsd.parseXml(response.body) }.getOrNull()
            val summaries = ExperienceProtocol.parseFindExperienceByName(parsed)
            val missingOwnerIds = LinkedHashSet<UUID>()
            val enriched = summaries.map { summary ->
                val resolvedOwner = summary.ownerName.ifBlank {
                    summary.ownerId?.let { names[it] }.orEmpty()
                }
                val updated = if (resolvedOwner != summary.ownerName) {
                    summary.copy(ownerName = resolvedOwner)
                } else {
                    summary
                }
                if (updated.ownerId != null && updated.ownerName.isBlank()) {
                    missingOwnerIds += updated.ownerId
                }
                experienceSummaryCache[updated.experienceId] = updated
                updated
            }
            if (missingOwnerIds.isNotEmpty()) {
                requestNames(missingOwnerIds.toList())
            }
            if (enriched.isNotEmpty()) {
                publishExperienceSummariesSnapshot()
            }
            return Result.success(enriched)
        }
    }

    private fun applyCachedSummariesToPrompts(summaries: Map<UUID, ExperienceSummary>) {
        with(session) {
            if (summaries.isEmpty()) return
            val updatedPrompts = ArrayList<ExperiencePermissionPrompt>()
            _experiencePermissions.update { queue ->
                updatedPrompts.clear()
                var changed = false
                val next = queue.map { existing ->
                    val fetchedSummary = summaries[existing.experienceId]
                    if (fetchedSummary != null) {
                        // The owner-name reply can land before this enrichment is applied:
                        // fetchUncachedExperienceSummaries requests names before calling
                        // here, and a fast UUIDNameReply backfills the summary cache and
                        // the (still owner-less) prompt, after which requestedNames
                        // suppresses any re-request. Resolve a blank owner name from the
                        // already-learned names so that ordering cannot strand the prompt
                        // (and its notification) with a blank owner forever.
                        val resolvedOwnerId = fetchedSummary.ownerId ?: existing.ownerId
                        val resolvedOwnerName = fetchedSummary.ownerName.ifBlank {
                            resolvedOwnerId?.let { names[it] }.orEmpty()
                        }.ifBlank { existing.ownerName }
                        val enrichedSummary = if (resolvedOwnerName.isNotBlank() &&
                            fetchedSummary.ownerName != resolvedOwnerName
                        ) {
                            fetchedSummary.copy(ownerName = resolvedOwnerName)
                        } else {
                            fetchedSummary
                        }
                        val updated = existing.copy(
                            summary = enrichedSummary,
                            experienceName = enrichedSummary.name.ifBlank { existing.experienceName },
                            description = enrichedSummary.description.ifBlank { existing.description },
                            ownerId = resolvedOwnerId,
                            ownerName = resolvedOwnerName,
                        )
                        if (updated != existing) {
                            changed = true
                            updatedPrompts += updated
                            updated
                        } else {
                            existing
                        }
                    } else {
                        existing
                    }
                }
                if (changed) next else queue
            }
            for (updatedPrompt in updatedPrompts) {
                updateExperiencePermissionNotification(updatedPrompt)
            }
        }
    }

    /**
     * Force-release all script-captured avatar controls (`ForceScriptControlRelease`, Low 192),
     * clear local capture state immediately, and emit a nearby-chat audit entry.
     */
    fun releaseScriptControls() {
        with(session) {
            val wasConnected = _state.value == ConnectionState.CONNECTED
            if (wasConnected) {
                circuit?.send(Messages.forceScriptControlRelease(agentId, sessionId))
            }
            val hadControls = _scriptControls.value.hasCapturedControls
            clearScriptControlState()
            if (wasConnected || hadControls) {
                system("[Script Permissions] Released all script-captured controls")
            }
        }
    }

    fun clearScriptControlState() {
        with(session) {
            synchronized(scriptControlsLock) {
                scriptControlTracker.reset()
                _scriptControls.value = ScriptControlState.NONE
            }
            primaryFireHeld = false
            primaryFireMouselook = false
            pendingFireUpFlags = 0L
        }
    }

    fun clearFollowCamState() {
        with(session) {
            synchronized(followCamLock) {
                followCamStack.clearAll()
                _followCam.value = null
            }
        }
    }

    fun retainFollowCamObjects(keepIds: Set<UUID>) {
        with(session) {
            synchronized(followCamLock) {
                _followCam.value = followCamStack.retainObjects(keepIds)
            }
        }
    }

    fun clearFollowCamObjects(killedIds: Set<UUID>) {
        with(session) {
            if (killedIds.isEmpty()) return
            synchronized(followCamLock) {
                _followCam.value = followCamStack.clearObjects(killedIds)
            }
        }
    }

    /**
     * Collect object UUIDs that remain attached to the local avatar across a simulator handoff
     * (worn HUDs and body attachments, root and child prims) and, when [includeSeatedLinkset] is
     * true and the avatar is seated, the seated linkset root and child prims.
     * Must be called while holding [sitStateLock] before [scene.clear] wipes the old region.
     */
    fun collectSurvivingRegionObjectIds(includeSeatedLinkset: Boolean): Set<UUID> {
        with(session) {
            val keepIds = HashSet<UUID>()
            val selfAvatar = selfId?.let { scene.findByFullId(it) }
            scene.forEachObject { obj ->
                val attachRoot = scene.attachmentRoot(obj)
                val isOwnAttachment = if (attachRoot != null) {
                    selfAvatar == null || attachRoot.parentId == selfAvatar.localId
                } else {
                    val rootObj = scene.root(obj)
                    (obj.attachmentPoint != 0 && (selfAvatar == null || obj.parentId == 0L || obj.parentId == selfAvatar.localId)) ||
                        (
                            rootObj != null &&
                                rootObj.attachmentPoint != 0 &&
                                (selfAvatar == null || rootObj.parentId == 0L || rootObj.parentId == selfAvatar.localId)
                            )
                }
                if (isOwnAttachment) {
                    obj.fullId?.let { keepIds += it }
                }
            }
            if (includeSeatedLinkset && _isSeated.value) {
                val seatParent = selfAvatar?.parentId?.takeIf { it != 0L }?.let { scene.get(it) }
                if (seatParent != null) {
                    for (member in scene.linksetMembers(seatParent)) {
                        member.fullId?.let { keepIds += it }
                    }
                }
                val sitTargetId = _sitCamera.value?.targetId
                if (sitTargetId != null) {
                    keepIds += sitTargetId
                    scene.findByFullId(sitTargetId)?.let { targetObj ->
                        for (member in scene.linksetMembers(targetObj)) {
                            member.fullId?.let { keepIds += it }
                        }
                    }
                }
            }
            return keepIds
        }
    }

    /**
     * Prune unanswered script dialogs, runtime permission prompts, and experience permission
     * prompts originating from objects that did not travel with the avatar across a committed
     * simulator handoff, marking their active Notification Center records as expired.
     */
    fun pruneDepartedRegionScriptPrompts(survivingObjectIds: Set<UUID>) {
        with(session) {
            val prunedDialogs = ArrayList<ScriptDialog>()
            _dialogs.update { queue ->
                prunedDialogs.clear()
                if (queue.isEmpty()) return@update queue
                val retained = ArrayList<ScriptDialog>(queue.size)
                for (dialog in queue) {
                    if (dialog.isFromWornHud || dialog.objectId in survivingObjectIds) {
                        retained += dialog
                    } else {
                        prunedDialogs += dialog
                    }
                }
                retained
            }
            for (dialog in prunedDialogs) {
                resolveNotificationsByReference(
                    referenceId = scriptDialogRefId(dialog),
                    status = NotificationStatus.EXPIRED,
                    resolutionSummary = REGION_DEPARTURE_EXPIRY_SUMMARY,
                )
            }

            val prunedScriptPermissions = ArrayList<ScriptPermissionPrompt>()
            _scriptPermissions.update { queue ->
                prunedScriptPermissions.clear()
                if (queue.isEmpty()) return@update queue
                val retained = ArrayList<ScriptPermissionPrompt>(queue.size)
                for (prompt in queue) {
                    if (prompt.taskId in survivingObjectIds) {
                        retained += prompt
                    } else {
                        prunedScriptPermissions += prompt
                    }
                }
                retained
            }
            for (prompt in prunedScriptPermissions) {
                resolveNotificationsByReference(
                    referenceId = scriptPermissionRefId(prompt),
                    status = NotificationStatus.EXPIRED,
                    resolutionSummary = REGION_DEPARTURE_EXPIRY_SUMMARY,
                )
            }

            val prunedExperiencePermissions = ArrayList<ExperiencePermissionPrompt>()
            _experiencePermissions.update { queue ->
                prunedExperiencePermissions.clear()
                if (queue.isEmpty()) return@update queue
                val retained = ArrayList<ExperiencePermissionPrompt>(queue.size)
                for (prompt in queue) {
                    if (prompt.objectId != null && prompt.objectId in survivingObjectIds) {
                        retained += prompt
                    } else {
                        prunedExperiencePermissions += prompt
                    }
                }
                retained
            }
            for (prompt in prunedExperiencePermissions) {
                resolveNotificationsByReference(
                    referenceId = experiencePermissionRefId(prompt),
                    status = NotificationStatus.EXPIRED,
                    resolutionSummary = REGION_DEPARTURE_EXPIRY_SUMMARY,
                )
            }
        }
    }
}
