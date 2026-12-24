package app.linkpoint.viewer.audio

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Shared parcel audio beat hub decoupling [ParcelAudioBeatProcessor] from haptics so multiple
 * consumers (beat-reactive haptics and the beat-locked Dance Deck) can subscribe to the same
 * decoded parcel PCM beat stream.
 *
 * PCM analysis runs whenever either [isHapticsDemandActive] or [isDanceDeckDemandActive] returns
 * `true`, and bypasses PCM processing completely (zero analysis overhead) when both are `false`.
 */
@OptIn(UnstableApi::class)
class ParcelBeatHub(
    private val isHapticsDemandActive: () -> Boolean,
    private val isDanceDeckDemandActive: () -> Boolean,
    private val onHapticsBeat: (strength: Float) -> Unit,
    private val onDanceBeatTick: (
        beatCount: Long,
        beatInBar: Int,
        bpm: Float,
        source: BeatClockSource,
        timestampMs: Long,
    ) -> Unit = { _, _, _, _, _ -> },
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val tracker = BeatClockTracker(clockMs = clockMs)
    private val _clockState = MutableStateFlow(BeatClockSnapshot())

    /** Reactive snapshot of the unified beat clock (BPM, confidence, source, and 4-beat bar phase). */
    val clockState: StateFlow<BeatClockSnapshot> = _clockState.asStateFlow()

    /** Single shared Media3 [ParcelAudioBeatProcessor] wired into [ParcelAudioPlayer]. */
    val parcelAudioBeatProcessor: ParcelAudioBeatProcessor = ParcelAudioBeatProcessor(
        isAnalysisEnabled = { isHapticsDemandActive() || isDanceDeckDemandActive() },
        onBeatDetected = { strength ->
            handleAudioOnset(strength)
        },
    )

    private fun handleAudioOnset(strength: Float) {
        if (isHapticsDemandActive()) {
            onHapticsBeat(strength)
        }
        val nowMs = clockMs()
        val advanced = tracker.onOnset(strength = strength, timestampMs = nowMs)
        if (advanced) {
            val snap = tracker.snapshot()
            _clockState.value = snap
            if (isDanceDeckDemandActive()) {
                onDanceBeatTick(
                    snap.beatCount,
                    snap.beatInBar,
                    snap.bpm,
                    snap.source,
                    snap.lastBeatTimestampMs,
                )
            }
        }
    }

    /** Records a manual Tap Tempo tap and switches the beat clock to [BeatClockSource.MANUAL_TAP]. */
    fun recordTapTempo(nowMs: Long = clockMs()): BeatClockSnapshot {
        val snap = tracker.recordTap(nowMs)
        _clockState.value = snap
        if (isDanceDeckDemandActive()) {
            onDanceBeatTick(
                snap.beatCount,
                snap.beatInBar,
                snap.bpm,
                snap.source,
                snap.lastBeatTimestampMs,
            )
        }
        return snap
    }

    /** Advances the manual tap-tempo clock by one beat tick. */
    fun advanceManualBeatTick(nowMs: Long = clockMs()): BeatClockSnapshot {
        val snap = tracker.onManualTick(nowMs)
        _clockState.value = snap
        if (snap.source == BeatClockSource.MANUAL_TAP && snap.hasTempo && isDanceDeckDemandActive()) {
            onDanceBeatTick(
                snap.beatCount,
                snap.beatInBar,
                snap.bpm,
                snap.source,
                snap.lastBeatTimestampMs,
            )
        }
        return snap
    }

    /** Clears manual Tap Tempo override and resumes automatic parcel stream tracking. */
    fun clearManualTempo(): BeatClockSnapshot {
        val snap = tracker.clearManualTempo()
        _clockState.value = snap
        return snap
    }

    /** Called when parcel audio playback pauses, stops, or disconnects. */
    fun onPlaybackInactive() {
        val snap = tracker.resetAutoStream()
        _clockState.value = snap
    }

    /** Resets both automatic and manual beat clock state. */
    fun resetAll() {
        _clockState.value = tracker.resetAll()
    }
}
