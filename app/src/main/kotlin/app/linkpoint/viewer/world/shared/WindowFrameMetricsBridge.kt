package app.linkpoint.viewer.world.shared

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Handler
import android.os.HandlerThread
import android.view.FrameMetrics
import android.view.View
import android.view.Window

/**
 * Bridges Android's `Window.OnFrameMetricsAvailableListener` (API 24+, natively supported on
 * `minSdk = 29`) into [FramePacingTelemetry] on a dedicated background [HandlerThread].
 *
 * Resolves the host [Window] from the attached [View]'s [Context] chain and unregisters cleanly
 * on [stop] and [destroy]. When no [Activity] window is available (e.g., headless tests or
 * non-Activity contexts), this bridge is a safe no-op and [FramePacingTelemetry] falls back
 * automatically to [SharedFramePacingCoordinator] timestamps.
 */
internal class WindowFrameMetricsBridge(
    private val telemetry: FramePacingTelemetry,
    private val targetFpsProvider: () -> Float,
    private val clockNs: () -> Long = System::nanoTime,
) {
    private var attachedView: View? = null
    private var started = false
    private var registeredWindow: Window? = null
    private var handlerThread: HandlerThread? = null
    private var callbackHandler: Handler? = null

    private val listener = Window.OnFrameMetricsAvailableListener { _, frameMetrics, _ ->
        val totalNs = frameMetrics.getMetric(FrameMetrics.TOTAL_DURATION)
        val uiToSwapNs = computeUiToSwapNanos(frameMetrics)
        telemetry.recordFrameMetricsSample(
            totalDurationNanos = totalNs,
            uiToSwapNanos = uiToSwapNs,
            targetFps = targetFpsProvider(),
            nowNanos = clockNs(),
        )
    }

    fun attach(view: View) {
        if (attachedView === view) {
            if (started && registeredWindow == null) {
                registerIfPossible()
            }
            return
        }
        unregister()
        attachedView = view
        if (started) {
            registerIfPossible()
        }
    }

    fun start(view: View? = attachedView) {
        if (view != null) {
            attachedView = view
        }
        started = true
        registerIfPossible()
    }

    fun stop() {
        started = false
        unregister()
    }

    fun destroy() {
        started = false
        unregister()
        attachedView = null
        callbackHandler = null
        handlerThread?.quitSafely()
        handlerThread = null
    }

    private fun registerIfPossible() {
        val window = attachedView?.context?.let(::findHostWindow) ?: return
        if (registeredWindow === window) return
        unregister()
        val handler = ensureHandler()
        val registered = runCatching {
            window.addOnFrameMetricsAvailableListener(listener, handler)
            true
        }.getOrDefault(false)
        if (registered) {
            registeredWindow = window
        }
    }

    private fun unregister() {
        val window = registeredWindow ?: return
        registeredWindow = null
        val _ = runCatching {
            window.removeOnFrameMetricsAvailableListener(listener)
        }
    }

    private fun ensureHandler(): Handler {
        callbackHandler?.let { return it }
        val thread = HandlerThread("linkpoint-frame-metrics").apply { start() }
        val handler = Handler(thread.looper)
        handlerThread = thread
        callbackHandler = handler
        return handler
    }

    companion object {
        internal fun findHostWindow(context: Context): Window? {
            var current: Context? = context
            var depth = 0
            while (current != null && depth < 16) {
                if (current is Activity) return current.window
                current = (current as? ContextWrapper)?.baseContext
                depth++
            }
            return null
        }

        internal fun computeUiToSwapNanos(metrics: FrameMetrics): Long {
            val input = metrics.getMetric(FrameMetrics.INPUT_HANDLING_DURATION).coerceAtLeast(0L)
            val anim = metrics.getMetric(FrameMetrics.ANIMATION_DURATION).coerceAtLeast(0L)
            val layout = metrics.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION).coerceAtLeast(0L)
            val draw = metrics.getMetric(FrameMetrics.DRAW_DURATION).coerceAtLeast(0L)
            val sync = metrics.getMetric(FrameMetrics.SYNC_DURATION).coerceAtLeast(0L)
            val commandIssue = metrics.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION).coerceAtLeast(0L)
            val swap = metrics.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION).coerceAtLeast(0L)
            return input + anim + layout + draw + sync + commandIssue + swap
        }
    }
}
