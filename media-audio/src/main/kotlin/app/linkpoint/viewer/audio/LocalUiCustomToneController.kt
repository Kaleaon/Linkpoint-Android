package app.linkpoint.viewer.audio

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

internal fun LocalUiSounds.dispatchCustomTone(
    uri: String,
    effect: UiSoundEffect,
    cooldownBucket: UiSoundCooldownBucket,
    volume: Float,
    userInitiated: Boolean,
    bypassDnd: Boolean = false,
    replay: LocalUiSounds.DeferredReplay? = null,
): Boolean {
    val nowMs = clockMs()
    val previousLastPlayedMs: Long?
    val toneId: Long
    val bgGen: Long
    val nonBypassGen: Long
    val priorTone: LocalUiSounds.ActiveCustomTone?
    val priorLoadJob: Job?
    synchronized(lock) {
        if (!canAdmitReplayLocked(replay, nowMs)) return false
        val prev = lastPlayedMs[cooldownBucket]
        if (prev != null && nowMs - prev < LocalUiSounds.cooldownMsFor(effect)) return false
        previousLastPlayedMs = prev
        lastPlayedMs[cooldownBucket] = nowMs
        customToneSeq++
        toneId = customToneSeq
        bgGen = backgroundGeneration
        nonBypassGen = nonBypassGeneration
        priorTone = activeCustomTone
        activeCustomTone = null
        priorLoadJob = customToneLoad?.job
        customToneLoad = null
    }

    priorLoadJob?.cancel()
    priorTone?.let { tone ->
        audioWorkQueue.enqueue(allowAfterScopeCancel = true) {
            releaseCustomToneUnlocked(tone)
        }
    }

    val job = scope.launch(ioDispatcher) {
        playCustomToneAsync(
            toneId = toneId,
            uri = uri,
            effect = effect,
            cooldownBucket = cooldownBucket,
            volume = volume,
            userInitiated = userInitiated,
            bypassDnd = bypassDnd,
            dispatchedAtMs = nowMs,
            previousLastPlayedMs = previousLastPlayedMs,
            expectedBgGen = bgGen,
            expectedNonBypassGen = nonBypassGen,
        )
    }
    val cancelImmediately = synchronized(lock) {
        if (!released &&
            customToneSeq == toneId &&
            backgroundGeneration == bgGen &&
            (bypassDnd || nonBypassGeneration == nonBypassGen)
        ) {
            customToneLoad = LocalUiSounds.CustomToneLoad(job = job, bypassDnd = bypassDnd)
            false
        } else {
            rollbackCooldownLocked(cooldownBucket, nowMs, previousLastPlayedMs)
            true
        }
    }
    if (cancelImmediately) {
        job.cancel()
    } else {
        val _ = job.invokeOnCompletion {
            synchronized(lock) {
                if (customToneLoad?.job === job) {
                    customToneLoad = null
                }
            }
        }
    }
    return !cancelImmediately
}

internal fun LocalUiSounds.isCustomToneCurrentLocked(
    toneId: Long,
    expectedBgGen: Long,
    bypassDnd: Boolean,
    expectedNonBypassGen: Long,
): Boolean = !released &&
    customToneSeq == toneId &&
    backgroundGeneration == expectedBgGen &&
    (bypassDnd || nonBypassGeneration == expectedNonBypassGen)

internal fun LocalUiSounds.isCustomToneCurrent(
    toneId: Long,
    expectedBgGen: Long,
    bypassDnd: Boolean,
    expectedNonBypassGen: Long,
): Boolean = synchronized(lock) {
    isCustomToneCurrentLocked(toneId, expectedBgGen, bypassDnd, expectedNonBypassGen)
}

internal fun LocalUiSounds.playCustomToneAsync(
    toneId: Long,
    uri: String,
    effect: UiSoundEffect,
    cooldownBucket: UiSoundCooldownBucket,
    volume: Float,
    userInitiated: Boolean,
    bypassDnd: Boolean,
    dispatchedAtMs: Long,
    previousLastPlayedMs: Long?,
    expectedBgGen: Long,
    expectedNonBypassGen: Long,
) {
    val staleBeforeFocus = synchronized(lock) {
        if (!isCustomToneCurrentLocked(toneId, expectedBgGen, bypassDnd, expectedNonBypassGen)) {
            rollbackCooldownLocked(cooldownBucket, dispatchedAtMs, previousLastPlayedMs)
            true
        } else {
            false
        }
    }
    if (staleBeforeFocus) return

    val lease = if (policyCoordinator != null) {
        policyCoordinator.acquireFocusLease(effect, volume, userInitiated, bypassDnd = bypassDnd)
            ?: run {
                synchronized(lock) {
                    rollbackCooldownLocked(cooldownBucket, dispatchedAtMs, previousLastPlayedMs)
                }
                return
            }
    } else {
        null
    }

    val staleAfterFocus = synchronized(lock) {
        if (!isCustomToneCurrentLocked(toneId, expectedBgGen, bypassDnd, expectedNonBypassGen)) {
            rollbackCooldownLocked(cooldownBucket, dispatchedAtMs, previousLastPlayedMs)
            true
        } else {
            false
        }
    }
    if (staleAfterFocus) {
        lease?.let { policyCoordinator?.releaseFocusLease(it) }
        return
    }

    val player = runCatching { customTonePlayerFactory?.invoke() }.getOrNull()
    if (player == null) {
        lease?.let { policyCoordinator?.releaseFocusLease(it) }
        fallbackToProceduralAfterCustomFailure(
            toneId = toneId,
            effect = effect,
            cooldownBucket = cooldownBucket,
            userInitiated = userInitiated,
            bypassDnd = bypassDnd,
            expectedBgGen = expectedBgGen,
            expectedNonBypassGen = expectedNonBypassGen,
        )
        return
    }

    val active = LocalUiSounds.ActiveCustomTone(
        id = toneId,
        player = player,
        lease = lease,
        bypassDnd = bypassDnd,
    )
    val finished = AtomicBoolean(false)
    var started = false
    try {
        player.setVolume(volume, volume)
        player.setOnCompletionListener {
            if (finished.compareAndSet(false, true)) {
                val detached = detachActiveCustomTone(expectedId = toneId)
                audioWorkQueue.enqueue(allowAfterScopeCancel = true) {
                    detached?.let { releaseCustomToneUnlocked(it) }
                    releaseCustomToneUnlocked(active)
                }
            }
        }
        player.setOnErrorListener { _, _ ->
            if (finished.compareAndSet(false, true)) {
                val detached = detachActiveCustomTone(expectedId = toneId)
                val shouldFallback = detached != null ||
                    isCustomToneCurrent(toneId, expectedBgGen, bypassDnd, expectedNonBypassGen)
                audioWorkQueue.enqueue(allowAfterScopeCancel = true) {
                    detached?.let { releaseCustomToneUnlocked(it) }
                    releaseCustomToneUnlocked(active)
                    if (shouldFallback) {
                        fallbackToProceduralAfterCustomFailure(
                            toneId = toneId,
                            effect = effect,
                            cooldownBucket = cooldownBucket,
                            userInitiated = userInitiated,
                            bypassDnd = bypassDnd,
                            expectedBgGen = expectedBgGen,
                            expectedNonBypassGen = expectedNonBypassGen,
                        )
                    }
                }
            }
            true
        }
        player.prepare(uri)

        val abort = synchronized(lock) {
            if (finished.get() ||
                !isCustomToneCurrentLocked(toneId, expectedBgGen, bypassDnd, expectedNonBypassGen)
            ) {
                if (!finished.get()) {
                    rollbackCooldownLocked(cooldownBucket, dispatchedAtMs, previousLastPlayedMs)
                }
                true
            } else {
                activeCustomTone = active
                false
            }
        }
        if (abort) {
            finished.set(true)
            releaseCustomToneUnlocked(active)
            return
        }

        started = true
        player.start()
        val detachedDuringStart = synchronized(lock) {
            activeCustomTone !== active ||
                !isCustomToneCurrentLocked(toneId, expectedBgGen, bypassDnd, expectedNonBypassGen)
        }
        if (detachedDuringStart || active.cleanedUp.get()) {
            finished.set(true)
            val _ = detachActiveCustomTone(expectedId = toneId)
            val alreadyCleaned = active.cleanedUp.get()
            releaseCustomToneUnlocked(active)
            if (alreadyCleaned) {
                val _ = runCatching { player.stop() }
                val _ = runCatching { player.release() }
            }
            return
        }
    } catch (ce: CancellationException) {
        finished.set(true)
        if (!started) {
            synchronized(lock) {
                rollbackCooldownLocked(cooldownBucket, dispatchedAtMs, previousLastPlayedMs)
            }
        }
        val _ = stopAndReleaseActiveCustomTone(expectedId = toneId)
        releaseCustomToneUnlocked(active)
        throw ce
    } catch (err: Exception) {
        val _ = Log.w(LocalUiSounds.TAG, "Custom foreground tone failed for $effect ($uri): ${err.message}")
        val _ = stopAndReleaseActiveCustomTone(expectedId = toneId)
        releaseCustomToneUnlocked(active)
        if (finished.compareAndSet(false, true)) {
            fallbackToProceduralAfterCustomFailure(
                toneId = toneId,
                effect = effect,
                cooldownBucket = cooldownBucket,
                userInitiated = userInitiated,
                bypassDnd = bypassDnd,
                expectedBgGen = expectedBgGen,
                expectedNonBypassGen = expectedNonBypassGen,
            )
        }
        return
    }

    val timeoutJob = scope.launch(ioDispatcher) {
        var elapsedMs = 0L
        while (isActive && elapsedMs < LocalUiSounds.MAX_CUSTOM_TONE_DURATION_MS) {
            val stepMs = minOf(LocalUiSounds.CUSTOM_TONE_COMPLETION_POLL_INTERVAL_MS, LocalUiSounds.MAX_CUSTOM_TONE_DURATION_MS - elapsedMs)
            delay(stepMs)
            elapsedMs += stepMs
            val stillActive = synchronized(lock) {
                activeCustomTone?.id == toneId &&
                    isCustomToneCurrentLocked(toneId, expectedBgGen, bypassDnd, expectedNonBypassGen)
            }
            if (!stillActive) return@launch
            if (elapsedMs >= LocalUiSounds.MAX_CUSTOM_TONE_DURATION_MS) break
            val playing = try {
                player.isPlaying()
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                false
            }
            if (!playing) {
                val _ = stopAndReleaseActiveCustomTone(expectedId = toneId)
                return@launch
            }
        }
        val _ = stopAndReleaseActiveCustomTone(expectedId = toneId)
    }
    val cancelTimeoutImmediately = synchronized(lock) {
        if (activeCustomTone?.id == toneId &&
            isCustomToneCurrentLocked(toneId, expectedBgGen, bypassDnd, expectedNonBypassGen)
        ) {
            active.timeoutJob = timeoutJob
            false
        } else {
            true
        }
    }
    if (cancelTimeoutImmediately) {
        timeoutJob.cancel()
    }
}

internal fun LocalUiSounds.fallbackToProceduralAfterCustomFailure(
    toneId: Long,
    effect: UiSoundEffect,
    cooldownBucket: UiSoundCooldownBucket,
    userInitiated: Boolean,
    bypassDnd: Boolean,
    expectedBgGen: Long,
    expectedNonBypassGen: Long,
) {
    if (!isCustomToneCurrent(toneId, expectedBgGen, bypassDnd, expectedNonBypassGen)) return
    val vol = resolveEffectVolume(effect, userInitiated)
    if (!isAllowedByPolicy(effect, vol, userInitiated, bypassDnd = bypassDnd)) return
    synchronized(lock) {
        if (released ||
            backgroundGeneration != expectedBgGen ||
            (!bypassDnd && nonBypassGeneration != expectedNonBypassGen)
        ) {
            return
        }
        val _ = lastPlayedMs.remove(cooldownBucket)
    }
    val _ = playProcedural(
        effect = effect,
        cooldownBucket = cooldownBucket,
        volume = vol,
        userInitiated = userInitiated,
        bypassCooldown = true,
        bypassDnd = bypassDnd,
    )
}

internal fun LocalUiSounds.detachActiveCustomTone(expectedId: Long? = null): LocalUiSounds.ActiveCustomTone? = synchronized(lock) {
    val active = activeCustomTone
    if (active == null || (expectedId != null && active.id != expectedId)) {
        null
    } else {
        activeCustomTone = null
        active
    }
}

internal fun LocalUiSounds.stopAndReleaseActiveCustomTone(expectedId: Long? = null): Boolean {
    val current = detachActiveCustomTone(expectedId) ?: return false
    releaseCustomToneUnlocked(current)
    return true
}

internal fun LocalUiSounds.releaseCustomToneUnlocked(
    tone: LocalUiSounds.ActiveCustomTone,
    releaseLease: Boolean = true,
) {
    if (!tone.cleanedUp.compareAndSet(false, true)) return
    tone.timeoutJob?.cancel()
    val _ = runCatching { tone.player.stop() }
    val _ = runCatching { tone.player.release() }
    if (releaseLease) {
        tone.lease?.let { policyCoordinator?.releaseFocusLease(it) }
    }
}
