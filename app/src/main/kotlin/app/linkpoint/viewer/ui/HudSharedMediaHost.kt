package app.linkpoint.viewer.ui

import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.audio.MediaFilterSource
import app.linkpoint.viewer.media.HudSharedMediaWebViewProducer
import app.linkpoint.viewer.media.SharedMediaPowerMode
import app.linkpoint.viewer.media.resolveSharedMediaPowerMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop

internal class NonInteractiveOffscreenWebViewHost(
    context: Context,
) : FrameLayout(context) {
    init {
        visibility = View.VISIBLE
        alpha = 0f
        clipChildren = false
        clipToPadding = false
        descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        isFocusable = false
        isFocusableInTouchMode = false
        isClickable = false
        isLongClickable = false
    }

    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean = false

    override fun dispatchHoverEvent(event: MotionEvent?): Boolean = false

    override fun dispatchGenericMotionEvent(event: MotionEvent?): Boolean = false
}

@Composable
internal fun HudSharedMediaOffscreenHost(
    onHostChanged: (ViewGroup) -> Unit,
    onHostReleased: (ViewGroup) -> Unit,
    modifier: Modifier = Modifier,
) {
    AndroidView(
        factory = { c ->
            NonInteractiveOffscreenWebViewHost(c).also { hostView ->
                onHostChanged(hostView)
            }
        },
        onRelease = { hostView ->
            onHostReleased(hostView)
        },
        modifier = modifier.size(1.dp),
    )
}

@Composable
internal fun WorldScreenState.HudSharedMediaProducerEffect(
    hostContainer: ViewGroup?,
) {
    val activeGridCacheKey by host.activeGridCacheKey.collectAsStateWithLifecycle()
    val appLanguageTag by host.appLanguageTag.collectAsStateWithLifecycle()
    val cellularDataSaverActive by host.cellularDataSaverActive.collectAsStateWithLifecycle()
    val powerMode = resolveSharedMediaPowerMode(
        deviceTier = deviceTier,
        effectiveBatterySaver = effectiveBatterySaver,
        thermalProtectionActive = thermalProtectionActive,
        severeThermalActive = severeThermalActive,
        cellularDataSaverActive = cellularDataSaverActive,
    )
    val latestLanguageTag by rememberUpdatedState(appLanguageTag)
    val latestMediaFilterEnabled by rememberUpdatedState(audioSettings.mediaFilterEnabled)
    val latestMediaOn by rememberUpdatedState(audioSettings.mediaOn)
    val latestPowerMode by rememberUpdatedState(powerMode)
    val producer = remember(ctx, host, activeGridCacheKey, hostContainer) {
        hostContainer?.let { container ->
            HudSharedMediaWebViewProducer.createAndroid(
                context = ctx,
                session = host.session,
                deviceTierProvider = { host.deviceTier },
                hostContainer = container,
                webViewStorage = host.webViewStorage,
                gridCacheKeyProvider = { activeGridCacheKey },
                appLanguageTagProvider = { latestLanguageTag },
                domainFilterCheck = { url ->
                    host.mediaDomainFilterStore.evaluateUrl(
                        url = url,
                        filterEnabled = latestMediaFilterEnabled,
                    )
                },
                onDomainPromptRequired = { url ->
                    val _ = host.mediaDomainFilterStore.requestPrompt(
                        url = url,
                        source = MediaFilterSource.SHARED_MEDIA,
                    )
                },
                referencePositionProvider = {
                    host.currentCameraEyePosition() ?: host.session.agentPosition.value
                },
                mediaEnabledProvider = { latestMediaOn },
                powerModeProvider = { latestPowerMode },
            )
        }
    }
    DisposableEffect(producer) {
        onDispose {
            producer?.dispose()
        }
    }
    LaunchedEffect(producer, host) {
        val activeProducer = producer ?: return@LaunchedEffect
        host.sharedMediaTrimEvent.drop(1).collect { event ->
            activeProducer.trimMemory(event.tier)
        }
    }
    LaunchedEffect(producer, isActive, isLifecycleResumed, audioSettings.mediaOn, powerMode) {
        val activeProducer = producer ?: return@LaunchedEffect
        if (!isActive ||
            !isLifecycleResumed ||
            !audioSettings.mediaOn ||
            powerMode == SharedMediaPowerMode.PAUSED
        ) {
            activeProducer.clear()
            return@LaunchedEffect
        }
        while (true) {
            val _ = activeProducer.pollAndProduce()
            delay(activeProducer.currentCaptureIntervalMs(lowPriority = false))
        }
    }
}
