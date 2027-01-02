package app.linkpoint.wear.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.wear.WearCommand
import app.linkpoint.wear.data.WearCommandSender
import app.linkpoint.wear.data.WearOffWristAwayCoordinator
import app.linkpoint.wear.data.WearPresenceStore
import app.linkpoint.wear.locale.WearLocaleHelper
import java.util.Locale

/**
 * Main Wear OS companion launcher activity hosting [WearCompanionScreen].
 */
class WearMainActivity : ComponentActivity() {
    internal var currentRouteDestination by mutableStateOf(WearDestination.OVERVIEW)
        private set

    private var externalRouteRequestSeq by mutableIntStateOf(0)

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
        val offWristSensorAvailable = WearOffWristAwayCoordinator.isSensorAvailable(applicationContext)
        currentRouteDestination = resolveWearDestination(intent)

        setContent {
            val snapshot by WearPresenceStore.snapshot.collectAsStateWithLifecycle()
            val localUiAudioMuted by WearPresenceStore.localUiAudioMuted.collectAsStateWithLifecycle()
            val offWristAwayEnabled by WearPresenceStore.offWristAwayEnabled.collectAsStateWithLifecycle()
            val unreadIms by WearPresenceStore.unreadIms.collectAsStateWithLifecycle()
            val nearbyRadar by WearPresenceStore.nearbyRadar.collectAsStateWithLifecycle()
            val routines by WearPresenceStore.routines.collectAsStateWithLifecycle()
            val cameraStatus by WearPresenceStore.cameraStatus.collectAsStateWithLifecycle()
            val pendingOffers by WearPresenceStore.pendingOffers.collectAsStateWithLifecycle()
            val savedOutfits by WearPresenceStore.savedOutfits.collectAsStateWithLifecycle()
            val localChat by WearPresenceStore.localChat.collectAsStateWithLifecycle()
            val activeGestures by WearPresenceStore.activeGestures.collectAsStateWithLifecycle()

            val lifecycleOwner = LocalLifecycleOwner.current
            DisposableEffect(lifecycleOwner, audioPolicyGate) {
                val observer = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_START -> {
                            audioPolicyGate.startObserving()
                            val _ = WearOffWristAwayCoordinator.reconcile(applicationContext)
                        }

                        Lifecycle.Event.ON_RESUME -> audioPolicyGate.refreshAsync()

                        Lifecycle.Event.ON_STOP -> {
                            audioPolicyGate.stopObserving()
                        }

                        else -> Unit
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                    audioPolicyGate.startObserving()
                    val _ = WearOffWristAwayCoordinator.reconcile(applicationContext)
                }
                onDispose {
                    lifecycleOwner.lifecycle.removeObserver(observer)
                    audioPolicyGate.stopObserving()
                }
            }

            LaunchedEffect(snapshot.appLanguageTag) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU &&
                    snapshot.appLanguageTag != initialLanguageTag
                ) {
                    recreate()
                }
            }

            ProvideWearAudioFeedback(
                audioPolicyGate = audioPolicyGate,
                snapshot = snapshot,
                localUiAudioMuted = localUiAudioMuted,
            ) {
                WearCompanionScreen(
                    snapshot = snapshot,
                    unreadIms = unreadIms,
                    nearbyRadar = nearbyRadar,
                    routines = routines,
                    cameraStatus = cameraStatus,
                    pendingOffers = pendingOffers,
                    savedOutfits = savedOutfits,
                    localChat = localChat,
                    activeGestures = activeGestures,
                    localUiAudioMuted = localUiAudioMuted,
                    onToggleLocalUiAudioMuted = { muted ->
                        WearPresenceStore.setLocalUiAudioMuted(this, muted)
                    },
                    offWristAwayEnabled = offWristAwayEnabled,
                    offWristSensorAvailable = offWristSensorAvailable,
                    onToggleOffWristAway = { enabled ->
                        WearPresenceStore.setOffWristAwayEnabled(this, enabled)
                        if (enabled) {
                            requestNotificationPermissionIfNeeded()
                        }
                    },
                    initialDestination = currentRouteDestination,
                    externalRouteRequestSeq = externalRouteRequestSeq,
                    onCommand = { command -> WearCommandSender.send(this, command) },
                )
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            val _ = runCatching {
                requestPermissions(
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    REQUEST_CODE_POST_NOTIFICATIONS,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        resolveExplicitWearDestination(intent)?.let { destination ->
            currentRouteDestination = destination
            externalRouteRequestSeq += 1
        }
    }

    companion object {
        const val EXTRA_WEAR_ROUTE = "linkpoint_wear_route"
        const val EXTRA_DESTINATION = "app.linkpoint.wear.extra.DESTINATION"
        private const val REQUEST_CODE_POST_NOTIFICATIONS = 4203

        internal fun resolveExplicitWearDestination(intent: Intent?): WearDestination? {
            if (intent == null) return null
            val routeExtra = parseDestination(intent.getStringExtra(EXTRA_WEAR_ROUTE))
            if (routeExtra != null) return routeExtra
            return parseDestination(intent.getStringExtra(EXTRA_DESTINATION))
        }

        internal fun resolveWearDestination(intent: Intent?): WearDestination = resolveExplicitWearDestination(intent) ?: WearDestination.OVERVIEW

        private fun parseDestination(raw: String?): WearDestination? {
            val normalized = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return runCatching { WearDestination.valueOf(normalized.uppercase(Locale.ROOT)) }.getOrNull()
        }
    }
}
