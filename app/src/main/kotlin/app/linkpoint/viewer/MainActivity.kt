package app.linkpoint.viewer

import android.Manifest
import android.hardware.input.InputManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.Menu
import android.view.MotionEvent
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import app.linkpoint.viewer.widgets.PresenceWidgetDeepLink
import app.linkpoint.viewer.widgets.PresenceWidgetDestination
import app.linkpoint.viewer.ui.LinkpointApp as Root

class MainActivity :
    ComponentActivity(),
    InputManager.InputDeviceListener {
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private lateinit var host: ViewerHost
    private var voiceCallAcceptCoordinator: IncomingVoiceCallAcceptCoordinator? = null
    private var inputManager: InputManager? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Leave the splash starting theme before any content is inflated.
        setTheme(R.style.Theme_Linkpoint)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 33) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        host = (application as app.linkpoint.viewer.LinkpointApp).host
        ensureVoiceCallAcceptCoordinator(host)
        installKeyInterceptingWindowCallback()
        inputManager = getSystemService(InputManager::class.java)
        inputManager?.registerInputDeviceListener(this, null)
        host.worldInput.refreshConnectedGamepads()
        if (savedInstanceState == null) {
            handleIncomingIntent(host, intent)
        }
        setContent { Root(host) }
    }

    override fun onStart() {
        super.onStart()
        if (::host.isInitialized) {
            host.onActivityStarted()
            ensureVoiceCallAcceptCoordinator(host).onActivityStarted()
        }
    }

    override fun onStop() {
        // Session stays alive in ViewerService; IMs/groups/local chat/alerts notify from there and
        // AgentPause throttles background simulator traffic after ~10s with no visible activities.
        voiceCallAcceptCoordinator?.onActivityStopped()
        if (::host.isInitialized) host.onActivityStopped()
        super.onStop()
    }

    override fun onDestroy() {
        inputManager?.unregisterInputDeviceListener(this)
        super.onDestroy()
    }

    override fun onInputDeviceAdded(deviceId: Int) {
        if (::host.isInitialized) host.worldInput.refreshConnectedGamepads()
    }

    override fun onInputDeviceRemoved(deviceId: Int) {
        if (::host.isInitialized) handleInputDeviceRemoved(host.worldInput)
    }

    override fun onInputDeviceChanged(deviceId: Int) {
        if (::host.isInitialized) host.worldInput.refreshConnectedGamepads()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (::host.isInitialized) handleWindowFocusChanged(hasFocus, host.worldInput)
    }

    private fun installKeyInterceptingWindowCallback() {
        val baseCallback = window.callback ?: return
        window.callback = wrapKeyInterceptingWindowCallback(baseCallback) { event ->
            if (!::host.isInitialized) return@wrapKeyInterceptingWindowCallback false
            if (host.worldInput.onKeyEvent(event)) return@wrapKeyInterceptingWindowCallback true
            host.worldInput.tryConsumeGlobalAction(
                event = event,
                targetAction = app.linkpoint.viewer.input.WorldAction.TOGGLE_MASTER_MUTE,
                onTriggered = host::toggleMasterMute,
            )
        }
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (::host.isInitialized && host.worldInput.onGenericMotionEvent(event)) return true
        return super.dispatchGenericMotionEvent(event)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val h = if (::host.isInitialized) host else (application as app.linkpoint.viewer.LinkpointApp).host
        handleIncomingIntent(h, intent)
    }

    private fun ensureVoiceCallAcceptCoordinator(host: ViewerHost): IncomingVoiceCallAcceptCoordinator = voiceCallAcceptCoordinator ?: IncomingVoiceCallAcceptCoordinator(
        dismissIncomingNotification = {
            app.linkpoint.viewer.voice.VoiceCallNotifications.dismissIncomingCall(this)
        },
        openVoiceCallUi = { host.openVoiceCallUi() },
        acceptIncomingVoiceCall = { callId -> host.acceptIncomingVoiceCall(callId) },
    ).also { voiceCallAcceptCoordinator = it }

    private fun handleIncomingIntent(host: ViewerHost, intent: android.content.Intent?) {
        if (intent == null) return
        if (BuildConfig.DEBUG) handleDebugIntent(host, intent)
        if (intent.action == app.linkpoint.viewer.voice.VoiceCallNotifications.ACTION_ACCEPT_INCOMING_CALL) {
            val callId = intent.getStringExtra(app.linkpoint.viewer.voice.VoiceCallNotifications.EXTRA_CALL_ID)
            intent.action = null
            intent.removeExtra(app.linkpoint.viewer.voice.VoiceCallNotifications.EXTRA_CALL_ID)
            ensureVoiceCallAcceptCoordinator(host).onAcceptIntent(callId)
            return
        }
        if (intent.action == app.linkpoint.viewer.voice.VoiceCallNotifications.ACTION_OPEN_VOICE_UI ||
            intent.getBooleanExtra(app.linkpoint.viewer.voice.VoiceCallNotifications.EXTRA_OPEN_VOICE_UI, false)
        ) {
            host.openVoiceCallUi()
            return
        }
        PresenceWidgetDeepLink.parseFromIntent(intent)?.let { destination ->
            PresenceWidgetDeepLink.clearFromIntent(intent)
            if (destination == PresenceWidgetDestination.PEOPLE) {
                host.peopleHubTab.value = app.linkpoint.viewer.ui.PeopleHubTab.FRIENDS
            }
            host.requestAppNavigation(tab = destination.tabName)
            return
        }
        NotificationDeepLink.parseFromIntent(intent)?.let { deepLink ->
            NotificationDeepLink.clearFromIntent(intent)
            host.handleNotificationDeepLink(deepLink)
        }
        if (intent.action == android.content.Intent.ACTION_VIEW) {
            intent.dataString?.let { host.handleExternalSlurl(it) }
        }
    }

    /**
     * Debug builds can be driven from adb for smoke tests:
     * `am start -n app.linkpoint.viewer/.MainActivity --es debug_grid mock --es debug_name "Mock Resident" --es debug_password pw --es debug_tab WORLD`
     */
    private fun handleDebugIntent(host: ViewerHost, i: android.content.Intent) {
        i.getStringExtra("debug_palette")?.let { host.setPalette(it) }
        i.getStringExtra("debug_layout")?.let { host.setLayout(it) }
        i.getStringExtra("debug_tab")?.let { rawTab ->
            if (rawTab.equals("RADAR", ignoreCase = true)) {
                host.peopleHubTab.value = app.linkpoint.viewer.ui.PeopleHubTab.NEARBY
                host.debugTab.value = "PEOPLE"
            } else {
                host.debugTab.value = rawTab
            }
        }
        val grid = i.getStringExtra("debug_grid") ?: return
        host.login(
            app.linkpoint.core.login.Grid.byKey(grid),
            i.getStringExtra("debug_name") ?: return,
            i.getStringExtra("debug_password") ?: return,
            false,
            "last",
            "",
        )
    }
}

internal class IncomingVoiceCallAcceptCoordinator(
    private val dismissIncomingNotification: () -> Unit,
    private val openVoiceCallUi: () -> Unit,
    private val acceptIncomingVoiceCall: (callId: String?) -> Unit,
) {
    private var started: Boolean = false
    private var hasPendingAccept: Boolean = false
    private var pendingCallId: String? = null

    fun onAcceptIntent(callId: String?) {
        dismissIncomingNotification()
        openVoiceCallUi()
        if (started) {
            acceptIncomingVoiceCall(callId)
        } else {
            hasPendingAccept = true
            pendingCallId = callId
        }
    }

    fun onActivityStarted() {
        started = true
        if (hasPendingAccept) {
            val callId = pendingCallId
            hasPendingAccept = false
            pendingCallId = null
            acceptIncomingVoiceCall(callId)
        }
    }

    fun onActivityStopped() {
        started = false
    }
}

internal fun handleInputDeviceRemoved(worldInput: app.linkpoint.viewer.input.WorldInputController) {
    worldInput.refreshConnectedGamepads()
    worldInput.clearHeld()
}

internal fun handleWindowFocusChanged(
    hasFocus: Boolean,
    worldInput: app.linkpoint.viewer.input.WorldInputController,
) {
    if (!hasFocus) {
        worldInput.clearHeld()
    }
}

internal fun wrapKeyInterceptingWindowCallback(
    baseCallback: Window.Callback,
    onKeyEvent: (KeyEvent) -> Boolean,
): Window.Callback = object : Window.Callback by baseCallback {
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (onKeyEvent(event)) return true
        return baseCallback.dispatchKeyEvent(event)
    }

    override fun onPointerCaptureChanged(hasCapture: Boolean) {
        baseCallback.onPointerCaptureChanged(hasCapture)
    }

    override fun onProvideKeyboardShortcuts(
        data: MutableList<KeyboardShortcutGroup>?,
        menu: Menu?,
        deviceId: Int,
    ) {
        baseCallback.onProvideKeyboardShortcuts(data, menu, deviceId)
    }
}
