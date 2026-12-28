package app.linkpoint.viewer.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import androidx.core.content.ContextCompat

internal class AndroidAudioFocusBridge(
    private val appContext: Context,
) : AppAudioFocusCoordinator.FocusBridge {
    private val audioManager: AudioManager? =
        appContext.getSystemService(AudioManager::class.java)

    private val bridgeLock = Any()
    private var noisyReceiver: BroadcastReceiver? = null
    private val voiceRequests = LinkedHashMap<Long, AudioFocusRequest>()
    private val ringtoneRequests = LinkedHashMap<Long, AudioFocusRequest>()
    private val micCaptureRequests = LinkedHashMap<Long, AudioFocusRequest>()
    private val dictationRequests = LinkedHashMap<Long, AudioFocusRequest>()
    private val tonePreviewRequests = LinkedHashMap<Long, AudioFocusRequest>()
    private val spokenReadoutRequests = LinkedHashMap<Long, AudioFocusRequest>()
    private val uiChimeRequests = LinkedHashMap<Long, AudioFocusRequest>()
    private val mediaRequests = LinkedHashMap<Long, AudioFocusRequest>()

    private fun requestFocusForLane(
        requests: LinkedHashMap<Long, AudioFocusRequest>,
        token: Long,
        req: AudioFocusRequest,
    ): Int {
        val am = audioManager ?: return AudioManager.AUDIOFOCUS_REQUEST_FAILED
        val result = am.requestAudioFocus(req)
        if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            synchronized(bridgeLock) {
                val _ = requests.put(token, req)
            }
        }
        return result
    }

    private fun abandonFocusForLane(
        requests: LinkedHashMap<Long, AudioFocusRequest>,
        token: Long,
    ) {
        val req = synchronized(bridgeLock) {
            requests.remove(token)
        } ?: return
        val _ = audioManager?.abandonAudioFocusRequest(req)
    }

    override fun requestVoiceFocus(
        token: Long,
        onFocusChange: (Int) -> Unit,
    ): Int {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(attrs)
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener { change -> onFocusChange(change) }
            .build()
        return requestFocusForLane(voiceRequests, token, req)
    }

    override fun abandonVoiceFocus(token: Long) {
        abandonFocusForLane(voiceRequests, token)
    }

    override fun requestRingtoneFocus(
        token: Long,
        onFocusChange: (Int) -> Unit,
    ): Int {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attrs)
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener { change -> onFocusChange(change) }
            .build()
        return requestFocusForLane(ringtoneRequests, token, req)
    }

    override fun abandonRingtoneFocus(token: Long) {
        abandonFocusForLane(ringtoneRequests, token)
    }

    override fun requestMicCaptureFocus(
        token: Long,
        onFocusChange: (Int) -> Unit,
    ): Int {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(attrs)
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener { change -> onFocusChange(change) }
            .build()
        return requestFocusForLane(micCaptureRequests, token, req)
    }

    override fun abandonMicCaptureFocus(token: Long) {
        abandonFocusForLane(micCaptureRequests, token)
    }

    override fun requestDictationFocus(
        token: Long,
        onFocusChange: (Int) -> Unit,
    ): Int {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(attrs)
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener { change -> onFocusChange(change) }
            .build()
        return requestFocusForLane(dictationRequests, token, req)
    }

    override fun abandonDictationFocus(token: Long) {
        abandonFocusForLane(dictationRequests, token)
    }

    override fun requestTonePreviewFocus(
        token: Long,
        onFocusChange: (Int) -> Unit,
    ): Int {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attrs)
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener { change -> onFocusChange(change) }
            .build()
        return requestFocusForLane(tonePreviewRequests, token, req)
    }

    override fun abandonTonePreviewFocus(token: Long) {
        abandonFocusForLane(tonePreviewRequests, token)
    }

    override fun requestSpokenReadoutFocus(
        token: Long,
        onFocusChange: (Int) -> Unit,
    ): Int {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attrs)
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener { change -> onFocusChange(change) }
            .build()
        return requestFocusForLane(spokenReadoutRequests, token, req)
    }

    override fun abandonSpokenReadoutFocus(token: Long) {
        abandonFocusForLane(spokenReadoutRequests, token)
    }

    override fun requestUiChimeFocus(
        token: Long,
        onFocusChange: (Int) -> Unit,
    ): Int {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attrs)
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener { change -> onFocusChange(change) }
            .build()
        return requestFocusForLane(uiChimeRequests, token, req)
    }

    override fun abandonUiChimeFocus(token: Long) {
        abandonFocusForLane(uiChimeRequests, token)
    }

    override fun requestMediaFocus(
        token: Long,
        onFocusChange: (Int) -> Unit,
    ): Int {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attrs)
            .setAcceptsDelayedFocusGain(false)
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener { change -> onFocusChange(change) }
            .build()
        return requestFocusForLane(mediaRequests, token, req)
    }

    override fun abandonMediaFocus(token: Long) {
        abandonFocusForLane(mediaRequests, token)
    }

    override fun registerAudioBecomingNoisyReceiver(onNoisy: () -> Unit) {
        unregisterAudioBecomingNoisyReceiver()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                    onNoisy()
                }
            }
        }
        ContextCompat.registerReceiver(
            appContext,
            receiver,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        val previous = synchronized(bridgeLock) {
            val prev = noisyReceiver
            noisyReceiver = receiver
            prev
        }
        if (previous != null && previous !== receiver) {
            val _ = runCatching { appContext.unregisterReceiver(previous) }
        }
    }

    override fun unregisterAudioBecomingNoisyReceiver() {
        val receiver = synchronized(bridgeLock) {
            val current = noisyReceiver
            noisyReceiver = null
            current
        } ?: return
        val _ = runCatching { appContext.unregisterReceiver(receiver) }
    }
}
