package app.linkpoint.viewer

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import app.linkpoint.viewer.data.hapticFeedbackEnabled
import app.linkpoint.viewer.data.reduceMotionEnabled
import app.linkpoint.viewer.locale.AppLanguages
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.UiEffectsPolicy
import app.linkpoint.viewer.theme.enableTransparentEdgeToEdge
import app.linkpoint.viewer.theme.refreshWindowBackgroundForConfigChange
import app.linkpoint.viewer.ui.BubbleChatPanel
import app.linkpoint.viewer.ui.LocalKeypadMode
import app.linkpoint.viewer.ui.LocalSoftKeyRegistry
import app.linkpoint.viewer.ui.NonShellSoftKeyBarHost
import app.linkpoint.viewer.ui.SoftKeyHost
import app.linkpoint.viewer.ui.components.LocalHapticsEnabled
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.LocalWorldInputController
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.dispatchSoftKeyIfEligible
import app.linkpoint.viewer.ui.rememberEffectiveImeVisible
import app.linkpoint.viewer.ui.rememberKeypadMode
import app.linkpoint.viewer.ui.safeAreaChromePadding
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import app.linkpoint.feature.social.R as FeatureSocialR

/**
 * Lightweight, embeddable floating chat bubble activity for Android 11+ (API 30+).
 *
 * Binds to the running [ViewerService] and renders [BubbleChatPanel] directly against [ViewerHost]
 * so residents can read and reply to Private IM and Group Chat threads over other apps without
 * launching [MainActivity] or waking the 3D Filament surface.
 */
class BubbleChatActivity : ComponentActivity() {
    private val bubbleToken = Any()
    private val deepLinkState = mutableStateOf<NotificationDeepLink?>(null)
    private val deepLinkVersionState = mutableIntStateOf(0)
    private val hostState = mutableStateOf<ViewerHost?>(null)
    private var serviceBound = false
    private var isActivityStarted = false
    private var activeConversationKey: String? = null
    private var registeredHost: ViewerHost? = null
    private var audioSurfaceHost: ViewerHost? = null
    private var screenCaptureProtectionBridge: ScreenCaptureProtectionBridge? = null
    private var screenRecordingActive = false
    private var screenCaptureHost: ViewerHost? = null

    internal val softKeyHost = SoftKeyHost(
        isInterceptBlocked = { hostState.value?.worldInput?.captureListener != null },
        isExternalTextInputFocused = { hostState.value?.worldInput?.textInputFocused == true },
        externalTextInputFocusedFlowProvider = { hostState.value?.worldInput?.textInputFocusedState },
    )

    private val viewerServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? ViewerService.LocalBinder ?: return
            binder.resolveViewerHost()?.let {
                hostState.value = it
                syncBubbleAudioSurface()
                syncOpenBubbleConversation()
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
        val parsedDeepLink = NotificationDeepLink.parseFromIntent(intent)
        deepLinkState.value = parsedDeepLink
        activeConversationKey = BackgroundNotificationManager.conversationKeyFor(parsedDeepLink)
        hostState.value = resolveApplicationHost()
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
            val host = hostState.value
            val deepLink = deepLinkState.value
            val deepLinkVersion = deepLinkVersionState.intValue
            val appLanguageTag = if (host != null) {
                host.appLanguageTag.collectAsStateWithLifecycle().value
            } else {
                remember { AppLocaleController.readActiveTag(this@BubbleChatActivity) }
            }
            val systemLayoutDirection = LocalLayoutDirection.current
            val resolvedLayoutDirection = remember(appLanguageTag, systemLayoutDirection) {
                if (appLanguageTag.isBlank()) {
                    systemLayoutDirection
                } else if (AppLanguages.isRtl(appLanguageTag)) {
                    LayoutDirection.Rtl
                } else {
                    LayoutDirection.Ltr
                }
            }
            if (host == null) {
                val fallbackUiEffects = remember {
                    UiEffectsPolicy.resolve(
                        crtPreference = null,
                        glassPreference = null,
                        hardwareTier = UiEffectsPolicy.detectHardwareTier(this@BubbleChatActivity),
                    )
                }
                val fallbackKeypadMode = rememberKeypadMode()
                CompositionLocalProvider(
                    LocalLayoutDirection provides resolvedLayoutDirection,
                    LocalKeypadMode provides fallbackKeypadMode,
                ) {
                    LinkpointTheme(
                        palette = Palettes.byKey(""),
                        crtEffectsEnabled = fallbackUiEffects.crtEffectsEnabled,
                        glassEffectsEnabled = fallbackUiEffects.glassEffectsEnabled,
                        decorativeMotionAllowed = fallbackUiEffects.decorativeAnimationsEnabled,
                        uiEffectsState = fallbackUiEffects,
                    ) {
                        Surface(
                            modifier = Modifier.fillMaxSize(),
                            color = MaterialTheme.colorScheme.background,
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .safeAreaChromePadding()
                                    .imePadding()
                                    .padding(24.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text = stringResource(R.string.bubble_chat_unavailable),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                ThemedButton(onClick = { openInMainApp(deepLink) }) {
                                    Text(stringResource(FeatureSocialR.string.bubble_chat_open_in_app))
                                }
                            }
                        }
                    }
                }
            } else {
                LaunchedEffect(host) {
                    host.displayPowerMonitor.refresh()
                }
                val paletteKey by host.palette.collectAsStateWithLifecycle()
                val layoutKey by host.layout.collectAsStateWithLifecycle()
                val hapticsEnabled by host.hapticFeedbackEnabled.collectAsStateWithLifecycle()
                val reduceMotionEnabled by host.reduceMotionEnabled.collectAsStateWithLifecycle()
                val crtEffectsEnabled by host.crtEffectsEnabled.collectAsStateWithLifecycle()
                val glassEffectsEnabled by host.glassEffectsEnabled.collectAsStateWithLifecycle()
                val displayTelemetry by host.displayPowerMonitor.telemetry.collectAsStateWithLifecycle()
                val activePack = LayoutPacks.byKey(layoutKey)
                val uiEffects = remember(
                    crtEffectsEnabled,
                    glassEffectsEnabled,
                    host.prefs.hardwareTier,
                    displayTelemetry.powerState,
                    reduceMotionEnabled,
                    activePack.motionProfile,
                ) {
                    UiEffectsPolicy.resolve(
                        crtPreference = crtEffectsEnabled,
                        glassPreference = glassEffectsEnabled,
                        hardwareTier = host.prefs.hardwareTier,
                        powerState = displayTelemetry.powerState,
                        reducedMotion = reduceMotionEnabled,
                        motionProfile = activePack.motionProfile,
                    )
                }
                val largeTypeEnabled by host.largeTypeEnabled.collectAsStateWithLifecycle()
                val compactDensityEnabled by host.compactDensityEnabled.collectAsStateWithLifecycle()
                val keypadModeOverride by host.keypadModeOverride.collectAsStateWithLifecycle()
                val keypadMode = rememberKeypadMode(developerOverride = keypadModeOverride)
                val uiAudioFeedback = remember(host, activePack.navChrome) {
                    { sound: UiInteractionSound ->
                        host.uiSounds.playInteraction(sound, activePack.navChrome)
                    }
                }

                CompositionLocalProvider(
                    LocalHapticsEnabled provides hapticsEnabled,
                    LocalUiAudioFeedback provides uiAudioFeedback,
                    LocalReduceMotionPreference provides reduceMotionEnabled,
                    LocalLayoutDirection provides resolvedLayoutDirection,
                    LocalKeypadMode provides keypadMode,
                    LocalSoftKeyRegistry provides softKeyHost,
                    LocalWorldInputController provides host.worldInput,
                ) {
                    LinkpointTheme(
                        palette = Palettes.byKey(paletteKey),
                        layout = activePack,
                        crtEffectsEnabled = crtEffectsEnabled,
                        glassEffectsEnabled = uiEffects.glassEffectsEnabled,
                        decorativeMotionAllowed = uiEffects.decorativeAnimationsEnabled,
                        largeTypeEnabled = largeTypeEnabled,
                        compactDensityEnabled = compactDensityEnabled,
                        uiEffectsState = uiEffects,
                    ) {
                        Surface(
                            modifier = Modifier.fillMaxSize(),
                            color = MaterialTheme.colorScheme.background,
                        ) {
                            NonShellSoftKeyBarHost {
                                val showSoftKeyBar = LocalKeypadMode.current.isKeypadActive && !rememberEffectiveImeVisible()
                                val contentSafeAreaModifier = if (showSoftKeyBar) {
                                    Modifier.safeAreaChromePadding(
                                        WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
                                    )
                                } else {
                                    Modifier.safeAreaChromePadding()
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .then(contentSafeAreaModifier)
                                        .imePadding(),
                                ) {
                                    BubbleChatPanel(
                                        host = host,
                                        deepLink = deepLink,
                                        deepLinkVersion = deepLinkVersion,
                                        onOpenInFullApp = ::openInMainApp,
                                        onClose = ::finish,
                                        onActiveConversationChanged = { conversationKey ->
                                            activeConversationKey = conversationKey
                                            syncOpenBubbleConversation()
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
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
        screenCaptureProtectionBridge?.register()
        syncBubbleAudioSurface()
        syncOpenBubbleConversation()
        syncScreenRecordingState()
    }

    override fun onStop() {
        isActivityStarted = false
        screenCaptureProtectionBridge?.unregister()
        clearScreenRecordingState()
        unregisterOpenBubbleConversation()
        unregisterBubbleAudioSurface()
        if (serviceBound) {
            val _ = runCatching { unbindService(viewerServiceConnection) }
            serviceBound = false
        }
        super.onStop()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshWindowBackgroundForConfigChange()
        hostState.value?.displayPowerMonitor?.refresh()
    }

    override fun onDestroy() {
        softKeyHost.clear()
        screenCaptureProtectionBridge?.unregister()
        screenCaptureProtectionBridge = null
        clearScreenRecordingState()
        unregisterBubbleAudioSurface()
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        NotificationDeepLink.parseFromIntent(intent)?.let { parsed ->
            deepLinkState.value = parsed
            deepLinkVersionState.intValue += 1
            activeConversationKey = BackgroundNotificationManager.conversationKeyFor(parsed)
            syncOpenBubbleConversation()
        }
    }

    private fun syncOpenBubbleConversation() {
        val host = hostState.value
        val key = activeConversationKey
        if (registeredHost != null && registeredHost !== host) {
            registeredHost?.backgroundNotifications?.unregisterOpenBubbleConversation(bubbleToken)
            registeredHost = null
        }
        if (!isActivityStarted || host == null || key == null) {
            unregisterOpenBubbleConversation()
            return
        }
        host.backgroundNotifications.registerOpenBubbleConversation(bubbleToken, key)
        registeredHost = host
    }

    private fun unregisterOpenBubbleConversation() {
        registeredHost?.backgroundNotifications?.unregisterOpenBubbleConversation(bubbleToken)
        registeredHost = null
    }

    private fun syncBubbleAudioSurface() {
        val host = hostState.value
        if (audioSurfaceHost != null && audioSurfaceHost !== host) {
            audioSurfaceHost?.onBubbleWindowStopped(bubbleToken)
            audioSurfaceHost = null
        }
        if (!isActivityStarted || host == null) {
            unregisterBubbleAudioSurface()
            return
        }
        if (audioSurfaceHost !== host) {
            host.onBubbleWindowStarted(bubbleToken)
            audioSurfaceHost = host
        }
    }

    private fun unregisterBubbleAudioSurface() {
        audioSurfaceHost?.onBubbleWindowStopped(bubbleToken)
        audioSurfaceHost = null
    }

    private fun syncScreenRecordingState() {
        val host = hostState.value
        if (screenCaptureHost != null && screenCaptureHost !== host) {
            screenCaptureHost?.onScreenRecordingStateChanged(bubbleToken, false)
            screenCaptureHost = null
        }
        if (!isActivityStarted) {
            clearScreenRecordingState()
            return
        }
        if (host == null) return
        host.onScreenRecordingStateChanged(bubbleToken, screenRecordingActive)
        screenCaptureHost = if (screenRecordingActive) host else null
    }

    private fun clearScreenRecordingState() {
        screenRecordingActive = false
        screenCaptureHost?.onScreenRecordingStateChanged(bubbleToken, false)
        screenCaptureHost = null
    }

    internal var rootWindowInsetsProvider: () -> WindowInsetsCompat? = {
        window?.decorView?.let(ViewCompat::getRootWindowInsets)
    }

    private fun isImeVisible(): Boolean = isImeVisibleFromWindowInsets(rootWindowInsetsProvider())

    private fun installKeyInterceptingWindowCallback() {
        val baseCallback = window.callback ?: return
        window.callback = wrapKeyInterceptingWindowCallback(baseCallback = baseCallback) { event ->
            val host = hostState.value ?: return@wrapKeyInterceptingWindowCallback false
            val imeVisible = isImeVisible()
            if (imeVisible && event.action != KeyEvent.ACTION_UP) {
                return@wrapKeyInterceptingWindowCallback false
            }
            dispatchSoftKeyIfEligible(
                event = event,
                softKeyHost = softKeyHost,
                worldInput = host.worldInput,
                currentFocus = currentFocus,
                isImeVisible = imeVisible,
            )
        }
    }

    private fun resolveApplicationHost(): ViewerHost? = (application as? LinkpointApp)?.hostOrNull

    private fun openInMainApp(deepLink: NotificationDeepLink?) {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        deepLink?.applyToIntent(launchIntent)
        startActivity(launchIntent)
    }
}
