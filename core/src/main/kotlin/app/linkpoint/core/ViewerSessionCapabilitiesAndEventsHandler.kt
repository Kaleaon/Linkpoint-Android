package app.linkpoint.core

import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.parcel.ParcelPropertiesProtocol
import app.linkpoint.core.parcel.ParcelPropertiesRoute
import app.linkpoint.core.parcel.parseParcelPropertiesEvent
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

internal fun ViewerSession.startCaps(seed: String, preserveEnvironment: Boolean = false, reuseExistingCaps: Boolean = false) {
    val (myCapsGen, myVoiceEntryGen) = synchronized(capsJobLock) {
        val gen = capsGeneration.incrementAndGet()
        capsJob?.cancel()
        capsJob = null
        cancelRegionEntryParcelPropertiesFallback()
        val voiceGen = if (!reuseExistingCaps) {
            voiceRegionEntryJob?.cancel()
            voiceRegionEntryJob = null
            voiceRegionEntryGeneration.incrementAndGet()
        } else {
            voiceRegionEntryGeneration.get()
        }
        gen to voiceGen
    }
    eventQueueRecoveryPending.set(false)
    currentSeedCapability = seed
    if (!reuseExistingCaps) {
        lastEventQueueAck = null
    }
    if (!preserveEnvironment && !reuseExistingCaps) {
        seedCapabilityConsumed = false
        // A new region means a new environment: forget the old parcel, cancel
        // any in-flight fetch, and bump the generation so a late response from
        // the old region cannot overwrite the new one. The REGION slot resets
        // to the fallback; a fixed (LOCAL) environment is untouched — the
        // viewer's fixed sky sticks across region changes.
        regionEnvironmentJob?.cancel()
        regionEnvironmentJob = null
        environmentJob?.cancel()
        environmentJob = null
        environmentTracker.reset()
        environmentGeneration++
        regionEnvironment = RegionEnvironment.FALLBACK
        environmentBaseUrl = null
        if (appearanceBakeCoordinator.isRegionConfigured) {
            val _ = appearanceBakeCoordinator.onRegionChanging()
        }
        lastAppliedSelfCofVersion.set(Int.MIN_VALUE)
    }
    val initialCaps = if (reuseExistingCaps && _capabilities.value.isNotEmpty()) _capabilities.value else null
    if (initialCaps != null) {
        _capabilitiesSettled.value = true
    } else {
        _capabilitiesSettled.value = false
    }
    if (seed.isBlank() && initialCaps == null) {
        val _ = appearanceBakeCoordinator.configureRegion(null)
        requestOfflineMsgsUdpFallback()
        replayPendingGroupSessions()
        _capabilitiesSettled.value = true
        return
    }
    val capGridKey = capabilitySeparator.activeGridKey()
    val capGen = capabilitySeparator.activeGeneration()
    val wantedCaps = Caps.wantedFor(capabilitySeparator.activeProfile().platform)
    val launched = scope.launch {
        var goneRefreshes = 0
        var seedGoneProbes = 0
        var seedTransientFailures = 0
        var reusedCaps = initialCaps
        while (
            isActive &&
            capsGeneration.get() == myCapsGen &&
            _state.value != ConnectionState.DISCONNECTED &&
            _state.value != ConnectionState.LOGGING_OUT
        ) {
            if (reusedCaps == null) {
                val onlineFlow = networkMonitor?.isOnline
                if (onlineFlow != null && !onlineFlow.value) {
                    onlineFlow.first { it }
                    if (!isActive || capsGeneration.get() != myCapsGen || currentSeedCapability != seed ||
                        _state.value == ConnectionState.DISCONNECTED || _state.value == ConnectionState.LOGGING_OUT
                    ) {
                        return@launch
                    }
                    seedTransientFailures = 0
                }
            }
            try {
                val wasReused = reusedCaps != null
                val seedResult = if (reusedCaps != null) {
                    Caps.SeedResult(reusedCaps, null)
                } else {
                    Caps.fetchWithFeatures(http, seed, wantedCaps, endpointPolicy = endpointPolicy).also {
                        if (currentSeedCapability == seed) {
                            seedCapabilityConsumed = true
                        }
                        seedGoneProbes = 0
                        seedTransientFailures = 0
                    }
                }
                if (!isActive || capsGeneration.get() != myCapsGen || currentSeedCapability != seed) {
                    return@launch
                }
                val caps = seedResult.caps
                reusedCaps = null
                if (!wasReused) {
                    val updatedProfile = capabilitySeparator.updateActiveCapabilities(
                        expectedGridKey = capGridKey,
                        expectedGeneration = capGen,
                        seedCapabilityUrl = seed,
                        capabilities = caps,
                        simulatorFeatures = seedResult.simulatorFeatures,
                        loginRaw = login?.raw,
                    ) ?: return@launch
                    publishActiveCapabilities(updatedProfile, seedResult.simulatorFeatures)
                    if (seedResult.droppedCleartextCount > 0) {
                        val detail =
                            "Blocked cleartext capability URL(s) for ${seedResult.droppedCleartextCaps.joinToString(", ").ifEmpty { "${seedResult.droppedCleartextCount} cap(s)" }}: this grid is not enabled for cleartext http:// caps. Enable cleartext for this grid in its grid settings if it is an OpenSim grid that requires it."
                        errorRecoveryManager?.logTelemetry("caps", "CAPS_CLEARTEXT_DROPPED", detail)
                        _notices.tryEmit(
                            ViewerNotice.Error(
                                text = detail,
                                typedReason = SessionNoticeReason.CapabilitiesUnreachable(detail),
                            ),
                        )
                    }
                    if (goneRefreshes == 0) {
                        replayPendingGroupSessions()
                    }
                    _capabilitiesSettled.value = true
                    if (caps.containsKey("ObjectMedia")) {
                        scene.markAllMediaDirty()
                        checkObjectMedia()
                    }
                    launch { fetchPendingGestureAssets() }
                    // Voice gate (U-10): SimulatorFeatures are fetched per region
                    // entry; entering a region leaves the old region's voice. Skip on
                    // EventQueue 404 cap-refresh retries so a retry cannot race with
                    // teardown(preserveVoiceIntent = true) and consume rejoin intent.
                    if (goneRefreshes == 0) {
                        launchVoiceRegionEntry(
                            expectedVoiceEntryGen = myVoiceEntryGen,
                            seed = seed,
                            prefetchedFeatures = seedResult.simulatorFeatures,
                            featuresCapUrl = caps["SimulatorFeatures"],
                        )
                    }
                    launch { fetchOfflineMsgs(caps) }
                    if (_serverDmSyncEnabled.value) {
                        launchServerDmHistoryHydration(caps)
                    }
                    launch(Dispatchers.IO) {
                        try {
                            favoritesFolderId()?.let { ensureInventoryFolderLoaded(it) }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Throwable) {
                            // Non-fatal: Favorites folder remains loadable on demand from Places.
                        }
                    }
                    caps["ExtEnvironment"]?.let { url ->
                        environmentBaseUrl = url
                        if (!preserveEnvironment || regionEnvironment === RegionEnvironment.FALLBACK) {
                            requestEnvironment(null)
                        }
                    }
                }
                val eq = caps["EventQueueGet"] ?: return@launch
                if (lastEventQueueUrl != eq) {
                    lastEventQueueUrl = eq
                    lastEventQueueAck = null
                    eventQueueTelemetry.reset()
                }
                eventQueueStartedAt = monotonicClock()
                val eventQueue = EventQueue(
                    http = eventQueueHttp,
                    url = eq,
                    isOnline = networkMonitor?.isOnline,
                    baseBackoffMs = eventQueueBaseBackoffMs,
                    initialAck = lastEventQueueAck,
                    clock = monotonicClock,
                    minHeldPollMs = eventQueueMinHeldPollMs,
                )
                activeEventQueue = eventQueue
                if (_parcel.value == null) {
                    scheduleRegionEntryParcelPropertiesFallback(expectedCapsGen = myCapsGen)
                }
                val exit = try {
                    eventQueue.run(
                        this,
                        ::onEvent,
                        onError = { err ->
                            // MAX_FAILURES is recovered below (restart, then caps-expired
                            // escalation); surfacing it here filed a bug report per cycle
                            // even when recovery then worked (issue #32 repeat, 2026-12-11).
                            if (!err.contains("HTTP 404") && !err.contains("HTTP 410") && !err.contains("keeps failing")) {
                                _notices.tryEmit(
                                    ViewerNotice.Error(
                                        text = err,
                                        typedReason = SessionNoticeReason.EventQueueError(err),
                                    ),
                                )
                            }
                        },
                        onPollSuccess = {
                            lastEventQueueOkAt = monotonicClock()
                            eventQueueRecoveryAttempts = 0
                            lastEventQueueError = ""
                            eventQueuePollCount.incrementAndGet()
                        },
                        onTransientFailure = { failures, message ->
                            lastEventQueueError = message.orEmpty()
                            // Log every transient failure (issue #32): gating at 1/%5 hid the
                            // real count because each watchdog restart resets failures to 0,
                            // so telemetry always read failures=1. recoveries= carries the
                            // watchdog restart count across those resets.
                            errorRecoveryManager?.logTelemetry(
                                "caps",
                                "EVENT_QUEUE_FAILURE",
                                "failures=$failures recoveries=$eventQueueRecoveryAttempts " +
                                    "error=$message seedConsumed=$seedCapabilityConsumed " +
                                    "eqOkAgeMs=${if (lastEventQueueOkAt == 0L) -1 else monotonicClock() - lastEventQueueOkAt}",
                            )
                        },
                        onAck = { ackId ->
                            lastEventQueueAck = ackId
                        },
                        onStatus = { status ->
                            lastEventQueueStatus = status
                        },
                        onEventError = { messageName, err ->
                            errorRecoveryManager?.logTelemetry(
                                "caps",
                                "EVENT_QUEUE_DISPATCH_ERROR",
                                "message=$messageName error=${err.message ?: err::class.simpleName}",
                            )
                        },
                        onPollElapsed = { elapsedMs, status ->
                            if (status in 200..299) {
                                eventQueueTelemetry.recordPollElapsed(elapsedMs)
                            }
                        },
                        onIdleTimeout = { _, _ ->
                            eventQueueTelemetry.recordIdleTimeout()
                        },
                        onErrorPoll = { _, _ ->
                            eventQueueTelemetry.recordErrorPoll()
                        },
                    )
                } finally {
                    if (activeEventQueue === eventQueue) {
                        activeEventQueue = null
                    }
                }
                when (exit) {
                    EventQueueExit.GONE_404 -> {
                        if (!isActive || capsGeneration.get() != myCapsGen || currentSeedCapability != seed) {
                            return@launch
                        }
                        goneRefreshes++
                        if (goneRefreshes >= MAX_CAP_REFRESHES || seed.isBlank()) {
                            _capabilities.value = emptyMap()
                            environmentBaseUrl = null
                            teardown(preserveVoiceIntent = true)
                            _notices.tryEmit(
                                ViewerNotice.Disconnected(
                                    reason = "The region's event queue expired (HTTP 404)",
                                    typedReason = DisconnectReason.EventQueueExpired,
                                ),
                            )
                            return@launch
                        }
                        if (eventQueueBaseBackoffMs > 0L) delay(eventQueueBaseBackoffMs * goneRefreshes)
                        continue
                    }

                    EventQueueExit.MAX_FAILURES -> {
                        if (!isActive || capsGeneration.get() != myCapsGen || currentSeedCapability != seed) {
                            return@launch
                        }
                        eventQueueRecoveryAttempts++
                        errorRecoveryManager?.logTelemetry(
                            "caps",
                            "EVENT_QUEUE_RECOVERY",
                            "attempt=$eventQueueRecoveryAttempts seedConsumed=$seedCapabilityConsumed " +
                                "eqOkAgeMs=${if (lastEventQueueOkAt == 0L) -1 else monotonicClock() - lastEventQueueOkAt}",
                        )
                        if (eventQueueRecoveryAttempts >= 2 && seedCapabilityConsumed &&
                            _capabilities.value.containsKey("EventQueueGet")
                        ) {
                            // Restarting the same consumed-seed queue URL already failed
                            // a full 15-failure cycle; a second cycle means the cap set
                            // is dead server-side (persistent HTTP 500, issue #32).
                            // Escalate like caps-gone: disconnect so auto-relogin
                            // acquires a fresh seed instead of looping forever.
                            _capabilities.value = emptyMap()
                            environmentBaseUrl = null
                            teardown(preserveVoiceIntent = true)
                            _notices.tryEmit(
                                ViewerNotice.Disconnected(
                                    reason = "The region's capabilities expired and could not be restored",
                                    typedReason = DisconnectReason.CapabilitiesExpired,
                                ),
                            )
                            return@launch
                        }
                        eventQueueRecoveryPending.set(true)
                        val restartQueue: suspend () -> Unit = {
                            try {
                                if (
                                    capsGeneration.get() == myCapsGen &&
                                    currentSeedCapability == seed &&
                                    _state.value != ConnectionState.DISCONNECTED &&
                                    _state.value != ConnectionState.LOGGING_OUT
                                ) {
                                    if (seedCapabilityConsumed) {
                                        if (_capabilities.value.containsKey("EventQueueGet")) {
                                            startCaps(seed, preserveEnvironment = true, reuseExistingCaps = true)
                                        } else {
                                            // Seed was already consumed and EventQueueGet cap is missing;
                                            // never re-POST a consumed single-use seed. Disconnect cleanly
                                            // so auto-relogin acquires a fresh seed.
                                            _capabilities.value = emptyMap()
                                            environmentBaseUrl = null
                                            teardown(preserveVoiceIntent = true)
                                            _notices.tryEmit(
                                                ViewerNotice.Disconnected(
                                                    reason = "The region's capabilities expired and could not be restored",
                                                    typedReason = DisconnectReason.CapabilitiesExpired,
                                                ),
                                            )
                                        }
                                    } else {
                                        try {
                                            val fetchedResult = Caps.fetchWithFeatures(http, seed, wantedCaps, endpointPolicy = endpointPolicy).also {
                                                if (currentSeedCapability == seed) {
                                                    seedCapabilityConsumed = true
                                                }
                                            }
                                            if (capsGeneration.get() == myCapsGen && currentSeedCapability == seed) {
                                                val updated = capabilitySeparator.updateActiveCapabilities(
                                                    expectedGridKey = capGridKey,
                                                    expectedGeneration = capGen,
                                                    seedCapabilityUrl = seed,
                                                    capabilities = fetchedResult.caps,
                                                    simulatorFeatures = fetchedResult.simulatorFeatures,
                                                    loginRaw = login?.raw,
                                                )
                                                if (updated != null) {
                                                    publishActiveCapabilities(updated, fetchedResult.simulatorFeatures)
                                                    if (fetchedResult.droppedCleartextCount > 0) {
                                                        val detail =
                                                            "Blocked cleartext capability URL(s) for ${fetchedResult.droppedCleartextCaps.joinToString(", ").ifEmpty { "${fetchedResult.droppedCleartextCount} cap(s)" }}: this grid is not enabled for cleartext http:// caps. Enable cleartext for this grid in its grid settings if it is an OpenSim grid that requires it."
                                                        errorRecoveryManager?.logTelemetry("caps", "CAPS_CLEARTEXT_DROPPED", detail)
                                                        _notices.tryEmit(
                                                            ViewerNotice.Error(
                                                                text = detail,
                                                                typedReason = SessionNoticeReason.CapabilitiesUnreachable(detail),
                                                            ),
                                                        )
                                                    }
                                                    startCaps(seed, preserveEnvironment = true, reuseExistingCaps = true)
                                                }
                                            }
                                        } catch (_: CapabilityGoneException) {
                                            if (capsGeneration.get() == myCapsGen && currentSeedCapability == seed) {
                                                // Hand back to the caps supervisor below: it
                                                // probes the unconsumed seed, then disconnects for re-login.
                                                startCaps(seed, preserveEnvironment = true)
                                            }
                                        }
                                    }
                                }
                            } finally {
                                eventQueueRecoveryPending.set(false)
                            }
                        }
                        if (errorRecoveryManager != null) {
                            errorRecoveryManager.enqueueRetryAsync(
                                category = "caps",
                                code = "EVENT_QUEUE_RECOVERY",
                                description = "Restart region event queue",
                                reportErrorOnFailure = false,
                                action = restartQueue,
                            )
                        } else {
                            scope.launch {
                                if (eventQueueBaseBackoffMs > 0L) delay(eventQueueBaseBackoffMs)
                                restartQueue()
                            }
                        }
                        return@launch
                    }

                    EventQueueExit.CANCELLED -> return@launch
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CapabilityGoneException) {
                if (!isActive || capsGeneration.get() != myCapsGen || currentSeedCapability != seed) return@launch
                requestOfflineMsgsUdpFallback()
                if (_state.value == ConnectionState.DISCONNECTED || _state.value == ConnectionState.LOGGING_OUT) return@launch
                _capabilities.value = emptyMap()
                environmentBaseUrl = null
                if (seedCapabilityConsumed) {
                    // A previously consumed single-use seed returned 404/410 (e.g. Second Life
                    // Agni): the simulator evicted this session's capabilities or the one-time
                    // seed cannot be re-POSTed. Never re-probe a consumed seed; disconnect
                    // cleanly so auto-relogin acquires a fresh seed.
                    errorRecoveryManager?.logTelemetry(
                        "caps",
                        "CAPS_FETCH_GONE",
                        "Region capabilities expired (${e.message}); disconnecting for re-login",
                    )
                    if (errorRecoveryManager != null || goneRefreshes == 0) {
                        teardown(preserveVoiceIntent = true)
                        _notices.tryEmit(
                            ViewerNotice.Disconnected(
                                reason = "The region's capabilities expired and could not be restored",
                                typedReason = DisconnectReason.CapabilitiesExpired,
                            ),
                        )
                    } else {
                        _notices.tryEmit(
                            ViewerNotice.Error(
                                text = "The event queue is gone (HTTP 404)",
                                typedReason = SessionNoticeReason.EventQueueGone,
                            ),
                        )
                    }
                    return@launch
                }
                // The unconsumed seed capability itself is gone (404/410): the whole cap set
                // for this sim session was deleted or is not ready yet server-side — region
                // restart, agent re-established elsewhere, or a duplicate login. The UDP
                // circuit can stay up while every HTTP cap is dead, which left
                // the viewer CONNECTED but cap-less (no event queue, inventory,
                // or environment) with only a bug report to show for it. Drop the
                // stale caps, re-probe the seed with backoff in case the sim
                // re-creates them (restart finishing), and if it stays gone,
                // disconnect so auto-relogin can fetch a fresh seed.
                seedGoneProbes++
                errorRecoveryManager?.logTelemetry(
                    "caps",
                    "CAPS_FETCH_GONE",
                    "Seed capability is gone (probe $seedGoneProbes/$MAX_SEED_GONE_PROBES)",
                )
                if (seedGoneProbes > MAX_SEED_GONE_PROBES) {
                    teardown(preserveVoiceIntent = true)
                    _notices.tryEmit(
                        ViewerNotice.Disconnected(
                            reason = "The region's capabilities expired and could not be restored",
                            typedReason = DisconnectReason.CapabilitiesExpired,
                        ),
                    )
                    return@launch
                }
                if (seedGoneProbes == 1) {
                    _notices.tryEmit(
                        ViewerNotice.Error(
                            text = "The region's capabilities expired; trying to restore them…",
                            typedReason = SessionNoticeReason.CapabilitiesExpiredRestoring,
                            transientRecovery = true,
                        ),
                    )
                }
                if (eventQueueBaseBackoffMs > 0L) {
                    delay(eventQueueBaseBackoffMs * (1L shl (seedGoneProbes - 1)))
                }
                continue
            } catch (e: Exception) {
                if (!isActive || capsGeneration.get() != myCapsGen || currentSeedCapability != seed ||
                    _state.value == ConnectionState.DISCONNECTED || _state.value == ConnectionState.LOGGING_OUT
                ) {
                    return@launch
                }
                requestOfflineMsgsUdpFallback()
                if (ErrorRecoveryManager.isNonRetryable(e)) {
                    _capabilities.value = emptyMap()
                    environmentBaseUrl = null
                    _capabilitiesSettled.value = true
                    errorRecoveryManager?.logTelemetry(
                        "caps",
                        "CAPS_FETCH_GONE",
                        "Seed capability unavailable: ${e.message}",
                    )
                    teardown(preserveVoiceIntent = true)
                    _notices.tryEmit(
                        ViewerNotice.Disconnected(
                            reason = "Could not reach the region's capabilities: ${e.message}",
                            typedReason = DisconnectReason.CapabilitiesUnreachable(e.message),
                        ),
                    )
                    return@launch
                }
                val onlineFlow = networkMonitor?.isOnline
                if (onlineFlow != null && !onlineFlow.value) {
                    errorRecoveryManager?.logTelemetry(
                        "caps",
                        "CAPS_FETCH_OFFLINE",
                        "Pausing seed capability retry while offline: ${e.message}",
                    )
                    onlineFlow.first { it }
                    if (!isActive || capsGeneration.get() != myCapsGen || currentSeedCapability != seed ||
                        _state.value == ConnectionState.DISCONNECTED || _state.value == ConnectionState.LOGGING_OUT
                    ) {
                        return@launch
                    }
                    seedTransientFailures = 0
                    continue
                }
                if (!seedCapabilityConsumed) {
                    seedTransientFailures++
                    val shift = (seedTransientFailures - 1).coerceIn(0, 5)
                    val backoffMs = if (eventQueueBaseBackoffMs > 0L) {
                        minOf(eventQueueBaseBackoffMs * (1L shl shift), SEED_FETCH_MAX_BACKOFF_MS)
                    } else {
                        0L
                    }
                    if (seedTransientFailures == 1 && errorRecoveryManager == null) {
                        _notices.tryEmit(
                            ViewerNotice.Error(
                                text = "Could not reach the region's capabilities: ${e.message}",
                                typedReason = SessionNoticeReason.CapabilitiesUnreachable(e.message),
                            ),
                        )
                    }
                    if (seedTransientFailures == 1 || seedTransientFailures % 5 == 0) {
                        errorRecoveryManager?.logTelemetry(
                            "caps",
                            "CAPS_FETCH_RETRY",
                            "Seed capability fetch failed (attempt $seedTransientFailures/$MAX_SEED_TRANSIENT_RETRIES, backoff=${backoffMs}ms): ${e.message}",
                        )
                    }
                    if (seedTransientFailures >= MAX_SEED_TRANSIENT_RETRIES) {
                        errorRecoveryManager?.logTelemetry(
                            "caps",
                            "CAPS_FETCH_EXHAUSTED",
                            "Seed capability fetch failed after $seedTransientFailures attempts: ${e.message}",
                        )
                        val _ = appearanceBakeCoordinator.configureRegion(null)
                        _capabilitiesSettled.value = true
                        _notices.tryEmit(
                            ViewerNotice.Error(
                                text = "Could not reach the region's capabilities: ${e.message}",
                                typedReason = SessionNoticeReason.CapabilitiesUnreachable(e.message),
                            ),
                        )
                        return@launch
                    }
                    if (backoffMs > 0L) {
                        delay(backoffMs)
                    }
                    continue
                }
                // Seed was already consumed: never re-POST it; reuse existing EventQueueGet if present.
                val existing = _capabilities.value
                if (existing.containsKey("EventQueueGet")) {
                    reusedCaps = existing
                    if (eventQueueBaseBackoffMs > 0L) delay(eventQueueBaseBackoffMs)
                    continue
                }
                _capabilitiesSettled.value = true
                _notices.tryEmit(
                    ViewerNotice.Error(
                        text = "Could not reach the region's capabilities: ${e.message}",
                        typedReason = SessionNoticeReason.CapabilitiesUnreachable(e.message),
                    ),
                )
                return@launch
            }
        }
    }
    synchronized(capsJobLock) {
        if (capsGeneration.get() == myCapsGen) {
            capsJob = launched
        } else {
            launched.cancel()
        }
    }
}

private fun ViewerSession.parseSimIp(raw: Any?): String? = run {
    when (raw) {
        is ByteArray -> raw.takeIf { it.size == 4 }?.joinToString(".") { (it.toInt() and 0xFF).toString() }

        is String -> raw.trim().takeIf { it.isNotEmpty() }

        is Number -> {
            val v = raw.toInt()
            if (v == 0) {
                null
            } else {
                "${v and 0xFF}.${(v ushr 8) and 0xFF}.${(v ushr 16) and 0xFF}.${(v ushr 24) and 0xFF}"
            }
        }

        else -> null
    }
}

private fun ViewerSession.parsePort(raw: Any?): Int? = run {
    when (raw) {
        is Number -> raw.toInt().takeIf { it in 1..65535 }
        is String -> raw.trim().toIntOrNull()?.takeIf { it in 1..65535 }
        else -> null
    }
}

private fun ViewerSession.parseCircuitCode(raw: Any?): Int? = run {
    when (raw) {
        is Number -> raw.toInt()
        is String -> raw.trim().toIntOrNull()
        else -> null
    }
}

internal suspend fun ViewerSession.onEvent(e: SimEvent) {
    when (e.message) {
        "TeleportFinish" -> {
            val info = (e.body["Info"] as? List<*>)?.firstOrNull() as? Map<*, *> ?: (e.body["Info"] as? Map<*, *>)
            if (info == null) {
                errorRecoveryManager?.logTelemetry(
                    "teleport",
                    "TELEPORT_FINISH_INVALID",
                    "Missing Info block in TeleportFinish event (keys=${e.body.keys})",
                )
                return
            }
            val ip = parseSimIp(info["SimIP"])
            if (ip == null) {
                errorRecoveryManager?.logTelemetry(
                    "teleport",
                    "TELEPORT_FINISH_INVALID",
                    "Invalid SimIP in TeleportFinish (type=${info["SimIP"]?.let { it::class.simpleName } ?: "null"})",
                )
                return
            }
            val port = parsePort(info["SimPort"])
            if (port == null) {
                errorRecoveryManager?.logTelemetry(
                    "teleport",
                    "TELEPORT_FINISH_INVALID",
                    "Invalid SimPort in TeleportFinish (type=${info["SimPort"]?.let { it::class.simpleName } ?: "null"})",
                )
                return
            }
            val seed = info["SeedCapability"]?.toString() ?: ""
            val code = parseCircuitCode(info["CircuitCode"]) ?: login?.circuitCode ?: currentCircuitCode
            val regionSizeX = parseRegionSize(info["RegionSizeX"] ?: e.body["RegionSizeX"])
            val regionSizeY = parseRegionSize(info["RegionSizeY"] ?: e.body["RegionSizeY"])
            handleTeleportFinish(
                ip = ip,
                port = port,
                seed = seed,
                code = code,
                transport = RegionHandoffTransport.EVENT_QUEUE,
                regionSizeX = regionSizeX,
                regionSizeY = regionSizeY,
            )
        }

        "TeleportFailed" -> {
            val info = (e.body["Info"] as? List<*>)?.firstOrNull() as? Map<*, *> ?: (e.body["Info"] as? Map<*, *>)
            val alert = (e.body["AlertInfo"] as? List<*>)?.firstOrNull() as? Map<*, *> ?: (e.body["AlertInfo"] as? Map<*, *>)
            val reason = listOfNotNull(info?.get("Reason"), alert?.get("Message"), e.body["Reason"])
                .asSequence()
                .map { it.toString().trim() }
                .firstOrNull { it.isNotEmpty() }
                ?: "Teleport failed"
            onTeleportFailed(reason)
        }

        "AgentGroupDataUpdate" -> {
            val newGroupData = e.body["NewGroupData"].asLlsdList().orEmpty()
            val list = e.body["GroupData"].asLlsdList().orEmpty().mapIndexedNotNull { idx, g ->
                val m = g.asLlsdMap() ?: return@mapIndexedNotNull null
                val gid = m["GroupID"] as? UUID ?: return@mapIndexedNotNull null
                if (gid == UUID(0, 0)) return@mapIndexedNotNull null
                val contribution = (m["Contribution"] as? Number)?.toInt() ?: 0
                val newEntry = newGroupData.getOrNull(idx).asLlsdMap()
                val listInProfile = (newEntry?.get("ListInProfile") as? Boolean)
                    ?: (m["ListInProfile"] as? Boolean)
                    ?: true
                GroupInfo(
                    id = gid,
                    name = m["GroupName"]?.toString() ?: "",
                    acceptNotices = m["AcceptNotices"] == true,
                    powers = parseGroupPowers(m["GroupPowers"]),
                    contribution = contribution,
                    listInProfile = listInProfile,
                )
            }
            if (list.isNotEmpty()) applyAgentGroupList(list)
        }

        "ChatterBoxInvitation" -> {
            val gid = e.body["session_id"] as? UUID ?: return
            val sessionName = (e.body["session_name"] as? String)?.takeIf { it.isNotBlank() }
            val imParams = e.body["instantmessage"].asLlsdMap()?.get("message_params").asLlsdMap()
            val senderName = (imParams?.get("from_name") ?: e.body["from_name"])?.toString().orEmpty().ifBlank { "—" }
            val senderId = (imParams?.get("from_id") as? UUID)?.takeIf { it != UUID(0, 0) }
            val msgText = (imParams?.get("message") ?: e.body["message"])?.toString().orEmpty().trim()
            val voiceChannelInfo = app.linkpoint.core.voice.VoiceChannelInfo.parse(e.body["voice_channel_info"])
            val senderMuted = !MuteListCodec.isLinden(senderName) && isMuted(senderId, senderName, MuteFlags.TEXT_CHAT)
            val sessionMuted = isMuted(gid, propertyFlag = MuteFlags.TEXT_CHAT)
            val fromGroup = imParams?.get("from_group") == true
            val isKnownConference = gid in _conferenceSessions.value
            val isFormalGroup = !isKnownConference && (fromGroup || _groups.value.any { it.id == gid } || gid in _activeGroupSessions.value)
            val isSelf = senderId != null && senderId == agentIdBacking
            val resolvedGroupName = if (isFormalGroup) RlvaImGate.resolveGroupName(this, gid, sessionName) else null
            val rlvaImAllowed = isSelf || RlvaImGate.canReceiveGroupOrConferenceIm(
                rlva = rlva,
                sessionId = gid,
                senderId = senderId,
                senderName = senderName,
                isGroup = isFormalGroup,
                groupName = resolvedGroupName,
            )
            if (isFormalGroup) {
                sessionName?.let { applyGroupNames(mapOf(gid to it)) }
                if (!senderMuted && !sessionMuted && rlvaImAllowed) {
                    if (gid in _activeGroupSessions.value) {
                        val capUrl = _capabilities.value["ChatSessionRequest"]?.takeIf { it.isNotBlank() }
                        startedGroupSessions[gid] = if (capUrl != null) {
                            GroupSessionTransport.CHAT_SESSION_REQUEST_READY
                        } else {
                            GroupSessionTransport.UDP_FALLBACK
                        }
                        markGroupSessionReady(gid)
                        capUrl?.let { url ->
                            scope.launch { postChatSessionRequest(url, "accept invitation", gid) }
                        }
                    }
                    if (msgText.isNotEmpty()) {
                        appendGroupChatEntry(gid, senderId, senderName, msgText, outgoing = senderId == agentId)
                    }
                }
            } else if (!senderMuted && !sessionMuted && rlvaImAllowed) {
                handleIncomingConferenceInvitation(
                    confSessionId = gid,
                    senderId = senderId,
                    senderName = senderName,
                    sessionName = sessionName,
                    messageText = msgText,
                )
            }
            val sessionInfo = e.body["session_info"].asLlsdMap()
            val voiceCreds = (
                e.body["voice_credentials"].asLlsdMap()
                    ?: e.body["voice_info"].asLlsdMap()
                    ?: sessionInfo?.get("voice_credentials").asLlsdMap()
                    ?: sessionInfo?.get("voice_info").asLlsdMap()
                )
            val channelUri = voiceChannelInfo?.channel
                ?: (voiceCreds?.get("channel_uri") ?: e.body["channel_uri"])?.toString().orEmpty().trim()
            val channelCredentials = voiceChannelInfo?.credentials
                ?: (voiceCreds?.get("channel_credentials") ?: e.body["channel_credentials"])?.toString().orEmpty()
            val voiceFlagged = voiceChannelInfo != null ||
                (sessionInfo?.get("voice_enabled") == true) ||
                (e.body["voice_enabled"] == true) ||
                (e.body["voice_call"] == true) ||
                channelUri.isNotEmpty()
            val voiceSenderMuted = !MuteListCodec.isLinden(senderName) && isMuted(senderId, senderName, MuteFlags.VOICE_CHAT)
            val voiceGroupMuted = isMuted(gid, propertyFlag = MuteFlags.VOICE_CHAT)
            if (voiceFlagged && senderId != agentId && !voiceSenderMuted && !voiceGroupMuted) {
                val isGroupCall = _groups.value.any { it.id == gid } || (imParams?.get("from_group") == true)
                val voiceGroupName = if (isGroupCall) RlvaImGate.resolveGroupName(this, gid, sessionName) else null
                if (
                    RlvaImGate.canReceiveVoiceCallInvite(
                        rlva = rlva,
                        sessionId = gid,
                        callerId = senderId,
                        callerName = senderName,
                        isGroupCall = isGroupCall,
                        groupName = voiceGroupName,
                    )
                ) {
                    val callLabel = sessionName ?: resolveGroupNameOrNull(gid) ?: senderName
                    voice.onIncomingCallInvite(
                        app.linkpoint.core.voice.IncomingVoiceCall(
                            callId = gid.toString(),
                            sessionId = gid,
                            callerId = senderId,
                            callerName = senderName,
                            sessionName = callLabel,
                            channelUri = channelUri,
                            channelCredentials = channelCredentials,
                            isGroupCall = isGroupCall,
                            receivedAtMs = clock(),
                        ),
                    )
                }
            }
        }

        "ChatterBoxSessionStartReply" -> {
            val sid = e.body["session_id"] as? UUID
            val replyName = (e.body["session_name"] as? String)?.takeIf { it.isNotBlank() }
            if (sid != null) {
                if (sid in _conferenceSessions.value) {
                    if (replyName != null) {
                        _conferenceSessions.update { cur ->
                            val existing = cur[sid] ?: return@update cur
                            cur + (sid to existing.copy(title = replyName))
                        }
                    }
                } else {
                    startedGroupSessions[sid] = GroupSessionTransport.CHAT_SESSION_REQUEST_READY
                    markGroupSessionReady(sid)
                }
            }
            val voiceChannelInfo = app.linkpoint.core.voice.VoiceChannelInfo.parse(e.body["voice_channel_info"])
            val pending = pendingOutgoingVoiceCall
            if (voiceChannelInfo != null && sid != null && pending != null && pending.sessionId == sid) {
                pendingOutgoingVoiceCall = null
                val replyLabel = replyName ?: pending.label
                scope.launch {
                    val _ = joinMultiagentCallResult(
                        app.linkpoint.core.voice.ActiveVoiceCall(
                            sessionId = sid,
                            label = replyLabel,
                            channelInfo = voiceChannelInfo,
                            isGroupCall = pending.isGroupCall,
                        ),
                    )
                }
            }
        }

        "ChatterBoxSessionEventReply" -> {
            (e.body["session_id"] as? UUID)?.let { sid ->
                if (sid !in _conferenceSessions.value) {
                    startedGroupSessions[sid] = GroupSessionTransport.CHAT_SESSION_REQUEST_READY
                    markGroupSessionReady(sid)
                }
            }
        }

        "ChatterBoxSessionAgentListUpdates" -> {
            handleChatterBoxAgentListUpdates(e.body)
        }

        "ChatterBoxForceClose" -> {
            handleChatterBoxForceClose(e.body)
        }

        "DisplayNameUpdate" -> {
            val updated = displayNameCache.onDisplayNameUpdate(e.body)
            if (updated == null) {
                avatarNamesDirty.set(false)
                _avatarNames.value = displayNameCache.snapshot()
            }
        }

        "SetDisplayNameReply" -> {
            val res = DisplayNameCache.parseSetDisplayNameReply(e.body, clock())
            if (res is SetDisplayNameResult.Accepted) {
                displayNameCache.putConfirmed(res.avatarName)
            }
            setDisplayNameWait?.complete(res)
        }

        "ParcelProperties" -> {
            val parsed = parseParcelPropertiesEvent(e.body, ::parseLlsdVec3, ::parcelMediaOf) ?: return
            val pendingIntent = parcelPropertiesState.consumeIntent(parsed.sequenceId)
            val route = ParcelPropertiesProtocol.route(
                sequenceId = parsed.sequenceId,
                requestResult = parsed.requestResult,
                pendingIntent = pendingIntent,
            )
            val info = parsed.info
            when (route) {
                ParcelPropertiesRoute.IGNORE -> return

                ParcelPropertiesRoute.RESTRICTED_OVERLAY_ONLY -> {
                    val banKind = ParcelPropertiesProtocol.classifyOverlayBanKind(
                        sequenceId = parsed.sequenceId,
                        info = info,
                        selfId = selfId,
                    )
                    val fallbackPosition = if (parsed.sequenceId != null && ParcelPropertiesProtocol.isCollisionSequenceId(parsed.sequenceId)) {
                        _agentPosition.value
                    } else {
                        null
                    }
                    val nextOverlayVersion = parcelOverlayState.updateRestrictedParcel(
                        localId = info.localId,
                        banLineKind = banKind,
                        bitmap = parsed.bitmap,
                        aabbMin = parsed.aabbMin,
                        aabbMax = parsed.aabbMax,
                        fallbackPosition = fallbackPosition,
                    )
                    if (nextOverlayVersion != _parcelOverlayVersion.value) {
                        _parcelOverlaySnapshot.value = parcelOverlayState.snapshot()
                        _parcelOverlayVersion.value = nextOverlayVersion
                    }
                }

                ParcelPropertiesRoute.INSPECTED_PARCEL -> {
                    parcelPropertiesState.updateInspectedParcel(info)
                }

                ParcelPropertiesRoute.ACTIVE_PARCEL -> {
                    val prev = _parcel.value
                    val sameParcel = prev != null && prev.localId == info.localId
                    if (prev != null && !sameParcel) {
                        _parcelObjectOwners.value = emptyList()
                        clearParcelObjectHighlightImpl()
                    }
                    _parcel.value = info.copy(dwell = if (sameParcel) prev.dwell else null)
                    cancelRegionEntryParcelPropertiesFallback()
                    _parcelPropertiesRevision.update { it + 1L }
                    val banKind = ParcelPropertiesProtocol.classifyOverlayBanKind(
                        sequenceId = parsed.sequenceId,
                        info = info,
                        selfId = selfId,
                    )
                    val nextOverlayVersion = parcelOverlayState.updateRestrictedParcel(
                        localId = info.localId,
                        banLineKind = banKind,
                        bitmap = parsed.bitmap,
                        aabbMin = parsed.aabbMin,
                        aabbMax = parsed.aabbMax,
                        fallbackPosition = _agentPosition.value,
                    )
                    if (nextOverlayVersion != _parcelOverlayVersion.value) {
                        _parcelOverlaySnapshot.value = parcelOverlayState.snapshot()
                        _parcelOverlayVersion.value = nextOverlayVersion
                    }
                    _parcelAllowsFly.value = (info.parcelFlags and ParcelFlags.ALLOW_FLY) != 0L
                    recomputeParcelAllowsDamageInternal()
                    val parcelAllowsScripts = (info.parcelFlags and ParcelFlags.ALLOW_OTHER_SCRIPTS) != 0L ||
                        (selfId != null && info.ownerId == selfId)
                    lslBridge.onParcelScriptsChanged(parcelAllowsScripts)
                    val old = _parcelMedia.value
                    _parcelMedia.value = info.media
                    val oldMediaId = old?.mediaId
                    if (oldMediaId != null && (oldMediaId != info.media?.mediaId || old.url != info.media.url)) {
                        requestParcelVideoEvictionImpl(oldMediaId)
                    }
                    if (info.media == null || old?.url != info.media.url) _mediaPlayback.value = MediaPlayback()
                    // A new parcel (or a new environment version on this one)
                    // means a new environment — the viewer's parcel-change
                    // re-request (design §6, W-4).
                    if (info.localId >= 0) {
                        val isPublicParcel = info.ownerId == null || info.ownerId == Messages.NULL_UUID
                        if (!isPublicParcel) {
                            requestParcelDwell()
                        }
                        requestEnvironment(info.localId, parsed.envVersion)
                        scope.launch {
                            try {
                                voice.refreshParcelVoice()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                // Best-effort: parcel voice refresh must not crash the event queue.
                            }
                        }
                    }
                }
            }
        }

        "EnableSimulator" -> {
            for (info in e.body["SimulatorInfo"].asLlsdList().orEmpty()) {
                val m = info.asLlsdMap() ?: continue
                val ip = parseSimulatorIp(m["IP"]) ?: continue
                val port = (m["Port"] as? Number)?.toInt() ?: continue
                val code = (m["CircuitCode"] as? Number)?.toInt() ?: login!!.circuitCode
                val handle = parseRegionHandle(m["Handle"])
                val regionSizeX = parseRegionSize(m["RegionSizeX"])
                val regionSizeY = parseRegionSize(m["RegionSizeY"])
                if (_state.value != ConnectionState.DISCONNECTED) {
                    enableChild(ip, port, code, handle, regionSizeX, regionSizeY)
                }
            }
        }

        "DisableSimulator" -> handleDisableSimulatorEvent(e.body)

        "CrossedRegion" -> {
            val rd = (e.body["RegionData"] as? List<*>)?.firstOrNull() as? Map<*, *> ?: (e.body["RegionData"] as? Map<*, *>) ?: return
            val info = (e.body["Info"] as? List<*>)?.firstOrNull() as? Map<*, *> ?: (e.body["Info"] as? Map<*, *>)
            val ip = when (val raw = rd["SimIP"]) {
                is ByteArray -> raw.joinToString(".") { (it.toInt() and 0xFF).toString() }
                is String -> raw
                else -> return
            }
            val port = (rd["SimPort"] as? Number)?.toInt() ?: return
            val pos = parseLlsdVec3(info?.get("Position")) ?: parseLlsdVec3(rd["Position"])
            val lookAt = parseLlsdVec3(info?.get("LookAt")) ?: parseLlsdVec3(rd["LookAt"])
            val regionSizeX = parseRegionSize(rd["RegionSizeX"] ?: info?.get("RegionSizeX") ?: e.body["RegionSizeX"])
            val regionSizeY = parseRegionSize(rd["RegionSizeY"] ?: info?.get("RegionSizeY") ?: e.body["RegionSizeY"])
            handleCrossedRegion(
                ip = ip,
                port = port,
                seedCapability = rd["SeedCapability"]?.toString() ?: "",
                initialPosition = pos,
                initialLookAt = lookAt,
                transport = RegionHandoffTransport.EVENT_QUEUE,
                regionSizeX = regionSizeX,
                regionSizeY = regionSizeY,
            )
        }

        "AlertMessage" -> {
            val alertData = (e.body["AlertData"] as? List<*>)?.firstOrNull().asLlsdMap()
                ?: e.body["AlertData"].asLlsdMap()
            val msg = (alertData?.get("Message") ?: e.body["Message"])?.toString().orEmpty()
            val extraParams = RegionRestartAlertParser.extractAlertExtraParams(e.body)
            if (msg.isNotBlank() || extraParams.isNotEmpty()) {
                onAlertMessage(message = msg, modal = false, extraParams = extraParams)
            }
        }

        "AgentAlertMessage" -> {
            val alertData = (e.body["AlertData"] as? List<*>)?.firstOrNull().asLlsdMap()
                ?: e.body["AlertData"].asLlsdMap()
            val msg = (alertData?.get("Message") ?: e.body["Message"])?.toString().orEmpty()
            val modalRaw = alertData?.get("Modal") ?: e.body["Modal"]
            val modal = when (modalRaw) {
                is Boolean -> modalRaw
                is Number -> modalRaw.toInt() != 0
                else -> false
            }
            if (msg.isNotBlank()) {
                onAlertMessage(message = msg, modal = modal)
            }
        }

        "ExperienceMessage" -> {
            val notice = ExperienceProtocol.parseExperienceMessage(e.body)
            if (notice != null &&
                !isMuted(notice.objectId, notice.objectName) &&
                !isMuted(notice.experienceId, notice.experienceName)
            ) {
                val senderLabel = notice.experienceName.ifBlank { notice.objectName }
                onAlertMessage(
                    message = notice.message,
                    modal = notice.modal,
                    senderName = senderLabel,
                    senderId = notice.objectId ?: notice.experienceId,
                    senderIsObject = notice.objectId != null,
                )
            }
        }

        "LoadURL" -> {
            val data = (e.body["Data"] as? List<*>)?.firstOrNull().asLlsdMap()
                ?: e.body["Data"].asLlsdMap()
                ?: e.body
            val objectName = data["ObjectName"]?.toString().orEmpty()
            val objectId = (data["ObjectID"] as? UUID)
                ?: data["ObjectID"]?.toString()?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?: Messages.NULL_UUID
            val ownerId = (data["OwnerID"] as? UUID)
                ?: data["OwnerID"]?.toString()?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?: Messages.NULL_UUID
            val ownerIsGroup = when (val raw = data["OwnerIsGroup"]) {
                is Boolean -> raw
                is Number -> raw.toInt() != 0
                else -> false
            }
            val message = data["Message"]?.toString().orEmpty()
            val url = data["URL"]?.toString().orEmpty()
            onLoadUrl(objectName, objectId, ownerId, ownerIsGroup, message, url)
        }

        "NavMeshStatusUpdate" -> {
            pathfindingHandler.onNavMeshStatusUpdate(e.body)
        }

        "AgentStateUpdate" -> {
            pathfindingHandler.onAgentStateUpdate(e.body)
        }

        "SimConsoleResponse" -> {
            val responseText = e.bodyString
                ?: (e.rawBody as? Map<*, *>)?.get("body")?.toString()
                ?: e.rawBody?.toString()
            if (responseText != null) {
                onSimConsoleResponseInternal(responseText)
            }
        }
    }
}
