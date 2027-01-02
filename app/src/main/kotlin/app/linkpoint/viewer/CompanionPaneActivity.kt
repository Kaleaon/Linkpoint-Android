package app.linkpoint.viewer

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.theme.enableTransparentEdgeToEdge
import app.linkpoint.viewer.theme.refreshWindowBackgroundForConfigChange
import app.linkpoint.viewer.ui.CompanionPaneActivityContent
import app.linkpoint.viewer.ui.SplitCockpitPane
import app.linkpoint.viewer.ui.dispatchSoftKeyIfEligible
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/**
 * Multi-instance tear-off companion window activity for tablets, foldables, ChromeOS, and DeX.
 *
 * Binds to [ViewerService] and attaches to the shared application-scoped [ViewerHost] without
 * ever initializing or waking the 3D Filament surface, matching [BubbleChatActivity].
 */
class CompanionPaneActivity : ComponentActivity() {
    companion object {
        const val ACTION_OPEN_COMPANION_PANE: String = "app.linkpoint.viewer.action.OPEN_COMPANION_PANE"
        const val EXTRA_PANE_KEY: String = "app.linkpoint.viewer.extra.COMPANION_PANE_KEY"
        const val EXTRA_DOCK_BACK_PANE_KEY: String = "app.linkpoint.viewer.extra.DOCK_BACK_PANE_KEY"

        fun parsePaneFromIntent(intent: Intent?): SplitCockpitPane {
            val raw = intent?.getStringExtra(EXTRA_PANE_KEY)?.trim()
            if (!raw.isNullOrEmpty()) {
                SplitCockpitPane.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }?.let { return it }
            }
            val uriSegment = intent?.data?.lastPathSegment?.trim()
            if (!uriSegment.isNullOrEmpty()) {
                SplitCockpitPane.entries.firstOrNull { it.name.equals(uriSegment, ignoreCase = true) }?.let { return it }
            }
            return SplitCockpitPane.CHAT
        }
    }

    private val windowToken = Any()
    private val paneState = mutableStateOf(SplitCockpitPane.CHAT)
    private val hostState = mutableStateOf<ViewerHost?>(null)
    private var serviceBound = false
    private var isActivityStarted = false
    private var registeredHost: ViewerHost? = null
    private var registeredPaneKey: String? = null
    private var audioSurfaceHost: ViewerHost? = null
    private var screenCaptureProtectionBridge: ScreenCaptureProtectionBridge? = null
    private var screenRecordingActive = false
    private var screenCaptureHost: ViewerHost? = null

    internal var rootWindowInsetsProvider: () -> WindowInsetsCompat? = {
        window?.decorView?.let(ViewCompat::getRootWindowInsets)
    }

    private val viewerServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? ViewerService.LocalBinder ?: return
            binder.resolveViewerHost()?.let {
                hostState.value = it
                syncCompanionWindowRegistration()
                syncCompanionAudioSurface()
                syncScreenRecordingState()
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            serviceBound = false
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocaleController.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableTransparentEdgeToEdge()
        paneState.value = parsePaneFromIntent(intent)
        hostState.value = resolveApplicationHost()
        updateTaskLabel(paneState.value)
        syncCompanionWindowRegistration()
        screenCaptureProtectionBridge = ScreenCaptureProtectionBridge(
            activity = this,
            onScreenCaptured = {
                hostState.value?.onScreenCaptured()
            },
            onScreenRecordingStateChanged = { active ->
                screenRecordingActive = active
                syncScreenRecordingState()
            },
        )
        observeAppLanguageChanges()
        installKeyInterceptingWindowCallback()

        setContent {
            CompanionPaneActivityContent(
                host = hostState.value,
                pane = paneState.value,
                onOpenInMainApp = ::openMainApp,
                onDockBack = ::dockBackToMainActivity,
                onCloseWindow = ::closeCompanionWindow,
            )
        }
    }

    override fun onStart() {
        super.onStart()
        isActivityStarted = true
        val bound = runCatching {
            bindService(Intent(this, ViewerService::class.java), viewerServiceConnection, 0)
        }.getOrDefault(false)
        serviceBound = bound
        if (hostState.value == null) {
            hostState.value = resolveApplicationHost()
        }
        syncCompanionWindowRegistration()
        screenCaptureProtectionBridge?.register()
        syncCompanionAudioSurface()
        syncScreenRecordingState()
    }

    override fun onStop() {
        isActivityStarted = false
        screenCaptureProtectionBridge?.unregister()
        clearScreenRecordingState()
        unregisterCompanionAudioSurface()
        if (serviceBound) {
            val _ = runCatching { unbindService(viewerServiceConnection) }
            serviceBound = false
        }
        if (isFinishing) {
            unregisterCompanionWindow()
        }
        super.onStop()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshWindowBackgroundForConfigChange()
        hostState.value?.displayPowerMonitor?.refresh()
    }

    override fun onDestroy() {
        unregisterCompanionWindow()
        screenCaptureProtectionBridge?.unregister()
        screenCaptureProtectionBridge = null
        clearScreenRecordingState()
        unregisterCompanionAudioSurface()
        if (serviceBound) {
            val _ = runCatching { unbindService(viewerServiceConnection) }
            serviceBound = false
        }
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val parsed = parsePaneFromIntent(intent)
        if (parsed != paneState.value) {
            paneState.value = parsed
            updateTaskLabel(parsed)
            syncCompanionWindowRegistration()
        }
    }

    private fun observeAppLanguageChanges() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
        lifecycleScope.launch {
            snapshotFlow { hostState.value }
                .filterNotNull()
                .distinctUntilChanged()
                .collectLatest { host ->
                    host.appLanguageTag.drop(1).collect {
                        recreate()
                    }
                }
        }
    }

    private fun updateTaskLabel(pane: SplitCockpitPane) {
        val label = "${getString(R.string.app_name)} — ${getString(pane.labelRes)}"
        title = label
        val _ = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                setTaskDescription(ActivityManager.TaskDescription.Builder().setLabel(label).build())
            } else {
                @Suppress("DEPRECATION")
                setTaskDescription(ActivityManager.TaskDescription(label))
            }
        }
    }

    private fun syncCompanionWindowRegistration() {
        val host = hostState.value
        val nextKey = paneState.value.name
        if (registeredHost != null && (registeredHost !== host || registeredPaneKey != nextKey)) {
            unregisterCompanionWindow()
        }
        if (host == null || isFinishing || isDestroyed) return
        host.companionWindowRegistry.registerWindow(
            paneKey = nextKey,
            token = windowToken,
            bringToFront = ::bringWindowToFront,
            close = {
                runOnUiThread {
                    closeCompanionWindow()
                }
            },
        )
        registeredHost = host
        registeredPaneKey = nextKey
    }

    private fun unregisterCompanionWindow() {
        val host = registeredHost
        val key = registeredPaneKey
        if (host != null && key != null) {
            host.companionWindowRegistry.unregisterWindow(key, windowToken)
        }
        registeredHost = null
        registeredPaneKey = null
    }

    private fun bringWindowToFront(): Boolean {
        if (isFinishing || isDestroyed) return false
        val am = getSystemService(ActivityManager::class.java)
        val movedTask = runCatching {
            if (am != null && taskId != -1) {
                am.moveTaskToFront(taskId, 0)
                true
            } else {
                false
            }
        }.getOrDefault(false)
        if (movedTask) return true
        return runCatching {
            val reorderIntent = Intent(this, CompanionPaneActivity::class.java).apply {
                action = ACTION_OPEN_COMPANION_PANE
                putExtra(EXTRA_PANE_KEY, paneState.value.name)
                flags = Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            startActivity(reorderIntent)
            true
        }.getOrDefault(false)
    }

    private fun dockBackToMainActivity(host: ViewerHost, pane: SplitCockpitPane) {
        val _ = host.companionWindowRegistry.requestDockBack(pane.name)
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_DOCK_BACK_PANE_KEY, pane.name)
        }
        val _ = runCatching { startActivity(launchIntent) }
        closeCompanionWindow()
    }

    private fun openMainApp() {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val _ = runCatching { startActivity(launchIntent) }
    }

    private fun closeCompanionWindow() {
        unregisterCompanionWindow()
        if (!isFinishing && !isDestroyed) {
            finishAndRemoveTask()
        }
    }

    private fun syncCompanionAudioSurface() {
        val host = hostState.value
        if (audioSurfaceHost != null && audioSurfaceHost !== host) {
            audioSurfaceHost?.onBubbleWindowStopped(windowToken)
            audioSurfaceHost = null
        }
        if (!isActivityStarted || host == null) {
            unregisterCompanionAudioSurface()
            return
        }
        if (audioSurfaceHost !== host) {
            host.onBubbleWindowStarted(windowToken)
            audioSurfaceHost = host
        }
    }

    private fun unregisterCompanionAudioSurface() {
        audioSurfaceHost?.onBubbleWindowStopped(windowToken)
        audioSurfaceHost = null
    }

    private fun syncScreenRecordingState() {
        val host = hostState.value
        if (screenCaptureHost != null && screenCaptureHost !== host) {
            screenCaptureHost?.onScreenRecordingStateChanged(windowToken, false)
            screenCaptureHost = null
        }
        if (!isActivityStarted) {
            clearScreenRecordingState()
            return
        }
        if (host == null) return
        host.onScreenRecordingStateChanged(windowToken, screenRecordingActive)
        screenCaptureHost = if (screenRecordingActive) host else null
    }

    private fun clearScreenRecordingState() {
        screenRecordingActive = false
        screenCaptureHost?.onScreenRecordingStateChanged(windowToken, false)
        screenCaptureHost = null
    }

    private fun isImeVisible(): Boolean = rootWindowInsetsProvider()?.isVisible(WindowInsetsCompat.Type.ime()) == true

    private fun installKeyInterceptingWindowCallback() {
        val baseCallback = window.callback ?: return
        window.callback = wrapKeyInterceptingWindowCallback(baseCallback = baseCallback) { event ->
            val host = hostState.value ?: return@wrapKeyInterceptingWindowCallback false
            dispatchSoftKeyIfEligible(
                event = event,
                softKeyHost = host.softKeyHost,
                worldInput = host.worldInput,
                currentFocus = currentFocus,
                isImeVisible = isImeVisible(),
            )
        }
    }

    private fun resolveApplicationHost(): ViewerHost? = (application as? LinkpointApp)?.hostOrNull
}
