package app.linkpoint.viewer.audio

import android.app.NotificationManager
import android.media.AudioManager
import kotlinx.coroutines.ExperimentalCoroutinesApi
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
abstract class LocalUiSoundsTestBase {
    protected data class PlayCall(
        val sampleId: Int,
        val leftVolume: Float,
        val rightVolume: Float,
        val streamId: Int,
    )

    protected class FakeUiSoundPoolHandle(
        var autoCompleteOnLoad: Boolean = true,
        var loadStatus: Int = 0,
        var failLoadWithZero: Boolean = false,
        var throwOnLoad: Exception? = null,
        var onLoad: (() -> Unit)? = null,
    ) : UiSoundPoolHandle {
        private var listener: ((sampleId: Int, status: Int) -> Unit)? = null
        private val nextSampleId = AtomicInteger(1)
        private val nextStreamId = AtomicInteger(100)

        val loadedPaths = CopyOnWriteArrayList<String>()
        val loadedSampleIds = CopyOnWriteArrayList<Int>()
        val unloadedSampleIds = CopyOnWriteArrayList<Int>()
        val playCalls = CopyOnWriteArrayList<PlayCall>()
        val stoppedStreams = CopyOnWriteArrayList<Int>()
        val releaseCount = AtomicInteger(0)

        override fun setOnLoadCompleteListener(listener: (sampleId: Int, status: Int) -> Unit) {
            this.listener = listener
        }

        override fun load(path: String): Int {
            throwOnLoad?.let { throw it }
            loadedPaths += path
            onLoad?.invoke()
            if (failLoadWithZero) return 0
            val id = nextSampleId.getAndIncrement()
            loadedSampleIds += id
            if (autoCompleteOnLoad) {
                listener?.invoke(id, loadStatus)
            }
            return id
        }

        override fun unload(sampleId: Int): Boolean {
            unloadedSampleIds += sampleId
            return true
        }

        fun completeLoad(sampleId: Int, status: Int = 0) {
            listener?.invoke(sampleId, status)
        }

        override fun play(sampleId: Int, leftVolume: Float, rightVolume: Float): Int {
            val streamId = nextStreamId.getAndIncrement()
            playCalls += PlayCall(sampleId, leftVolume, rightVolume, streamId)
            return streamId
        }

        override fun stop(streamId: Int) {
            stoppedStreams += streamId
        }

        override fun release() {
            val _ = releaseCount.incrementAndGet()
        }
    }

    protected class FakeUiCustomTonePlayer(
        private val throwOnPrepare: Exception? = null,
        private val throwOnStart: Exception? = null,
        private val onPrepare: ((FakeUiCustomTonePlayer, String) -> Unit)? = null,
    ) : UiCustomTonePlayer {
        var preparedUri: String? = null
        var startCount: Int = 0
        var leftVolume: Float = -1f
        var rightVolume: Float = -1f
        var stopCount: Int = 0
        var releaseCount: Int = 0
        private var completionListener: (() -> Unit)? = null
        private var errorListener: ((what: Int, extra: Int) -> Boolean)? = null

        override fun setVolume(leftVolume: Float, rightVolume: Float) {
            this.leftVolume = leftVolume
            this.rightVolume = rightVolume
        }

        override fun setOnCompletionListener(listener: () -> Unit) {
            completionListener = listener
        }

        override fun setOnErrorListener(listener: (what: Int, extra: Int) -> Boolean) {
            errorListener = listener
        }

        override fun prepare(uri: String) {
            preparedUri = uri
            onPrepare?.invoke(this, uri)
            throwOnPrepare?.let { throw it }
        }

        override fun start() {
            throwOnStart?.let { throw it }
            startCount++
        }

        override fun stop() {
            stopCount++
        }

        override fun release() {
            releaseCount++
        }

        fun simulateCompletion() {
            completionListener?.invoke()
        }

        fun simulateError(what: Int = 1, extra: Int = -1004) {
            val _ = errorListener?.invoke(what, extra)
        }
    }

    protected class FakeSystemAudioBridge(
        var interruptionFilter: Int = NotificationManager.INTERRUPTION_FILTER_ALL,
        var currentRingerMode: Int = AudioManager.RINGER_MODE_NORMAL,
        var currentAudioMode: Int = AudioManager.MODE_NORMAL,
        var soundEffectsOn: Boolean = true,
    ) : SystemAudioPolicyGate.PolicyBridge,
        AppAudioFocusCoordinator.FocusBridge {
        var focusRequestCount = 0
        var focusAbandonCount = 0
        var invalidateCachedStateCount = 0
        var isNoisyReceiverRegistered = false
        private var onNoisyCallback: (() -> Unit)? = null
        private val activeUiChimeTokens = LinkedHashMap<Long, (Int) -> Unit>()

        override fun getAudioMode(): Int = currentAudioMode
        override fun getRingerMode(): Int = currentRingerMode
        override fun getCurrentInterruptionFilter(): Int = interruptionFilter
        override fun isSoundEffectsEnabled(): Boolean = soundEffectsOn
        override fun invalidateCachedState() {
            invalidateCachedStateCount++
        }
        override fun requestVoiceFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        override fun abandonVoiceFocus(token: Long) = Unit
        override fun requestRingtoneFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        override fun abandonRingtoneFocus(token: Long) = Unit
        override fun requestMediaFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        override fun abandonMediaFocus(token: Long) = Unit
        override fun requestUiChimeFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int {
            focusRequestCount++
            val _ = activeUiChimeTokens.put(token, onFocusChange)
            return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }

        override fun abandonUiChimeFocus(token: Long) {
            if (activeUiChimeTokens.remove(token) != null) {
                focusAbandonCount++
            }
        }

        override fun registerAudioBecomingNoisyReceiver(onNoisy: () -> Unit) {
            isNoisyReceiverRegistered = true
            onNoisyCallback = onNoisy
        }

        override fun unregisterAudioBecomingNoisyReceiver() {
            isNoisyReceiverRegistered = false
            onNoisyCallback = null
        }

        fun dispatchUiChimeFocusChange(change: Int) {
            activeUiChimeTokens.values.lastOrNull()?.invoke(change)
        }

        fun dispatchAudioBecomingNoisy() {
            onNoisyCallback?.invoke()
        }
    }

    protected class FakeClock(var nowMs: Long = 1_000L) {
        fun advance(deltaMs: Long) {
            nowMs += deltaMs
        }
    }

    protected fun resolveFile(appRel: String, rootRel: String): File = listOf(File(appRel), File(rootRel)).first { it.exists() }

    protected fun withTempDir(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("local_ui_sounds_test").toFile()
        try {
            block(dir)
        } finally {
            val _ = dir.deleteRecursively()
        }
    }
}
