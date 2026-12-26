package app.linkpoint.viewer.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.core.graphics.createBitmap
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.audio.MediaDomainEvaluation
import app.linkpoint.core.scene.BeaconClassifier
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaImplState
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaPlaybackState
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaPlugin
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.data.GridWebViewStorageManager
import app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge
import java.nio.ByteBuffer
import java.util.UUID
import kotlin.math.sqrt

/** Stable key identifying a single prim face's offscreen Shared Media slot. */
data class HudSharedMediaFaceKey(
    val objectId: UUID,
    val faceIndex: Int,
) : Comparable<HudSharedMediaFaceKey> {
    override fun compareTo(other: HudSharedMediaFaceKey): Int {
        val idCmp = objectId.compareTo(other.objectId)
        return if (idCmp != 0) idCmp else faceIndex.compareTo(other.faceIndex)
    }
}

/**
 * Offscreen rendering surface backing a single Shared Media face (worn HUD, non-HUD attachment,
 * or nearby in-world prim).
 *
 * Abstracted from Android [WebView]/[Bitmap] so lifecycle, pooling, throttling, dimension capping,
 * mute syncing, and queue backpressure can be tested deterministically on the JVM as well as under
 * Robolectric.
 */
interface HudSharedMediaSurface {
    val width: Int
    val height: Int
    val loadedUrl: String?
    val isDestroyed: Boolean

    fun resize(width: Int, height: Int)

    fun loadUrl(url: String)

    /** Applies mute state to the underlying media surface (no-op by default for headless fakes). */
    fun setMuted(muted: Boolean) {}

    /**
     * Captures the current surface contents as top-left-origin row-major RGBA8 bytes
     * (`width * height * 4` bytes), or returns `null` if the surface is destroyed or unavailable.
     */
    fun captureRgba(backgroundColorArgb: Int): ByteArray?

    fun destroy()
}

/**
 * Production offscreen [WebView] surface that draws into a reusable [Bitmap.Config.ARGB_8888]
 * [Bitmap] and extracts RGBA8 bytes for [ViewerSession.submitMediaFrame].
 */
class AndroidOffscreenWebViewSurface(
    private val context: Context,
    initialWidth: Int,
    initialHeight: Int,
    private val hostContainer: ViewGroup? = null,
    private val webViewStorage: GridWebViewStorageManager? = null,
    private val gridCacheKey: String = "",
    private val appLanguageTagProvider: () -> String = { "" },
    private val domainFilterCheck: ((String) -> MediaDomainEvaluation)? = null,
    private val onDomainPromptRequired: ((String) -> Unit)? = null,
    private val onInterceptNavigation: (String) -> Boolean = DEFAULT_INTERCEPT_NAVIGATION,
    private val onRenderProcessGone: () -> Unit = {},
    private val webViewFactory: (Context) -> WebView = MediaAudioHostBridge::createGuardedWebView,
    initialMuted: Boolean = true,
) : HudSharedMediaSurface {
    private var _width: Int = initialWidth.coerceAtLeast(1)
    private var _height: Int = initialHeight.coerceAtLeast(1)
    private var _loadedUrl: String? = null
    private var _destroyed: Boolean = false
    private var _muted: Boolean = initialMuted

    private var webView: WebView? = null
    var reusableBitmap: Bitmap? = null
        private set
    private var canvas: Canvas? = null

    override val width: Int
        get() = _width

    override val height: Int
        get() = _height

    override val loadedUrl: String?
        get() = _loadedUrl

    override val isDestroyed: Boolean
        get() = _destroyed

    val isMuted: Boolean
        get() = _muted

    init {
        val created = webViewFactory(context).apply {
            val _ = webViewStorage?.attachWebView(this, gridCacheKey)
            MediaAudioHostBridge.configureSharedMediaWebView(this)
            MediaAudioHostBridge.applySharedMediaWebViewMute(this, muted = _muted)
            setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_BOUND, true)
            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            isFocusable = false
            isFocusableInTouchMode = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            val effectiveDomainFilterCheck: ((String) -> MediaDomainEvaluation)? =
                if (domainFilterCheck == null && onInterceptNavigation === DEFAULT_INTERCEPT_NAVIGATION) {
                    null
                } else {
                    { candidate ->
                        if (onInterceptNavigation(candidate)) {
                            MediaDomainEvaluation.BLOCKED
                        } else {
                            domainFilterCheck?.invoke(candidate) ?: MediaDomainEvaluation.ALLOWED
                        }
                    }
                }
            webViewClient = MediaAudioHostBridge.createSharedMediaWebViewClient(
                isMutedProvider = { _muted },
                onRenderProcessGoneCallback = { crashedView ->
                    if (crashedView === webView) {
                        destroy()
                        onRenderProcessGone()
                    }
                },
                domainFilterCheck = effectiveDomainFilterCheck,
                onDomainPromptRequired = onDomainPromptRequired,
                onInterceptNavigation = onInterceptNavigation,
            )
            setWillNotDraw(false)
        }
        webView = created
        val initialParams = ViewGroup.LayoutParams(_width, _height)
        created.layoutParams = initialParams
        hostContainer?.addView(created, initialParams)
        val _ = runCatching { created.onResume() }
        layoutWebView(created, _width, _height)
    }

    override fun setMuted(muted: Boolean) {
        if (_destroyed || _muted == muted) return
        _muted = muted
        webView?.let { wv ->
            MediaAudioHostBridge.applySharedMediaWebViewMute(wv, muted = muted)
        }
    }

    override fun resize(width: Int, height: Int) {
        if (_destroyed) return
        val clampedW = width.coerceAtLeast(1)
        val clampedH = height.coerceAtLeast(1)
        if (clampedW == _width && clampedH == _height) return
        _width = clampedW
        _height = clampedH
        webView?.let { wv ->
            val existingParams = wv.layoutParams
            if (existingParams != null) {
                existingParams.width = clampedW
                existingParams.height = clampedH
                wv.layoutParams = existingParams
            } else {
                wv.layoutParams = ViewGroup.LayoutParams(clampedW, clampedH)
            }
            layoutWebView(wv, clampedW, clampedH)
        }
        recycleBitmap()
    }

    override fun loadUrl(url: String) {
        if (_destroyed) return
        val wv = webView ?: return
        if (!MediaAudioHostBridge.isSyntacticallyAllowedSharedMediaUrl(url)) return
        if (onInterceptNavigation(url)) return
        when (domainFilterCheck?.invoke(url)) {
            MediaDomainEvaluation.BLOCKED,
            MediaDomainEvaluation.INVALID_HOST,
            -> return

            MediaDomainEvaluation.PROMPT_REQUIRED -> {
                onDomainPromptRequired?.invoke(url)
                return
            }

            MediaDomainEvaluation.ALLOWED,
            null,
            -> Unit
        }
        val headers = MediaAudioHostBridge.acceptLanguageHeaders(
            context = context,
            explicitLanguageTag = appLanguageTagProvider().takeIf { it.isNotBlank() },
        )
        _loadedUrl = url
        wv.loadUrl(url, headers)
    }

    override fun captureRgba(backgroundColorArgb: Int): ByteArray? {
        if (_destroyed) return null
        val wv = webView ?: return null
        if (hostContainer != null && !wv.isAttachedToWindow) return null
        val w = _width
        val h = _height
        if (w <= 0 || h <= 0) return null
        val bmp = ensureReusableBitmap(w, h) ?: return null
        val drawCanvas = canvas ?: Canvas(bmp).also { canvas = it }
        drawCanvas.drawColor(backgroundColorArgb)
        wv.draw(drawCanvas)
        val rgba = ByteArray(w * h * 4)
        bmp.copyPixelsToBuffer(ByteBuffer.wrap(rgba))
        return rgba
    }

    override fun destroy() {
        if (_destroyed) return
        _destroyed = true
        val wv = webView
        webView = null
        if (wv != null) {
            val _ = runCatching { wv.stopLoading() }
            val _ = runCatching { wv.onPause() }
            val _ = runCatching { wv.loadUrl("about:blank") }
            val _ = runCatching { wv.clearHistory() }
            val _ = runCatching { (wv.parent as? ViewGroup)?.removeView(wv) }
            val _ = runCatching { wv.removeAllViews() }
            val _ = runCatching { wv.destroy() }
            webViewStorage?.detachWebView(wv, gridCacheKey)
        }
        recycleBitmap()
    }

    private fun ensureReusableBitmap(width: Int, height: Int): Bitmap? {
        val existing = reusableBitmap
        if (existing != null && !existing.isRecycled && existing.width == width && existing.height == height) {
            return existing
        }
        recycleBitmap()
        val created = runCatching {
            createBitmap(width, height)
        }.getOrNull() ?: return null
        reusableBitmap = created
        canvas = Canvas(created)
        return created
    }

    private fun recycleBitmap() {
        canvas = null
        val old = reusableBitmap
        reusableBitmap = null
        if (old != null && !old.isRecycled) {
            old.recycle()
        }
    }

    private fun layoutWebView(wv: WebView, width: Int, height: Int) {
        val widthSpec = View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY)
        val heightSpec = View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
        wv.measure(widthSpec, heightSpec)
        wv.layout(0, 0, width, height)
    }

    private companion object {
        val DEFAULT_INTERCEPT_NAVIGATION: (String) -> Boolean = { false }
    }
}

/**
 * Offscreen [WebView] Bitmap producer for worn HUDs, non-HUD avatar attachments, and nearby
 * in-world Shared Media faces.
 *
 * Polls [ViewerSession.mediaImplsSnapshot] for faces in [MediaPlaybackState.LOADING] or
 * [MediaPlaybackState.PLAYING] state, ranks them in strict priority order (focused face first,
 * worn HUD faces second, nearby in-world/body-attachment faces third with spatial stickiness
 * hysteresis), renders each selected face into a single device-tier bounded offscreen [WebView]
 * pool (2/3/4 slots), and submits throttled RGBA8 frames to [ViewerSession.submitMediaFrame]
 * while respecting [RenderTierPolicy.maxMediaTextureDimension], [ObjectMediaPlayback.LOW_PRIORITY_MAX_SIZE]
 * for unfocused in-world faces, and [DeviceTierDefaults.mediaFrameQueueMaxBytes] backpressure.
 */
class HudSharedMediaWebViewProducer(
    private val session: ViewerSession,
    private val deviceTierProvider: () -> DeviceTier,
    private val surfaceFactory: (width: Int, height: Int, onRenderProcessGone: () -> Unit) -> HudSharedMediaSurface?,
    captureIntervalMs: Long = DEFAULT_CAPTURE_INTERVAL_MS,
    private val maxPoolSizeProvider: (DeviceTier) -> Int = ::defaultMaxPoolSizeForTier,
    private val queueByteBudgetProvider: (DeviceTier) -> Long = { DeviceTierDefaults.forTier(it).mediaFrameQueueMaxBytes },
    private val clockMs: () -> Long = SystemClock::elapsedRealtime,
    private val domainFilterCheck: ((String) -> MediaDomainEvaluation)? = null,
    private val onDomainPromptRequired: ((String) -> Unit)? = null,
    private val faceSurfaceFactory: (
        (
            key: HudSharedMediaFaceKey,
            width: Int,
            height: Int,
            onInterceptNavigation: (String) -> Boolean,
            onRenderProcessGone: () -> Unit,
        ) -> HudSharedMediaSurface?
    )? = null,
    private val referencePositionProvider: () -> Vec3? = { session.agentPosition.value },
    maxWorldMediaDistanceMeters: Float = DEFAULT_MAX_WORLD_MEDIA_DISTANCE_METERS,
    distanceHysteresisMeters: Float = DEFAULT_DISTANCE_HYSTERESIS_METERS,
    lowPriorityCaptureIntervalMs: Long = DEFAULT_LOW_PRIORITY_CAPTURE_INTERVAL_MS,
    private val mediaEnabledProvider: () -> Boolean = { true },
    private val isMutedProvider: () -> Boolean = { true },
) {
    private class SlotGeneration {
        @Volatile var active: Boolean = false
    }

    private data class ActiveSlot(
        val key: HudSharedMediaFaceKey,
        val surface: HudSharedMediaSurface,
        val generation: SlotGeneration,
        var lastCaptureMs: Long? = null,
    )

    /** Effective per-face capture interval for focused faces and worn HUDs (`100..200 ms`, 5–10 Hz). */
    val effectiveCaptureIntervalMs: Long = captureIntervalMs.coerceIn(MIN_CAPTURE_INTERVAL_MS, MAX_CAPTURE_INTERVAL_MS)

    /** Effective per-face capture interval for unfocused in-world/attachment faces (slower cadence). */
    val effectiveLowPriorityCaptureIntervalMs: Long = lowPriorityCaptureIntervalMs.coerceIn(
        effectiveCaptureIntervalMs,
        MAX_LOW_PRIORITY_CAPTURE_INTERVAL_MS,
    )

    /** Maximum distance (meters) from camera/avatar for admitting unfocused in-world faces. */
    val effectiveMaxWorldMediaDistanceMeters: Float =
        if (maxWorldMediaDistanceMeters.isNaN()) {
            DEFAULT_MAX_WORLD_MEDIA_DISTANCE_METERS
        } else {
            maxWorldMediaDistanceMeters.coerceAtLeast(0f)
        }

    /** Spatial stickiness hysteresis margin (meters) applied to already-pooled in-world faces. */
    val effectiveDistanceHysteresisMeters: Float =
        if (!distanceHysteresisMeters.isFinite()) {
            0f
        } else {
            distanceHysteresisMeters.coerceAtLeast(0f)
        }

    private val slots = LinkedHashMap<HudSharedMediaFaceKey, ActiveSlot>()
    private val worldPosScratch = FloatArray(3)
    private var disposed: Boolean = false

    val activePoolSize: Int
        get() = slots.size

    val activeFaceKeys: Set<HudSharedMediaFaceKey>
        get() = slots.keys.toSet()

    /**
     * Polls [ViewerSession.mediaImplsSnapshot], reconciles the bounded offscreen WebView pool,
     * destroys detached/stopped/out-of-range/policy-blocked/evicted surfaces, and captures
     * throttled RGBA8 frames into [ViewerSession.submitMediaFrame].
     *
     * Must be invoked on the Android main thread when using [AndroidOffscreenWebViewSurface].
     *
     * @return Number of frames accepted by [ViewerSession.submitMediaFrame] during this tick.
     */
    fun pollAndProduce(nowMs: Long = clockMs()): Int {
        if (disposed) return 0
        if (!mediaEnabledProvider()) {
            clear()
            return 0
        }

        val tier = deviceTierProvider()
        val maxDim = RenderTierPolicy.forTier(tier).maxMediaTextureDimension
        val maxPoolSize = maxPoolSizeProvider(tier).coerceAtLeast(1)

        val candidates = collectActiveMediaCandidates()
        val activeKeys = candidates.mapTo(HashSet(candidates.size)) { it.key }

        // Destroy and remove any slot whose object left range, detached, stopped, paused, failed
        // policy checks, or crashed.
        val iterator = slots.entries.iterator()
        while (iterator.hasNext()) {
            val (key, slot) = iterator.next()
            if (key !in activeKeys || slot.surface.isDestroyed) {
                iterator.remove()
                slot.generation.active = false
                slot.surface.destroy()
            }
        }

        // Strict priority: focused face first, worn HUD faces second, nearby in-world faces third
        // (using stickiness-adjusted effective distance), then already-pooled faces, then key order.
        val prioritized = candidates.sortedWith(
            compareByDescending<MediaCandidate> { it.impl.focused }
                .thenByDescending { it.isHud }
                .thenBy { it.effectiveDistanceMeters }
                .thenByDescending { it.key in slots }
                .thenBy { it.key },
        )
        val selected = prioritized.take(maxPoolSize)
        val selectedKeys = selected.mapTo(HashSet(selected.size)) { it.key }

        // Evict excess slots if the pool cap shrank (e.g., tier downgrade) or higher-priority faces arrived.
        val evictIter = slots.entries.iterator()
        while (evictIter.hasNext()) {
            val (key, slot) = evictIter.next()
            if (key !in selectedKeys) {
                evictIter.remove()
                slot.generation.active = false
                slot.surface.destroy()
            }
        }

        var submittedCount = 0
        var submittedBytesThisTick = 0L
        val queueBudget = queueByteBudgetProvider(tier).coerceAtLeast(1L)
        val globallyMuted = isMutedProvider()
        for (candidate in selected) {
            val (targetWidth, targetHeight) = resolveCappedDimensions(
                impl = candidate.impl,
                maxMediaTextureDimension = maxDim,
                lowPriority = candidate.isLowPriority,
            )
            val slot = getOrCreateSlot(candidate.key, targetWidth, targetHeight) ?: continue

            // Unfocused offscreen faces stay muted to prevent unsolicited multi-source audio;
            // focused faces follow the viewer's mute state.
            val effectiveMuted = globallyMuted || !candidate.impl.focused
            slot.surface.setMuted(effectiveMuted)

            if (slot.surface.width != targetWidth || slot.surface.height != targetHeight) {
                slot.surface.resize(targetWidth, targetHeight)
                slot.lastCaptureMs = null
            }
            if (slot.surface.loadedUrl != candidate.url) {
                slot.surface.loadUrl(candidate.url)
                slot.lastCaptureMs = null
            }

            val captureInterval = if (candidate.isLowPriority) {
                effectiveLowPriorityCaptureIntervalMs
            } else {
                effectiveCaptureIntervalMs
            }
            val lastCapture = slot.lastCaptureMs
            if (lastCapture != null && nowMs - lastCapture < captureInterval) {
                continue
            }

            // Respect DeviceTierDefaults.mediaFrameQueueMaxBytes (matching ViewerSession's
            // effectiveMaxMediaFrameQueueBytes) before rasterizing; ViewerSession.submitMediaFrame
            // also enforces the queue byte budget with drop-oldest semantics if the renderer stalls.
            val frameBytes = targetWidth.toLong() * targetHeight.toLong() * 4L
            if (frameBytes > queueBudget || submittedBytesThisTick + frameBytes > queueBudget) {
                continue
            }

            val rgba = slot.surface.captureRgba(candidate.impl.backgroundColorArgb) ?: continue
            val frame = ObjectMediaPlayback.MediaFrame(
                textureWidth = targetWidth,
                textureHeight = targetHeight,
                dirtyX = 0,
                dirtyY = 0,
                dirtyWidth = targetWidth,
                dirtyHeight = targetHeight,
                rgba = rgba,
            )
            slot.lastCaptureMs = nowMs
            if (session.submitMediaFrame(candidate.impl.objectId, candidate.impl.faceIndex, frame)) {
                submittedBytesThisTick += frameBytes
                submittedCount++
            }
        }
        return submittedCount
    }

    /** Destroys all pooled offscreen surfaces while keeping the producer reusable when resumed. */
    fun clear() {
        if (slots.isEmpty()) return
        val toDestroy = slots.values.toList()
        slots.clear()
        for (slot in toDestroy) {
            slot.generation.active = false
            slot.surface.destroy()
        }
    }

    /** Permanently disposes this producer and destroys all pooled offscreen surfaces. */
    fun dispose() {
        disposed = true
        clear()
    }

    private data class MediaCandidate(
        val key: HudSharedMediaFaceKey,
        val impl: MediaImplState,
        val url: String,
        val isHud: Boolean,
        val isLowPriority: Boolean,
        val distanceMeters: Float,
        val effectiveDistanceMeters: Float,
    )

    private fun collectActiveMediaCandidates(): List<MediaCandidate> {
        val snapshot = session.mediaImplsSnapshot()
        if (snapshot.isEmpty()) return emptyList()
        val referencePos = referencePositionProvider()?.takeIf {
            it.x.isFinite() && it.y.isFinite() && it.z.isFinite()
        }
        val result = ArrayList<MediaCandidate>(snapshot.size)
        for (impl in snapshot) {
            if (impl.state != MediaPlaybackState.LOADING && impl.state != MediaPlaybackState.PLAYING) {
                continue
            }
            val obj = session.scene.findByFullId(impl.objectId) ?: continue
            val isHud = BeaconClassifier.isHudAttachment(session.scene, obj)
            val key = HudSharedMediaFaceKey(impl.objectId, impl.faceIndex)
            val alreadyPooled = key in slots

            val distanceMeters: Float
            if (isHud) {
                distanceMeters = 0f
            } else {
                distanceMeters = computeWorldDistanceMeters(obj, referencePos)
                if (!impl.focused) {
                    val allowedDistance = if (alreadyPooled) {
                        effectiveMaxWorldMediaDistanceMeters + effectiveDistanceHysteresisMeters
                    } else {
                        effectiveMaxWorldMediaDistanceMeters
                    }
                    if (!distanceMeters.isFinite() || distanceMeters > allowedDistance) {
                        continue
                    }
                }
            }

            val url = impl.currentUrl.ifBlank { impl.homeUrl }.trim()
            if (url.isEmpty() || !MediaAudioHostBridge.isSyntacticallyAllowedSharedMediaUrl(url)) {
                continue
            }
            if (!isWebPlayable(impl, url)) {
                continue
            }
            // The scene can remove a face before its cached playback state is reconciled.
            val mediaEntry = obj.mediaEntries.getOrNull(impl.faceIndex) ?: continue
            if (!ObjectMediaPlayback.passesWhitelist(mediaEntry, url)) {
                continue
            }
            when (domainFilterCheck?.invoke(url)) {
                MediaDomainEvaluation.BLOCKED,
                MediaDomainEvaluation.INVALID_HOST,
                -> continue

                MediaDomainEvaluation.PROMPT_REQUIRED -> {
                    onDomainPromptRequired?.invoke(url)
                    continue
                }

                MediaDomainEvaluation.ALLOWED,
                null,
                -> Unit
            }

            val effectiveDistance = when {
                isHud -> 0f
                !distanceMeters.isFinite() -> Float.POSITIVE_INFINITY
                alreadyPooled -> (distanceMeters - effectiveDistanceHysteresisMeters).coerceAtLeast(0f)
                else -> distanceMeters
            }
            result += MediaCandidate(
                key = key,
                impl = impl,
                url = url,
                isHud = isHud,
                isLowPriority = !impl.focused && !isHud,
                distanceMeters = distanceMeters,
                effectiveDistanceMeters = effectiveDistance,
            )
        }
        return result
    }

    private fun computeWorldDistanceMeters(
        obj: app.linkpoint.core.scene.SimObject,
        referencePos: Vec3?,
    ): Float {
        if (referencePos == null) return Float.POSITIVE_INFINITY
        if (!session.scene.worldPosition(obj, worldPosScratch)) return Float.POSITIVE_INFINITY
        val ox = worldPosScratch[0]
        val oy = worldPosScratch[1]
        val oz = worldPosScratch[2]
        if (!ox.isFinite() || !oy.isFinite() || !oz.isFinite()) return Float.POSITIVE_INFINITY
        val dx = ox - referencePos.x
        val dy = oy - referencePos.y
        val dz = oz - referencePos.z
        val dist = sqrt(dx * dx + dy * dy + dz * dz)
        return if (dist.isFinite()) dist else Float.POSITIVE_INFINITY
    }

    private fun isWebPlayable(impl: MediaImplState, url: String): Boolean {
        if (impl.plugin == MediaPlugin.VIDEO) return false
        if (impl.plugin == MediaPlugin.WEB) return true
        val resolved = MediaAudioHostBridge.resolveSharedMediaPlugin(url)
        return resolved != MediaPlugin.VIDEO
    }

    private fun passesFaceWhitelist(key: HudSharedMediaFaceKey, candidateUrl: String): Boolean {
        val obj = session.scene.findByFullId(key.objectId) ?: return false
        val entry = obj.mediaEntries.getOrNull(key.faceIndex) ?: return false
        return ObjectMediaPlayback.passesWhitelist(entry, candidateUrl)
    }

    private fun getOrCreateSlot(
        key: HudSharedMediaFaceKey,
        width: Int,
        height: Int,
    ): ActiveSlot? {
        val existing = slots[key]
        if (existing != null && !existing.surface.isDestroyed) {
            return existing
        }
        if (existing != null) {
            val _ = slots.remove(key)
            existing.generation.active = false
            existing.surface.destroy()
        }
        val generation = SlotGeneration()
        val onInterceptNavigation: (String) -> Boolean = { candidateUrl ->
            !generation.active || !mediaEnabledProvider() ||
                !passesFaceWhitelist(key, candidateUrl)
        }
        val createdSurface = runCatching {
            faceSurfaceFactory?.invoke(key, width, height, onInterceptNavigation) {
                evictFace(key, generation)
            } ?: surfaceFactory(width, height) {
                evictFace(key, generation)
            }
        }.getOrNull() ?: return null
        val slot = ActiveSlot(key = key, surface = createdSurface, generation = generation)
        slots[key] = slot
        generation.active = true
        return slot
    }

    private fun evictFace(key: HudSharedMediaFaceKey, generation: SlotGeneration) {
        if (slots[key]?.generation !== generation) return
        val removed = slots.remove(key) ?: return
        removed.generation.active = false
        removed.surface.destroy()
    }

    companion object {
        /** 10 Hz ceiling (`100 ms`). */
        const val MIN_CAPTURE_INTERVAL_MS: Long = 100L

        /** 5 Hz floor (`200 ms`). */
        const val MAX_CAPTURE_INTERVAL_MS: Long = 200L

        /** Default 8 Hz cadence (`125 ms`), comfortably inside the 5–10 Hz target band. */
        const val DEFAULT_CAPTURE_INTERVAL_MS: Long = 125L

        /** Default 2 Hz cadence (`500 ms`) for unfocused in-world / non-HUD attachment faces. */
        const val DEFAULT_LOW_PRIORITY_CAPTURE_INTERVAL_MS: Long = 500L

        /** Upper bound (`2000 ms`) for low-priority unfocused in-world capture cadence. */
        const val MAX_LOW_PRIORITY_CAPTURE_INTERVAL_MS: Long = 2_000L

        /** Default maximum range (meters) from camera/avatar for unfocused in-world Shared Media. */
        const val DEFAULT_MAX_WORLD_MEDIA_DISTANCE_METERS: Float = 32f

        /** Default spatial stickiness hysteresis (meters) to avoid WebView slot churn on small motion. */
        const val DEFAULT_DISTANCE_HYSTERESIS_METERS: Float = 3f

        const val CONSTRAINED_MAX_WEBVIEW_POOL_SIZE: Int = 2
        const val STANDARD_MAX_WEBVIEW_POOL_SIZE: Int = 3
        const val HIGH_END_MAX_WEBVIEW_POOL_SIZE: Int = 4

        fun defaultMaxPoolSizeForTier(tier: DeviceTier): Int = when (tier) {
            DeviceTier.CONSTRAINED -> CONSTRAINED_MAX_WEBVIEW_POOL_SIZE
            DeviceTier.STANDARD -> STANDARD_MAX_WEBVIEW_POOL_SIZE
            DeviceTier.HIGH_END -> HIGH_END_MAX_WEBVIEW_POOL_SIZE
        }

        internal fun resolveCappedDimensions(
            impl: MediaImplState,
            maxMediaTextureDimension: Int,
            lowPriority: Boolean = false,
        ): Pair<Int, Int> {
            val safeMax = maxMediaTextureDimension.coerceIn(1, ObjectMediaPlayback.MAX_TEXTURE_SIZE)
            val effectiveCap = if (lowPriority) {
                minOf(safeMax, ObjectMediaPlayback.LOW_PRIORITY_MAX_SIZE)
            } else {
                safeMax
            }
            val baseW = if (impl.textureWidth > 0) impl.textureWidth else impl.widthPx
            val baseH = if (impl.textureHeight > 0) impl.textureHeight else impl.heightPx
            val (resolvedW, resolvedH) = if (baseW > 0 && baseH > 0) {
                var w = baseW
                var h = baseH
                if (lowPriority) {
                    while (maxOf(w, h) > effectiveCap) {
                        w = (w / 2).coerceAtLeast(1)
                        h = (h / 2).coerceAtLeast(1)
                    }
                }
                w.coerceAtMost(effectiveCap) to h.coerceAtMost(effectiveCap)
            } else {
                ObjectMediaPlayback.resolveTextureSize(
                    entryWidth = impl.widthPx,
                    entryHeight = impl.heightPx,
                    naturalWidth = 0,
                    naturalHeight = 0,
                    lowPriority = lowPriority,
                    maxTextureDimension = effectiveCap,
                )
            }
            return resolvedW.coerceIn(1, effectiveCap) to resolvedH.coerceIn(1, effectiveCap)
        }

        /** Production factory creating offscreen Android [WebView] surfaces via [MediaAudioHostBridge]. */
        fun createAndroid(
            context: Context,
            session: ViewerSession,
            deviceTierProvider: () -> DeviceTier,
            hostContainer: ViewGroup? = null,
            webViewStorage: GridWebViewStorageManager? = null,
            gridCacheKeyProvider: () -> String = { "" },
            appLanguageTagProvider: () -> String = { "" },
            domainFilterCheck: ((String) -> MediaDomainEvaluation)? = null,
            onDomainPromptRequired: ((String) -> Unit)? = null,
            captureIntervalMs: Long = DEFAULT_CAPTURE_INTERVAL_MS,
            maxPoolSizeProvider: (DeviceTier) -> Int = ::defaultMaxPoolSizeForTier,
            clockMs: () -> Long = SystemClock::elapsedRealtime,
            webViewFactory: (Context) -> WebView = MediaAudioHostBridge::createGuardedWebView,
            referencePositionProvider: () -> Vec3? = { session.agentPosition.value },
            maxWorldMediaDistanceMeters: Float = DEFAULT_MAX_WORLD_MEDIA_DISTANCE_METERS,
            distanceHysteresisMeters: Float = DEFAULT_DISTANCE_HYSTERESIS_METERS,
            lowPriorityCaptureIntervalMs: Long = DEFAULT_LOW_PRIORITY_CAPTURE_INTERVAL_MS,
            mediaEnabledProvider: () -> Boolean = { true },
            isMutedProvider: () -> Boolean = { true },
        ): HudSharedMediaWebViewProducer = HudSharedMediaWebViewProducer(
            session = session,
            deviceTierProvider = deviceTierProvider,
            surfaceFactory = { _, _, _ -> null },
            captureIntervalMs = captureIntervalMs,
            maxPoolSizeProvider = maxPoolSizeProvider,
            clockMs = clockMs,
            domainFilterCheck = domainFilterCheck,
            onDomainPromptRequired = onDomainPromptRequired,
            faceSurfaceFactory = { _, width, height, onInterceptNavigation, onRenderProcessGone ->
                AndroidOffscreenWebViewSurface(
                    context = context,
                    initialWidth = width,
                    initialHeight = height,
                    hostContainer = hostContainer,
                    webViewStorage = webViewStorage,
                    gridCacheKey = gridCacheKeyProvider(),
                    appLanguageTagProvider = appLanguageTagProvider,
                    domainFilterCheck = domainFilterCheck,
                    onDomainPromptRequired = onDomainPromptRequired,
                    onInterceptNavigation = onInterceptNavigation,
                    onRenderProcessGone = onRenderProcessGone,
                    webViewFactory = webViewFactory,
                )
            },
            referencePositionProvider = referencePositionProvider,
            maxWorldMediaDistanceMeters = maxWorldMediaDistanceMeters,
            distanceHysteresisMeters = distanceHysteresisMeters,
            lowPriorityCaptureIntervalMs = lowPriorityCaptureIntervalMs,
            mediaEnabledProvider = mediaEnabledProvider,
            isMutedProvider = isMutedProvider,
        )
    }
}
