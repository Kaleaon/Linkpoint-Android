package app.linkpoint.viewer.audio

import android.media.AudioTrack
import android.os.Process
import android.util.Log
import app.linkpoint.core.audio.BinauralHrtfMixer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.Condition
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Render loop for [AndroidSoundBackend]'s binaural HRTF mixer, including idle pausing,
 * suspend parking, and bounded exponential backoff recovery when [StereoAudioSink.write]
 * returns [AudioTrack.ERROR_DEAD_OBJECT].
 */
internal object BinauralRenderLoop {

    @Suppress("LongParameterList")
    fun run(
        activeMixer: BinauralHrtfMixer,
        initialSink: AndroidSoundBackend.StereoAudioSink,
        audioSinkFactory: (() -> AndroidSoundBackend.StereoAudioSink)?,
        renderStopped: AtomicBoolean,
        renderSuspended: AtomicBoolean,
        renderSinkPaused: AtomicBoolean,
        renderThreadParked: AtomicBoolean,
        renderThreadIdleParked: AtomicBoolean,
        renderLoopIterations: AtomicInteger,
        renderWakeLock: ReentrantLock,
        renderWakeCondition: Condition,
        pcmTapSink: AtomicReference<AndroidSoundBackend.PcmTapSink?>,
        onRenderThreadParked: () -> (() -> Unit)?,
        onRenderThreadIdleParked: () -> (() -> Unit)?,
        onSinkRecoveryBackoff: () -> ((Long) -> Unit)?,
        tryPublishRecreatedSink: (AndroidSoundBackend.StereoAudioSink) -> Boolean,
        clearAudioSinkIfMatches: (AndroidSoundBackend.StereoAudioSink) -> Unit,
        idlePauseNs: Long,
        initialBackoffNs: Long,
        maxBackoffNs: Long,
        writeErrorRetryDelayNs: Long,
        tag: String,
    ) {
        val _ = runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
        val pcm16Scratch = ShortArray(BinauralHrtfMixer.BLOCK_FRAMES * 2)
        var currentSink: AndroidSoundBackend.StereoAudioSink? = initialSink
        var playing = false
        var idleSinceNs = 0L
        var recoveryBackoffNs = initialBackoffNs
        var consecutiveDeadSinkFailures = 0

        try {
            while (!renderStopped.get()) {
                if (renderSuspended.get()) {
                    if (playing) {
                        if (!renderSinkPaused.getAndSet(true)) {
                            currentSink?.let { activeSink ->
                                val _ = runCatching { activeSink.pauseAndFlush() }
                            }
                        }
                        playing = false
                        idleSinceNs = 0L
                    }
                    renderWakeLock.withLock {
                        while (!renderStopped.get() && renderSuspended.get()) {
                            renderThreadParked.set(true)
                            onRenderThreadParked()?.invoke()
                            val _ = runCatching {
                                renderWakeCondition.await()
                            }
                        }
                        renderThreadParked.set(false)
                    }
                    continue
                }
                val _ = renderLoopIterations.incrementAndGet()
                if (activeMixer.activeSourceCount == 0) {
                    if (playing) {
                        val now = System.nanoTime()
                        if (idleSinceNs == 0L) {
                            idleSinceNs = now
                        } else if (now - idleSinceNs >= idlePauseNs) {
                            renderSinkPaused.set(true)
                            currentSink?.let { activeSink ->
                                val _ = runCatching { activeSink.pauseAndFlush() }
                            }
                            playing = false
                            idleSinceNs = 0L
                        }
                    }
                    if (!playing) {
                        renderWakeLock.withLock {
                            while (!renderStopped.get() && !renderSuspended.get() && activeMixer.activeSourceCount == 0) {
                                renderThreadIdleParked.set(true)
                                onRenderThreadIdleParked()?.invoke()
                                val _ = runCatching {
                                    renderWakeCondition.await()
                                }
                            }
                            renderThreadIdleParked.set(false)
                        }
                        continue
                    }
                } else {
                    idleSinceNs = 0L
                }

                var sink = currentSink
                if (sink == null) {
                    val factory = audioSinkFactory ?: break
                    val recreated = runCatching { factory() }.getOrElse { e ->
                        Log.w(
                            tag,
                            "Binaural AudioTrack sink recreation failed (${e.message}); retrying in ${recoveryBackoffNs / 1_000_000L} ms",
                        )
                        val delayNs = recoveryBackoffNs
                        recoveryBackoffNs = (recoveryBackoffNs * 2L).coerceAtMost(maxBackoffNs)
                        awaitRenderWakeNanos(
                            timeoutNs = delayNs,
                            renderWakeLock = renderWakeLock,
                            renderWakeCondition = renderWakeCondition,
                            renderStopped = renderStopped,
                            renderSuspended = renderSuspended,
                            onSinkRecoveryBackoff = onSinkRecoveryBackoff,
                            notifyBackoff = true,
                        )
                        null
                    } ?: continue

                    if (!tryPublishRecreatedSink(recreated)) {
                        val _ = runCatching { recreated.stopAndRelease() }
                        continue
                    }
                    currentSink = recreated
                    sink = recreated
                    playing = false
                    idleSinceNs = 0L
                    renderSinkPaused.set(false)
                }

                if (renderStopped.get() || renderSuspended.get()) continue
                if (activeMixer.activeSourceCount > 0 && (!playing || renderSinkPaused.getAndSet(false))) {
                    val _ = runCatching { sink.play() }
                    playing = true
                }

                val _ = activeMixer.renderBlock(pcm16Scratch, BinauralHrtfMixer.BLOCK_FRAMES)
                pcmTapSink.get()?.onPcmBlock(pcm16Scratch, 0, pcm16Scratch.size)
                val written = runCatching {
                    sink.write(pcm16Scratch, 0, pcm16Scratch.size)
                }.getOrDefault(-1)
                when {
                    written >= 0 -> {
                        recoveryBackoffNs = initialBackoffNs
                        consecutiveDeadSinkFailures = 0
                    }

                    written == AudioTrack.ERROR_DEAD_OBJECT -> {
                        Log.w(
                            tag,
                            "Binaural AudioTrack write returned ERROR_DEAD_OBJECT; releasing dead sink for recreation",
                        )
                        currentSink = null
                        playing = false
                        idleSinceNs = 0L
                        clearAudioSinkIfMatches(sink)
                        val _ = runCatching { sink.stopAndRelease() }
                        val priorDeadFailures = consecutiveDeadSinkFailures++
                        if (priorDeadFailures > 0 && !renderStopped.get() && !renderSuspended.get()) {
                            val delayNs = recoveryBackoffNs
                            recoveryBackoffNs = (recoveryBackoffNs * 2L).coerceAtMost(maxBackoffNs)
                            awaitRenderWakeNanos(
                                timeoutNs = delayNs,
                                renderWakeLock = renderWakeLock,
                                renderWakeCondition = renderWakeCondition,
                                renderStopped = renderStopped,
                                renderSuspended = renderSuspended,
                                onSinkRecoveryBackoff = onSinkRecoveryBackoff,
                                notifyBackoff = true,
                            )
                        }
                    }

                    !renderStopped.get() && !renderSuspended.get() -> {
                        awaitRenderWakeNanos(
                            timeoutNs = writeErrorRetryDelayNs,
                            renderWakeLock = renderWakeLock,
                            renderWakeCondition = renderWakeCondition,
                            renderStopped = renderStopped,
                            renderSuspended = renderSuspended,
                            onSinkRecoveryBackoff = onSinkRecoveryBackoff,
                        )
                    }
                }
            }
        } finally {
            renderThreadParked.set(false)
            renderThreadIdleParked.set(false)
            val sinkToRelease = currentSink
            currentSink = null
            if (sinkToRelease != null) {
                clearAudioSinkIfMatches(sinkToRelease)
                val _ = runCatching { sinkToRelease.stopAndRelease() }
            }
        }
    }

    private fun awaitRenderWakeNanos(
        timeoutNs: Long,
        renderWakeLock: ReentrantLock,
        renderWakeCondition: Condition,
        renderStopped: AtomicBoolean,
        renderSuspended: AtomicBoolean,
        onSinkRecoveryBackoff: () -> ((Long) -> Unit)?,
        notifyBackoff: Boolean = false,
    ) {
        var remainingNs = timeoutNs
        renderWakeLock.withLock {
            if (notifyBackoff && remainingNs > 0L && !renderStopped.get() && !renderSuspended.get()) {
                onSinkRecoveryBackoff()?.invoke(timeoutNs)
            }
            while (remainingNs > 0L && !renderStopped.get() && !renderSuspended.get()) {
                remainingNs = runCatching { renderWakeCondition.awaitNanos(remainingNs) }.getOrDefault(0L)
            }
        }
    }
}
