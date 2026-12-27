package app.linkpoint.wear.ui

import android.content.Context
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.wear.WearCommand
import app.linkpoint.wear.data.WearCommandSender
import app.linkpoint.wear.data.WearPresenceStore
import app.linkpoint.wear.locale.WearLocaleHelper

/**
 * Main Wear OS companion launcher activity hosting [WearCompanionScreen].
 */
class WearMainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(WearLocaleHelper.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val initialSnapshot = WearPresenceStore.read(this)
        val initialLanguageTag = initialSnapshot.appLanguageTag
        WearLocaleHelper.applySyncedLocale(this, initialLanguageTag)
        WearPresenceStore.hydrateFromDataClient(this)
        WearCommandSender.sendAsync(this, WearCommand.RequestSync) { }

        val audioPolicyGate = WearAudioPolicyGate(applicationContext)
        val initialDestination = intent?.getStringExtra(EXTRA_DESTINATION)
            ?.let { raw -> runCatching { WearDestination.valueOf(raw) }.getOrNull() }
            ?: WearDestination.OVERVIEW

        setContent {
            val snapshot by WearPresenceStore.snapshot.collectAsStateWithLifecycle()
            val localUiAudioMuted by WearPresenceStore.localUiAudioMuted.collectAsStateWithLifecycle()
            val unreadIms by WearPresenceStore.unreadIms.collectAsStateWithLifecycle()
            val nearbyRadar by WearPresenceStore.nearbyRadar.collectAsStateWithLifecycle()
            val routines by WearPresenceStore.routines.collectAsStateWithLifecycle()
            val cameraStatus by WearPresenceStore.cameraStatus.collectAsStateWithLifecycle()
            val pendingOffers by WearPresenceStore.pendingOffers.collectAsStateWithLifecycle()
            val savedOutfits by WearPresenceStore.savedOutfits.collectAsStateWithLifecycle()

            val lifecycleOwner = LocalLifecycleOwner.current
            DisposableEffect(lifecycleOwner, audioPolicyGate) {
                val observer = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_START -> audioPolicyGate.startObserving()
                        Lifecycle.Event.ON_RESUME -> audioPolicyGate.refreshAsync()
                        Lifecycle.Event.ON_STOP -> audioPolicyGate.stopObserving()
                        else -> Unit
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                    audioPolicyGate.startObserving()
                }
                onDispose {
                    lifecycleOwner.lifecycle.removeObserver(observer)
                    audioPolicyGate.stopObserving()
                }
            }

            val view = LocalView.current
            val latestSnapshot by rememberUpdatedState(snapshot)
            val latestLocalUiAudioMuted by rememberUpdatedState(localUiAudioMuted)
            val audioFeedback = remember(view, audioPolicyGate) {
                { cue: WearUiAudioCue ->
                    val decision = audioPolicyGate.evaluateFeedback(
                        snapshot = latestSnapshot,
                        localUiAudioMuted = latestLocalUiAudioMuted,
                    )
                    if (decision.allowAudio) {
                        performWearUiAudioCue(view, cue)
                    } else if (decision.allowHapticFallback) {
                        performWearUiHapticFallback(view, cue)
                    }
                }
            }

            LaunchedEffect(snapshot.appLanguageTag) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU &&
                    snapshot.appLanguageTag != initialLanguageTag
                ) {
                    recreate()
                }
            }

            CompositionLocalProvider(LocalWearUiAudioFeedback provides audioFeedback) {
                WearCompanionScreen(
                    snapshot = snapshot,
                    unreadIms = unreadIms,
                    nearbyRadar = nearbyRadar,
                    routines = routines,
                    cameraStatus = cameraStatus,
                    pendingOffers = pendingOffers,
                    savedOutfits = savedOutfits,
                    localUiAudioMuted = localUiAudioMuted,
                    onToggleLocalUiAudioMuted = { muted ->
                        WearPresenceStore.setLocalUiAudioMuted(this, muted)
                    },
                    initialDestination = initialDestination,
                    onCommand = { command -> WearCommandSender.send(this, command) },
                )
            }
        }
    }

    companion object {
        const val EXTRA_DESTINATION = "app.linkpoint.wear.extra.DESTINATION"
    }
}
