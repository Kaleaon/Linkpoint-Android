package app.linkpoint.viewer

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.lang.ref.WeakReference
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Full-window UI capture, accessibility-tree inspection, and touch/text automation for the
 * emergency full-MCP surface (`capture_ui`, `get_ui_tree`, `ui_interact`).
 *
 * The pure snapshot/diagnostics/matching/redaction logic below is Android-free so it can be
 * unit-tested on the JVM; [McpUiAutomation] is the thin Android shell around it. Compose
 * `testTag`s surface as [McpUiNodeSnapshot.viewIdResourceName] because the root sets
 * `testTagsAsResourceId = true`.
 */

data class McpUiBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
    val areaPx: Long get() = width.toLong() * height.toLong()

    fun intersectionAreaPx(other: McpUiBounds): Long {
        val w = min(right, other.right) - max(left, other.left)
        val h = min(bottom, other.bottom) - max(top, other.top)
        return if (w <= 0 || h <= 0) 0L else w.toLong() * h.toLong()
    }
}

data class McpUiNodeSnapshot(
    val id: String,
    val depth: Int,
    val text: String? = null,
    val contentDescription: String? = null,
    val className: String? = null,
    val viewIdResourceName: String? = null,
    val hintText: String? = null,
    val bounds: McpUiBounds = McpUiBounds(0, 0, 0, 0),
    val clickable: Boolean = false,
    val enabled: Boolean = false,
    val focused: Boolean = false,
    val selected: Boolean = false,
    val scrollable: Boolean = false,
    val checkable: Boolean = false,
    val checked: Boolean = false,
    val visible: Boolean = false,
    val password: Boolean = false,
    val editable: Boolean = false,
) {
    /** Compose testTag, exposed as the accessibility view-id resource name. */
    val testTag: String? get() = viewIdResourceName

    fun isAncestorOf(other: McpUiNodeSnapshot): Boolean = other.id.startsWith("$id/")
}

data class McpUiOverlap(
    val firstNodeId: String,
    val secondNodeId: String,
    val intersectionAreaPx: Long,
)

data class McpUiDiagnostics(
    val windowWidthPx: Int,
    val windowHeightPx: Int,
    val density: Float,
    val nodeCount: Int,
    val visibleCount: Int,
    val clickableCount: Int,
    val editableCount: Int,
    val passwordCount: Int,
    val clippedCount: Int,
    val clippedNodeIds: List<String>,
    val overlappingPairCount: Int,
    val overlappingPairs: List<McpUiOverlap>,
    val smallTargetCount: Int,
    val smallTargetNodeIds: List<String>,
)

/**
 * Layout diagnostics over a snapshot list. A clickable pair counts as overlapping when the
 * intersection covers at least 25% of the smaller target and neither node contains the other
 * (ancestor/descendant clickables are normal Compose structure, not a declutter defect).
 * Small targets are visible clickables under 48dp on either axis.
 */
fun computeMcpUiDiagnostics(
    nodes: List<McpUiNodeSnapshot>,
    windowWidthPx: Int,
    windowHeightPx: Int,
    density: Float,
): McpUiDiagnostics {
    val safeDensity = if (density > 0f) density else 1f
    val visible = nodes.filter { it.visible }
    val clipped = visible.filter { node ->
        node.depth > 0 &&
            node.bounds.width > 0 &&
            node.bounds.height > 0 &&
            (
                node.bounds.left < 0 ||
                    node.bounds.top < 0 ||
                    node.bounds.right > windowWidthPx ||
                    node.bounds.bottom > windowHeightPx
                )
    }
    val clickables = visible.filter { it.clickable && it.bounds.areaPx > 0L }
    val overlaps = ArrayList<McpUiOverlap>()
    for (i in clickables.indices) {
        for (j in i + 1 until clickables.size) {
            val a = clickables[i]
            val b = clickables[j]
            if (a.isAncestorOf(b) || b.isAncestorOf(a)) continue
            val intersection = a.bounds.intersectionAreaPx(b.bounds)
            if (intersection <= 0L) continue
            val smaller = min(a.bounds.areaPx, b.bounds.areaPx)
            if (intersection * 4L >= smaller) {
                overlaps += McpUiOverlap(a.id, b.id, intersection)
            }
        }
    }
    val smallTargets = clickables.filter { node ->
        node.bounds.width / safeDensity < 48f || node.bounds.height / safeDensity < 48f
    }
    return McpUiDiagnostics(
        windowWidthPx = windowWidthPx,
        windowHeightPx = windowHeightPx,
        density = safeDensity,
        nodeCount = nodes.size,
        visibleCount = visible.size,
        clickableCount = clickables.size,
        editableCount = nodes.count { it.editable },
        passwordCount = nodes.count { it.password },
        clippedCount = clipped.size,
        clippedNodeIds = clipped.take(MAX_DIAGNOSTIC_IDS).map { it.id },
        overlappingPairCount = overlaps.size,
        overlappingPairs = overlaps.take(MAX_DIAGNOSTIC_IDS),
        smallTargetCount = smallTargets.size,
        smallTargetNodeIds = smallTargets.take(MAX_DIAGNOSTIC_IDS).map { it.id },
    )
}

private const val MAX_DIAGNOSTIC_IDS = 50

data class McpUiSelector(
    val text: String? = null,
    val contentDescription: String? = null,
    val testTag: String? = null,
) {
    val isEmpty: Boolean
        get() = text.isNullOrBlank() && contentDescription.isNullOrBlank() && testTag.isNullOrBlank()
}

/**
 * Finds a node matching every supplied selector criterion: exact (case-insensitive) matches
 * first, then substring matches. Ties prefer visible, enabled, clickable, then smaller area.
 */
fun findMcpUiNode(
    nodes: List<McpUiNodeSnapshot>,
    selector: McpUiSelector,
): McpUiNodeSnapshot? {
    if (selector.isEmpty) return null
    fun criteria(node: McpUiNodeSnapshot): List<Pair<String?, String>> {
        val out = ArrayList<Pair<String?, String>>()
        selector.text?.takeIf { it.isNotBlank() }?.let { out += node.text to it }
        selector.contentDescription?.takeIf { it.isNotBlank() }?.let { out += node.contentDescription to it }
        selector.testTag?.takeIf { it.isNotBlank() }?.let { out += node.testTag to it }
        return out
    }
    val rank = compareByDescending<McpUiNodeSnapshot> { it.visible }
        .thenByDescending { it.enabled }
        .thenByDescending { it.clickable }
        .thenBy { if (it.bounds.areaPx == 0L) Long.MAX_VALUE else it.bounds.areaPx }
    val exact = nodes.filter { node ->
        criteria(node).all { (value, query) -> value?.trim().equals(query.trim(), ignoreCase = true) }
    }
    if (exact.isNotEmpty()) return exact.sortedWith(rank).first()
    val substring = nodes.filter { node ->
        criteria(node).all { (value, query) -> value?.contains(query.trim(), ignoreCase = true) == true }
    }
    return substring.sortedWith(rank).firstOrNull()
}

/** True when any node's text or content description contains [query] (case-insensitive). */
fun mcpUiTreeContainsText(nodes: List<McpUiNodeSnapshot>, query: String): Boolean {
    val needle = query.trim()
    if (needle.isEmpty()) return false
    return nodes.any { node ->
        node.text?.contains(needle, ignoreCase = true) == true ||
            node.contentDescription?.contains(needle, ignoreCase = true) == true
    }
}

/** True when any node's testTag equals or contains [testTag] (case-insensitive). */
fun mcpUiTreeContainsTestTag(nodes: List<McpUiNodeSnapshot>, testTag: String): Boolean {
    val needle = testTag.trim()
    if (needle.isEmpty()) return false
    return nodes.any { node -> node.testTag?.contains(needle, ignoreCase = true) == true }
}

data class McpUiRedaction(
    val nodeId: String,
    val bounds: McpUiBounds,
    val reason: String,
)

private val SENSITIVE_KEYWORDS = listOf("password", "passwd", "token", "secret", "api key", "apikey", "credential")
private val CHAT_KEYWORDS = listOf("chat", "message", "conversation", "im_thread", "group_chat", "local_chat")

fun isChatLikeMcpUiNode(node: McpUiNodeSnapshot): Boolean {
    val haystacks = listOfNotNull(node.testTag, node.contentDescription)
    return haystacks.any { haystack ->
        CHAT_KEYWORDS.any { keyword -> haystack.contains(keyword, ignoreCase = true) }
    }
}

/**
 * Bounds to black out of a UI capture. With [redactSensitive] every password field is masked
 * unconditionally, plus any node whose text/contentDescription/hint/testTag mentions a
 * sensitive keyword. With [redactChat] chat-like nodes (testTag/contentDescription mentioning
 * chat/message/conversation) are masked; when no such node is identifiable the caller must
 * surface that limitation instead of claiming chat was hidden.
 */
fun mcpUiRedactionBounds(
    nodes: List<McpUiNodeSnapshot>,
    redactSensitive: Boolean,
    redactChat: Boolean,
): List<McpUiRedaction> {
    val out = ArrayList<McpUiRedaction>()
    val seen = HashSet<String>()
    for (node in nodes) {
        if (!node.visible || node.bounds.areaPx == 0L) continue
        val reason = when {
            redactSensitive && node.password -> "password_field"

            redactSensitive && listOfNotNull(node.text, node.contentDescription, node.hintText, node.testTag)
                .any { haystack -> SENSITIVE_KEYWORDS.any { haystack.contains(it, ignoreCase = true) } } ->
                "sensitive_keyword"

            redactChat && isChatLikeMcpUiNode(node) -> "chat"

            else -> null
        }
        if (reason != null && seen.add(node.id)) {
            out += McpUiRedaction(nodeId = node.id, bounds = node.bounds, reason = reason)
        }
    }
    return out
}

fun McpUiNodeSnapshot.toJsonObject(density: Float): JsonObject {
    val safeDensity = if (density > 0f) density else 1f
    return buildJsonObject {
        put("id", id)
        put("depth", depth)
        text?.let { put("text", it) }
        contentDescription?.let { put("contentDescription", it) }
        className?.let { put("className", it) }
        viewIdResourceName?.let { put("viewIdResourceName", it) }
        testTag?.let { put("testTag", it) }
        hintText?.let { put("hintText", it) }
        put(
            "boundsPx",
            buildJsonObject {
                put("left", bounds.left)
                put("top", bounds.top)
                put("right", bounds.right)
                put("bottom", bounds.bottom)
                put("width", bounds.width)
                put("height", bounds.height)
            },
        )
        put(
            "boundsDp",
            buildJsonObject {
                put("left", (bounds.left / safeDensity).toDouble())
                put("top", (bounds.top / safeDensity).toDouble())
                put("width", (bounds.width / safeDensity).toDouble())
                put("height", (bounds.height / safeDensity).toDouble())
            },
        )
        put("clickable", clickable)
        put("enabled", enabled)
        put("focused", focused)
        put("selected", selected)
        put("scrollable", scrollable)
        put("checkable", checkable)
        put("checked", checked)
        put("visible", visible)
        put("password", password)
        put("editable", editable)
    }
}

fun McpUiDiagnostics.toJsonObject(): JsonObject = buildJsonObject {
    put("windowWidthPx", windowWidthPx)
    put("windowHeightPx", windowHeightPx)
    put("density", density.toDouble())
    put("nodeCount", nodeCount)
    put("visibleCount", visibleCount)
    put("clickableCount", clickableCount)
    put("editableCount", editableCount)
    put("passwordCount", passwordCount)
    put("clippedCount", clippedCount)
    put("clippedNodeIds", buildJsonArray { clippedNodeIds.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
    put("overlappingPairCount", overlappingPairCount)
    put(
        "overlappingPairs",
        buildJsonArray {
            overlappingPairs.forEach { pair ->
                add(
                    buildJsonObject {
                        put("firstNodeId", pair.firstNodeId)
                        put("secondNodeId", pair.secondNodeId)
                        put("intersectionAreaPx", pair.intersectionAreaPx)
                    },
                )
            }
        },
    )
    put("smallTargetCount", smallTargetCount)
    put("smallTargetNodeIds", buildJsonArray { smallTargetNodeIds.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
}

data class McpUiTreeResult(
    val nodes: List<McpUiNodeSnapshot>,
    val truncated: Boolean,
    val windowWidthPx: Int,
    val windowHeightPx: Int,
    val density: Float,
    val diagnostics: McpUiDiagnostics?,
) {
    fun toJsonObject(): JsonObject = buildJsonObject {
        put("nodeCount", nodes.size)
        put("truncated", truncated)
        put("windowWidthPx", windowWidthPx)
        put("windowHeightPx", windowHeightPx)
        put("density", density.toDouble())
        diagnostics?.let { put("diagnostics", it.toJsonObject()) }
        put("nodes", buildJsonArray { nodes.forEach { add(it.toJsonObject(density)) } })
    }
}

data class McpUiCaptureResult(
    val jpegBytes: ByteArray,
    val widthPx: Int,
    val heightPx: Int,
    val sourceWidthPx: Int,
    val sourceHeightPx: Int,
    val method: String,
    val redactions: List<McpUiRedaction>,
    val chatRedactionRequested: Boolean,
    val chatRedactionApplied: Boolean,
    val limitation: String?,
)

data class McpUiInteractRequest(
    val action: String,
    val selector: McpUiSelector = McpUiSelector(),
    val x: Float? = null,
    val y: Float? = null,
    val x2: Float? = null,
    val y2: Float? = null,
    val value: String? = null,
    val direction: String? = null,
    val timeoutMs: Long = 5_000L,
)

data class McpUiInteractResult(
    val success: Boolean,
    val action: String,
    val message: String,
    val matchedNodeId: String? = null,
    val matchedLabel: String? = null,
    val method: String? = null,
) {
    fun toJsonObject(): JsonObject = buildJsonObject {
        put("success", success)
        put("action", action)
        put("message", message)
        matchedNodeId?.let { put("matchedNodeId", it) }
        matchedLabel?.let { put("matchedLabel", it) }
        method?.let { put("method", it) }
    }
}

object McpUiAutomation {

    @Volatile
    private var activityRef: WeakReference<Activity>? = null

    fun register(activity: Activity) {
        activityRef = WeakReference(activity)
    }

    fun unregister(activity: Activity) {
        if (activityRef?.get() === activity) {
            activityRef = null
        }
    }

    fun isActivityRegistered(): Boolean = activityRef?.get() != null

    private fun requireActivity(): Activity = activityRef?.get()
        ?: throw IllegalStateException(
            "No foreground activity is registered for MCP UI automation; " +
                "open Linkpoint in the foreground and retry.",
        )

    private class LiveNode(
        val snapshot: McpUiNodeSnapshot,
        val info: AccessibilityNodeInfo,
    )

    private class CollectedTree(
        val liveNodes: List<LiveNode>,
        val truncated: Boolean,
        val windowWidthPx: Int,
        val windowHeightPx: Int,
        val density: Float,
    )

    /** Accessibility-tree snapshot of the foreground window. Runs on the main thread. */
    suspend fun uiTree(
        maxNodes: Int = 400,
        maxDepth: Int = 32,
        includeDiagnostics: Boolean = true,
    ): McpUiTreeResult = withContext(Dispatchers.Main) {
        val collected = collectLiveNodes(requireActivity(), maxNodes, maxDepth)
        val snapshots = collected.liveNodes.map { it.snapshot }
        McpUiTreeResult(
            nodes = snapshots,
            truncated = collected.truncated,
            windowWidthPx = collected.windowWidthPx,
            windowHeightPx = collected.windowHeightPx,
            density = collected.density,
            diagnostics = if (includeDiagnostics) {
                computeMcpUiDiagnostics(
                    snapshots,
                    collected.windowWidthPx,
                    collected.windowHeightPx,
                    collected.density,
                )
            } else {
                null
            },
        )
    }

    private fun collectLiveNodes(activity: Activity, maxNodes: Int, maxDepth: Int): CollectedTree {
        val decor = activity.window.decorView
        val density = activity.resources.displayMetrics.density
        val location = IntArray(2)
        decor.getLocationOnScreen(location)
        val root = decor.createAccessibilityNodeInfo()
            ?: throw IllegalStateException("Accessibility node info is unavailable for the foreground window.")
        val out = ArrayList<LiveNode>()
        var truncated = false
        // Iterative pre-order DFS so id paths ("0/2/1") mirror the visual hierarchy.
        val stack = ArrayDeque<Triple<AccessibilityNodeInfo, String, Int>>()
        stack.addLast(Triple(root, "0", 0))
        while (stack.isNotEmpty()) {
            if (out.size >= maxNodes) {
                truncated = true
                break
            }
            val (info, id, depth) = stack.removeLast()
            val rect = Rect()
            info.getBoundsInScreen(rect)
            val bounds = McpUiBounds(
                left = rect.left - location[0],
                top = rect.top - location[1],
                right = rect.right - location[0],
                bottom = rect.bottom - location[1],
            )
            val rawText = info.text?.toString()
            out += LiveNode(
                snapshot = McpUiNodeSnapshot(
                    id = id,
                    depth = depth,
                    text = if (info.isPassword && rawText != null) "••••••" else rawText,
                    contentDescription = info.contentDescription?.toString(),
                    className = info.className?.toString(),
                    viewIdResourceName = info.viewIdResourceName,
                    hintText = info.hintText?.toString(),
                    bounds = bounds,
                    clickable = info.isClickable,
                    enabled = info.isEnabled,
                    focused = info.isFocused,
                    selected = info.isSelected,
                    scrollable = info.isScrollable,
                    checkable = info.isCheckable,
                    checked = info.isChecked,
                    visible = info.isVisibleToUser,
                    password = info.isPassword,
                    editable = info.isEditable,
                ),
                info = info,
            )
            if (depth >= maxDepth) {
                if (info.childCount > 0) truncated = true
                continue
            }
            for (childIndex in info.childCount - 1 downTo 0) {
                val child = info.getChild(childIndex) ?: continue
                stack.addLast(Triple(child, "$id/$childIndex", depth + 1))
            }
        }
        return CollectedTree(
            liveNodes = out,
            truncated = truncated,
            windowWidthPx = decor.width,
            windowHeightPx = decor.height,
            density = density,
        )
    }

    /**
     * Full-window JPEG capture. PixelCopy (API 26+, minSdk is 29) first, decorView
     * draw-to-bitmap as fallback; sensitive/chat bounds are blacked out before downscaling.
     */
    suspend fun captureUi(
        redactSensitive: Boolean = true,
        redactChat: Boolean = false,
        maxWidthPx: Int = 1080,
    ): McpUiCaptureResult {
        val cappedMaxWidth = maxWidthPx.coerceIn(160, 4096)
        val captured = withContext(Dispatchers.Main) {
            val activity = requireActivity()
            val decor = activity.window.decorView
            val width = decor.width
            val height = decor.height
            if (width <= 0 || height <= 0) {
                throw IllegalStateException("Foreground window has no laid-out size yet (${width}x$height).")
            }
            val collected = collectLiveNodes(activity, maxNodes = 2000, maxDepth = 64)
            val pixelCopy = pixelCopyWindow(activity, width, height)
            val bitmap = pixelCopy ?: drawDecorToBitmap(decor, width, height)
            Triple(bitmap, collected.liveNodes.map { it.snapshot }, if (pixelCopy != null) "pixel_copy" else "decor_draw")
        }
        val (bitmap, nodes, method) = captured
        return withContext(Dispatchers.Default) {
            val redactions = mcpUiRedactionBounds(nodes, redactSensitive, redactChat)
            if (redactions.isNotEmpty()) {
                val canvas = Canvas(bitmap)
                val paint = Paint().apply { color = Color.BLACK }
                for (redaction in redactions) {
                    canvas.drawRect(
                        redaction.bounds.left.toFloat().coerceAtLeast(0f),
                        redaction.bounds.top.toFloat().coerceAtLeast(0f),
                        redaction.bounds.right.toFloat().coerceAtMost(bitmap.width.toFloat()),
                        redaction.bounds.bottom.toFloat().coerceAtMost(bitmap.height.toFloat()),
                        paint,
                    )
                }
            }
            val sourceWidth = bitmap.width
            val sourceHeight = bitmap.height
            val scaled = if (sourceWidth > cappedMaxWidth) {
                val scaledHeight = (sourceHeight.toFloat() * cappedMaxWidth / sourceWidth)
                    .roundToInt()
                    .coerceAtLeast(1)
                Bitmap.createScaledBitmap(bitmap, cappedMaxWidth, scaledHeight, true)
            } else {
                bitmap
            }
            try {
                val stream = ByteArrayOutputStream()
                val encoded = scaled.compress(Bitmap.CompressFormat.JPEG, 80, stream)
                if (!encoded) {
                    throw IllegalStateException("JPEG encoding of the UI capture failed.")
                }
                val chatApplied = redactions.any { it.reason == "chat" }
                val limitations = ArrayList<String>()
                if (redactChat && !chatApplied) {
                    limitations += "redactChat was requested but no chat-like nodes " +
                        "(testTag/contentDescription mentioning chat/message/conversation) were " +
                        "identifiable, so chat text may remain visible."
                }
                if (method == "decor_draw") {
                    limitations += "PixelCopy failed; decorView draw fallback used, so " +
                        "SurfaceView/3D content may be missing or black."
                }
                McpUiCaptureResult(
                    jpegBytes = stream.toByteArray(),
                    widthPx = scaled.width,
                    heightPx = scaled.height,
                    sourceWidthPx = sourceWidth,
                    sourceHeightPx = sourceHeight,
                    method = method,
                    redactions = redactions,
                    chatRedactionRequested = redactChat,
                    chatRedactionApplied = chatApplied,
                    limitation = limitations.takeIf { it.isNotEmpty() }?.joinToString(" "),
                )
            } finally {
                if (scaled !== bitmap) bitmap.recycle()
                scaled.recycle()
            }
        }
    }

    private suspend fun pixelCopyWindow(activity: Activity, width: Int, height: Int): Bitmap? {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val result = withTimeoutOrNull(3_000L) {
            suspendCancellableCoroutine<Int> { continuation ->
                PixelCopy.request(
                    activity.window,
                    bitmap,
                    { copyResult ->
                        if (continuation.isActive) continuation.resume(copyResult)
                    },
                    Handler(Looper.getMainLooper()),
                )
            }
        }
        return if (result == PixelCopy.SUCCESS) {
            bitmap
        } else {
            bitmap.recycle()
            null
        }
    }

    private fun drawDecorToBitmap(decor: View, width: Int, height: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLACK)
        decor.draw(canvas)
        return bitmap
    }

    /** Executes one UI automation action. All view/accessibility work runs on the main thread. */
    suspend fun interact(request: McpUiInteractRequest): McpUiInteractResult {
        val action = request.action.trim().lowercase()
        return when (action) {
            "wait_for" -> waitFor(request)

            "back" -> pressBack(action)

            "tap" -> tap(request, longPress = false)

            "long_press" -> tap(request, longPress = true)

            "focus" -> focus(request)

            "text" -> setText(request)

            "scroll" -> scroll(request)

            "swipe" -> swipe(request)

            else -> McpUiInteractResult(
                success = false,
                action = action,
                message = "Unknown ui_interact action '$action'. Use tap, long_press, swipe, " +
                    "scroll, text, back, wait_for, or focus.",
            )
        }
    }

    private fun labelOf(node: McpUiNodeSnapshot): String? = node.text ?: node.contentDescription ?: node.testTag ?: node.className

    private fun notFound(action: String, selector: McpUiSelector): McpUiInteractResult = McpUiInteractResult(
        success = false,
        action = action,
        message = "No UI node matched selector text=${selector.text} " +
            "contentDescription=${selector.contentDescription} testTag=${selector.testTag}.",
    )

    private suspend fun waitFor(request: McpUiInteractRequest): McpUiInteractResult {
        if (request.selector.isEmpty) {
            return McpUiInteractResult(
                success = false,
                action = "wait_for",
                message = "wait_for requires one of text, contentDescription, or testTag.",
            )
        }
        val timeoutMs = request.timeoutMs.coerceIn(0L, 30_000L)
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (true) {
            val tree = uiTree(maxNodes = 1000, maxDepth = 64, includeDiagnostics = false)
            val match = findMcpUiNode(tree.nodes, request.selector)
            if (match != null) {
                return McpUiInteractResult(
                    success = true,
                    action = "wait_for",
                    message = "Matched UI node ${match.id} within ${timeoutMs}ms budget.",
                    matchedNodeId = match.id,
                    matchedLabel = labelOf(match),
                    method = "tree_poll",
                )
            }
            if (SystemClock.elapsedRealtime() >= deadline) {
                return McpUiInteractResult(
                    success = false,
                    action = "wait_for",
                    message = "No UI node matched the selector within ${timeoutMs}ms.",
                )
            }
            delay(100L)
        }
    }

    private suspend fun pressBack(action: String): McpUiInteractResult = withContext(Dispatchers.Main) {
        val activity = requireActivity()
        val component = activity as? ComponentActivity
        if (component == null) {
            McpUiInteractResult(
                success = false,
                action = action,
                message = "Foreground activity does not expose an OnBackPressedDispatcher.",
            )
        } else {
            component.onBackPressedDispatcher.onBackPressed()
            McpUiInteractResult(
                success = true,
                action = action,
                message = "Back pressed via OnBackPressedDispatcher.",
                method = "on_back_pressed_dispatcher",
            )
        }
    }

    private suspend fun tap(request: McpUiInteractRequest, longPress: Boolean): McpUiInteractResult {
        val action = if (longPress) "long_press" else "tap"
        // First pass on the main thread: accessibility action when a node matches.
        val accessibilityAttempt = withContext(Dispatchers.Main) {
            val activity = requireActivity()
            if (request.selector.isEmpty) {
                null
            } else {
                val collected = collectLiveNodes(activity, maxNodes = 2000, maxDepth = 64)
                val match = findMcpUiNode(collected.liveNodes.map { it.snapshot }, request.selector)
                if (match == null) {
                    notFound(action, request.selector)
                } else {
                    val live = collected.liveNodes.first { it.snapshot.id == match.id }
                    val performed = live.info.performAction(
                        if (longPress) {
                            AccessibilityNodeInfo.ACTION_LONG_CLICK
                        } else {
                            AccessibilityNodeInfo.ACTION_CLICK
                        },
                    )
                    if (performed) {
                        McpUiInteractResult(
                            success = true,
                            action = action,
                            message = "${if (longPress) "Long-pressed" else "Tapped"} node ${match.id}.",
                            matchedNodeId = match.id,
                            matchedLabel = labelOf(match),
                            method = "accessibility_action",
                        )
                    } else {
                        // Fall through to a synthetic touch at the node center.
                        McpUiInteractResult(
                            success = false,
                            action = action,
                            message = "accessibility_action_declined",
                            matchedNodeId = match.id,
                            matchedLabel = labelOf(match),
                            method = "touch_at:${match.bounds.centerX},${match.bounds.centerY}",
                        )
                    }
                }
            }
        }
        if (accessibilityAttempt != null && accessibilityAttempt.message != "accessibility_action_declined") {
            return accessibilityAttempt
        }
        val center = accessibilityAttempt?.method
            ?.removePrefix("touch_at:")
            ?.split(",")
            ?.mapNotNull { it.toFloatOrNull() }
        val targetX = center?.getOrNull(0) ?: request.x
        val targetY = center?.getOrNull(1) ?: request.y
        if (targetX == null || targetY == null) {
            return McpUiInteractResult(
                success = false,
                action = action,
                message = "$action requires a matching selector or x/y coordinates.",
            )
        }
        dispatchTouchGesture(
            points = listOf(targetX to targetY),
            holdMs = if (longPress) 650L else 60L,
        )
        return McpUiInteractResult(
            success = true,
            action = action,
            message = "${if (longPress) "Long-pressed" else "Tapped"} at " +
                "(${targetX.roundToInt()}, ${targetY.roundToInt()})px via synthetic touch.",
            matchedNodeId = accessibilityAttempt?.matchedNodeId,
            matchedLabel = accessibilityAttempt?.matchedLabel,
            method = "synthetic_touch",
        )
    }

    private suspend fun focus(request: McpUiInteractRequest): McpUiInteractResult {
        if (request.selector.isEmpty) {
            return McpUiInteractResult(
                success = false,
                action = "focus",
                message = "focus requires one of text, contentDescription, or testTag.",
            )
        }
        return withContext(Dispatchers.Main) {
            val collected = collectLiveNodes(requireActivity(), maxNodes = 2000, maxDepth = 64)
            val match = findMcpUiNode(collected.liveNodes.map { it.snapshot }, request.selector)
                ?: return@withContext notFound("focus", request.selector)
            val live = collected.liveNodes.first { it.snapshot.id == match.id }
            val performed = live.info.performAction(AccessibilityNodeInfo.ACTION_FOCUS) ||
                live.info.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
            McpUiInteractResult(
                success = performed,
                action = "focus",
                message = if (performed) {
                    "Focused node ${match.id}."
                } else {
                    "Node ${match.id} declined both ACTION_FOCUS and ACTION_ACCESSIBILITY_FOCUS."
                },
                matchedNodeId = match.id,
                matchedLabel = labelOf(match),
                method = "accessibility_action",
            )
        }
    }

    private suspend fun setText(request: McpUiInteractRequest): McpUiInteractResult {
        val value = request.value
            ?: return McpUiInteractResult(
                success = false,
                action = "text",
                message = "text requires a 'value' argument.",
            )
        return withContext(Dispatchers.Main) {
            val collected = collectLiveNodes(requireActivity(), maxNodes = 2000, maxDepth = 64)
            val snapshots = collected.liveNodes.map { it.snapshot }
            val match = if (!request.selector.isEmpty) {
                findMcpUiNode(snapshots, request.selector)
                    ?: return@withContext notFound("text", request.selector)
            } else {
                snapshots.firstOrNull { it.editable && it.focused }
                    ?: return@withContext McpUiInteractResult(
                        success = false,
                        action = "text",
                        message = "No focused editable node; pass a selector for the target field.",
                    )
            }
            if (match.password) {
                return@withContext McpUiInteractResult(
                    success = false,
                    action = "text",
                    message = "Refusing to set text on password field ${match.id} via MCP.",
                    matchedNodeId = match.id,
                    matchedLabel = labelOf(match),
                )
            }
            if (!match.editable) {
                return@withContext McpUiInteractResult(
                    success = false,
                    action = "text",
                    message = "Node ${match.id} is not editable.",
                    matchedNodeId = match.id,
                    matchedLabel = labelOf(match),
                )
            }
            val live = collected.liveNodes.first { it.snapshot.id == match.id }
            val arguments = Bundle().apply {
                putCharSequence(
                    AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                    value,
                )
            }
            val performed = live.info.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)
            McpUiInteractResult(
                success = performed,
                action = "text",
                message = if (performed) {
                    "Set ${value.length} chars on node ${match.id}."
                } else {
                    "Node ${match.id} declined ACTION_SET_TEXT."
                },
                matchedNodeId = match.id,
                matchedLabel = labelOf(match),
                method = "accessibility_action",
            )
        }
    }

    private suspend fun scroll(request: McpUiInteractRequest): McpUiInteractResult {
        val direction = request.direction?.trim()?.lowercase()?.ifEmpty { null } ?: "down"
        if (direction !in setOf("up", "down", "left", "right", "forward", "backward")) {
            return McpUiInteractResult(
                success = false,
                action = "scroll",
                message = "Unknown scroll direction '$direction'. Use up, down, left, right, forward, or backward.",
            )
        }
        val accessibilityAttempt = withContext(Dispatchers.Main) {
            val activity = requireActivity()
            val collected = collectLiveNodes(activity, maxNodes = 2000, maxDepth = 64)
            val snapshots = collected.liveNodes.map { it.snapshot }
            val target = if (!request.selector.isEmpty) {
                findMcpUiNode(snapshots, request.selector)
            } else {
                snapshots.filter { it.scrollable && it.visible }
                    .maxByOrNull { it.bounds.areaPx }
            }
            if (target == null || !target.scrollable) {
                null
            } else {
                val live = collected.liveNodes.first { it.snapshot.id == target.id }
                val specificAction = when (direction) {
                    "up" -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id
                    "down" -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id
                    "left" -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id
                    "right" -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id
                    "backward" -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                    else -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                }
                val fallbackAction = if (direction == "up" || direction == "left" || direction == "backward") {
                    AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                } else {
                    AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                }
                val performed = live.info.performAction(specificAction) ||
                    live.info.performAction(fallbackAction)
                if (performed) {
                    McpUiInteractResult(
                        success = true,
                        action = "scroll",
                        message = "Scrolled $direction on node ${target.id}.",
                        matchedNodeId = target.id,
                        matchedLabel = labelOf(target),
                        method = "accessibility_action",
                    )
                } else {
                    null
                }
            }
        }
        if (accessibilityAttempt != null) return accessibilityAttempt
        // Gesture fallback: finger moves opposite the desired content direction.
        val size = withContext(Dispatchers.Main) {
            val decor = requireActivity().window.decorView
            decor.width to decor.height
        }
        val (width, height) = size
        if (width <= 0 || height <= 0) {
            return McpUiInteractResult(
                success = false,
                action = "scroll",
                message = "No scrollable node accepted the action and the window has no size for a gesture.",
            )
        }
        val centerX = request.x ?: width / 2f
        val centerY = request.y ?: height / 2f
        val dx = width * 0.35f
        val dy = height * 0.35f
        val (startX, startY, endX, endY) = when (direction) {
            "up", "backward" -> listOf(centerX, centerY - dy, centerX, centerY + dy)
            "left" -> listOf(centerX - dx, centerY, centerX + dx, centerY)
            "right" -> listOf(centerX + dx, centerY, centerX - dx, centerY)
            else -> listOf(centerX, centerY + dy, centerX, centerY - dy)
        }
        dispatchTouchGesture(
            points = interpolatedPoints(startX, startY, endX, endY, steps = 10),
            holdMs = 0L,
        )
        return McpUiInteractResult(
            success = true,
            action = "scroll",
            message = "Scrolled $direction via synthetic swipe gesture.",
            method = "synthetic_touch",
        )
    }

    private suspend fun swipe(request: McpUiInteractRequest): McpUiInteractResult {
        val direction = request.direction?.trim()?.lowercase()?.ifEmpty { null }
        val hasCoords = request.x != null && request.y != null && request.x2 != null && request.y2 != null
        if (!hasCoords && direction == null) {
            return McpUiInteractResult(
                success = false,
                action = "swipe",
                message = "swipe requires x/y/x2/y2 coordinates or a direction.",
            )
        }
        val size = withContext(Dispatchers.Main) {
            val decor = requireActivity().window.decorView
            decor.width to decor.height
        }
        val (width, height) = size
        val startX: Float
        val startY: Float
        val endX: Float
        val endY: Float
        if (hasCoords) {
            startX = request.x!!
            startY = request.y!!
            endX = request.x2!!
            endY = request.y2!!
        } else {
            val centerX = width / 2f
            val centerY = height / 2f
            val dx = width * 0.35f
            val dy = height * 0.35f
            val points = when (direction) {
                "up" -> listOf(centerX, centerY + dy, centerX, centerY - dy)

                "down" -> listOf(centerX, centerY - dy, centerX, centerY + dy)

                "left" -> listOf(centerX + dx, centerY, centerX - dx, centerY)

                "right" -> listOf(centerX - dx, centerY, centerX + dx, centerY)

                else -> return McpUiInteractResult(
                    success = false,
                    action = "swipe",
                    message = "Unknown swipe direction '$direction'. Use up, down, left, or right.",
                )
            }
            startX = points[0]
            startY = points[1]
            endX = points[2]
            endY = points[3]
        }
        dispatchTouchGesture(
            points = interpolatedPoints(startX, startY, endX, endY, steps = 12),
            holdMs = 0L,
        )
        return McpUiInteractResult(
            success = true,
            action = "swipe",
            message = "Swiped from (${startX.roundToInt()}, ${startY.roundToInt()}) to " +
                "(${endX.roundToInt()}, ${endY.roundToInt()})px.",
            method = "synthetic_touch",
        )
    }

    private fun interpolatedPoints(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        steps: Int,
    ): List<Pair<Float, Float>> = (0..steps).map { step ->
        val fraction = step.toFloat() / steps.toFloat()
        (startX + (endX - startX) * fraction) to (startY + (endY - startY) * fraction)
    }

    private suspend fun dispatchTouchGesture(points: List<Pair<Float, Float>>, holdMs: Long) {
        if (points.isEmpty()) return
        val decor = withContext(Dispatchers.Main) { requireActivity().window.decorView }
        val downTime = SystemClock.uptimeMillis()
        dispatchTouch(decor, MotionEvent.ACTION_DOWN, points.first(), downTime)
        if (points.size == 1 && holdMs > 0L) {
            delay(holdMs)
        }
        for (point in points.drop(1)) {
            delay(16L)
            dispatchTouch(decor, MotionEvent.ACTION_MOVE, point, downTime)
        }
        dispatchTouch(decor, MotionEvent.ACTION_UP, points.last(), downTime)
    }

    private suspend fun dispatchTouch(
        decor: View,
        action: Int,
        point: Pair<Float, Float>,
        downTime: Long,
    ) {
        withContext(Dispatchers.Main) {
            val event = MotionEvent.obtain(
                downTime,
                SystemClock.uptimeMillis(),
                action,
                point.first,
                point.second,
                0,
            )
            try {
                val _ = decor.dispatchTouchEvent(event)
            } finally {
                event.recycle()
            }
        }
    }
}
