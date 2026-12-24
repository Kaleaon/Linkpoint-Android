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
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import androidx.core.view.isNotEmpty
import androidx.core.view.isVisible
import app.linkpoint.core.DeviceTier
import kotlinx.coroutines.CancellationException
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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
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
    val windowIndex: Int = 0,
    val windowOffsetX: Int = 0,
    val windowOffsetY: Int = 0,
    val occluded: Boolean = false,
) {
    /** Compose testTag, exposed as the accessibility view-id resource name. */
    val testTag: String? get() = viewIdResourceName

    fun isAncestorOf(other: McpUiNodeSnapshot): Boolean = other.id.startsWith("$id/")
}

data class McpUiWindowDescriptor<T>(
    val root: T,
    val attachedToWindow: Boolean,
    val visible: Boolean,
    val widthPx: Int,
    val heightPx: Int,
    val screenX: Int = 0,
    val screenY: Int = 0,
    val isModal: Boolean = false,
) {
    val isEligible: Boolean
        get() = attachedToWindow && visible && widthPx > 0 && heightPx > 0
}

/**
 * Filters visible, attached, non-zero-size app root windows while preserving bottom-to-top
 * z-order, falling back to [fallback] when no global window views are eligible.
 */
fun <T> resolveMcpActiveWindowRoots(
    globalWindows: List<McpUiWindowDescriptor<T>>,
    fallback: T,
): List<T> {
    val eligible = globalWindows.filter { it.isEligible }.map { it.root }
    return eligible.ifEmpty { listOf(fallback) }
}

data class McpUiWindowFrame<T>(
    val root: T,
    val bounds: McpUiBounds,
    val isModal: Boolean = false,
)

/**
 * Picks the topmost window (from bottom-to-top [windows]) that should receive a synthetic
 * touch at shared activity-window coordinates `(x, y)`. Walks top-down: the first window
 * whose bounds contain `(x, y)` wins, and a modal window intercepts outside touches instead
 * of leaking them to occluded background windows. Falls back to the topmost window if none
 * match.
 */
fun <T> resolveMcpTouchTargetWindow(
    windows: List<McpUiWindowFrame<T>>,
    x: Float,
    y: Float,
): McpUiWindowFrame<T>? {
    if (windows.isEmpty()) return null
    for (window in windows.asReversed()) {
        val b = window.bounds
        val contains = x >= b.left && x <= b.right && y >= b.top && y <= b.bottom
        if (contains || window.isModal) {
            return window
        }
    }
    return windows.last()
}

/**
 * Translates shared activity-window coordinates `(x, y)` into the owning window's local
 * coordinate space by subtracting its screen offset relative to the activity decor view.
 */
fun translateToWindowLocal(
    x: Float,
    y: Float,
    windowOffsetX: Int,
    windowOffsetY: Int,
): Pair<Float, Float> = (x - windowOffsetX) to (y - windowOffsetY)

private val PROTECTED_MCP_GOVERNANCE_TAGS = setOf(
    "mcp_approval_card",
    "mcp_approve_once_button",
    "mcp_approve_session_button",
    "mcp_deny_button",
    "mcp_extend_button",
    "mcp_approval_kill_button",
    "world_mcp_kill_switch_chip",
    "world_mcp_agent_chip",
    "mcp_control_center_list",
)

fun isProtectedMcpGovernanceNode(node: McpUiNodeSnapshot): Boolean {
    val tag = node.testTag?.trim()?.lowercase() ?: return false
    return tag in PROTECTED_MCP_GOVERNANCE_TAGS ||
        tag.startsWith("mcp_") ||
        tag.startsWith("world_mcp_")
}

/**
 * Returns true if [target] is a protected MCP governance control (such as
 * `McpApprovalOverlayCard` or its buttons) or a descendant of one in [nodes].
 */
fun isProtectedMcpGovernanceTarget(
    target: McpUiNodeSnapshot,
    nodes: List<McpUiNodeSnapshot>,
): Boolean {
    if (isProtectedMcpGovernanceNode(target)) return true
    return nodes.any { ancestor ->
        isProtectedMcpGovernanceNode(ancestor) && ancestor.isAncestorOf(target)
    }
}

/**
 * Returns the topmost visible protected MCP governance node whose bounds contain `(x, y)`
 * in shared activity-window coordinates, if any.
 */
fun findProtectedMcpGovernanceAtPoint(
    nodes: List<McpUiNodeSnapshot>,
    x: Float,
    y: Float,
): McpUiNodeSnapshot? = nodes.firstOrNull { node ->
    node.visible &&
        !node.occluded &&
        node.bounds.areaPx > 0L &&
        isProtectedMcpGovernanceNode(node) &&
        x >= node.bounds.left &&
        x <= node.bounds.right &&
        y >= node.bounds.top &&
        y <= node.bounds.bottom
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
    val visible = nodes.filter { it.visible && !it.occluded }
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
            if (a.windowIndex != b.windowIndex) continue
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

private const val PROTECTED_APPROVAL_TAG_PREFIX = "mcp_approve_"

/** True when [testTag] targets a human-only MCP approval control (`mcp_approve_*`). */
fun isProtectedMcpApprovalTag(testTag: String?): Boolean = testTag?.trim()?.startsWith(PROTECTED_APPROVAL_TAG_PREFIX, ignoreCase = true) == true

/**
 * True when [node] (or any of its ancestors in [nodes]) is a human-only MCP approval
 * control (`mcp_approve_*`).
 */
fun isProtectedMcpApprovalNode(
    node: McpUiNodeSnapshot,
    nodes: List<McpUiNodeSnapshot> = emptyList(),
): Boolean {
    if (isProtectedMcpApprovalTag(node.testTag)) return true
    return nodes.any { ancestor ->
        isProtectedMcpApprovalTag(ancestor.testTag) && ancestor.isAncestorOf(node)
    }
}

/**
 * Finds a node matching every supplied selector criterion: exact (case-insensitive) matches
 * first, then substring matches. Ties prefer visible, enabled, clickable, then smaller area.
 * Human-only MCP approval controls (`mcp_approve_*`) are never matched.
 */
fun findMcpUiNode(
    nodes: List<McpUiNodeSnapshot>,
    selector: McpUiSelector,
): McpUiNodeSnapshot? {
    if (selector.isEmpty || isProtectedMcpApprovalTag(selector.testTag)) return null
    val eligibleNodes = nodes.filterNot { node -> isProtectedMcpApprovalNode(node, nodes) }
    if (eligibleNodes.isEmpty()) return null
    fun criteria(node: McpUiNodeSnapshot): List<Pair<String?, String>> {
        val out = ArrayList<Pair<String?, String>>()
        selector.text?.takeIf { it.isNotBlank() }?.let { out += node.text to it }
        selector.contentDescription?.takeIf { it.isNotBlank() }?.let { out += node.contentDescription to it }
        selector.testTag?.takeIf { it.isNotBlank() }?.let { out += node.testTag to it }
        return out
    }
    val rank = compareBy<McpUiNodeSnapshot> { it.occluded }
        .thenByDescending { it.windowIndex }
        .thenByDescending { it.visible }
        .thenByDescending { it.enabled }
        .thenByDescending { it.clickable }
        .thenBy { if (it.bounds.areaPx == 0L) Long.MAX_VALUE else it.bounds.areaPx }
    val exact = eligibleNodes.filter { node ->
        criteria(node).all { (value, query) -> value?.trim().equals(query.trim(), ignoreCase = true) }
    }
    if (exact.isNotEmpty()) return exact.sortedWith(rank).first()
    val substring = eligibleNodes.filter { node ->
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
    val byId = nodes.associateBy { it.id }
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
            // A sensitive label (e.g. "Bearer token") usually sits beside its value in a
            // shared container; the value node itself carries no keyword. Mask the
            // parent container bounds as well so the revealed value cannot escape.
            if (reason == "sensitive_keyword") {
                val parent = byId[node.id.substringBeforeLast('/', "")]
                if (parent != null && parent.visible && parent.bounds.areaPx > 0L &&
                    seen.add(parent.id)
                ) {
                    out += McpUiRedaction(
                        nodeId = parent.id,
                        bounds = parent.bounds,
                        reason = "sensitive_container",
                    )
                }
            }
        }
    }
    return out
}

/**
 * Masks the text of value nodes sitting beside a sensitive label (same parent): the
 * MCP screen renders a revealed token as a plain text node next to its "token" label,
 * so keyword checks on the value node alone never fire.
 */
fun maskSensitiveSiblingText(nodes: List<McpUiNodeSnapshot>): List<McpUiNodeSnapshot> {
    fun isSensitiveLabel(node: McpUiNodeSnapshot): Boolean = listOfNotNull(node.text, node.contentDescription, node.hintText, node.testTag)
        .any { haystack -> SENSITIVE_KEYWORDS.any { haystack.contains(it, ignoreCase = true) } }
    val sensitiveParents = nodes.filter(::isSensitiveLabel)
        .map { it.id.substringBeforeLast('/', "") }
        .filter { it.isNotEmpty() }
        .toSet()
    if (sensitiveParents.isEmpty()) return nodes
    return nodes.map { node ->
        val parent = node.id.substringBeforeLast('/', "")
        if (parent in sensitiveParents && !isSensitiveLabel(node) && node.text != null) {
            node.copy(text = "••••••")
        } else {
            node
        }
    }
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
        if (windowIndex != 0 || windowOffsetX != 0 || windowOffsetY != 0) {
            put("windowIndex", windowIndex)
            put(
                "windowOffsetPx",
                buildJsonObject {
                    put("x", windowOffsetX)
                    put("y", windowOffsetY)
                },
            )
        }
        if (occluded) {
            put("occluded", true)
        }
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

/**
 * Android-free PixelCopy lifecycle helper shared by [McpUiAutomation.pixelCopyWindow] and JVM
 * unit tests. Guards [recycle] to run at most once, catches synchronous [IllegalArgumentException]
 * and [RuntimeException] throws from [requestCopy] while rethrowing [CancellationException], and
 * preserves listener-owned recycling on timeout.
 */
internal suspend fun <T : Any> awaitMcpPixelCopy(
    bitmap: T,
    timeoutMs: Long = 3_000L,
    successCode: Int = 0,
    errorUnknownCode: Int = 1,
    recycle: (T) -> Unit,
    requestCopy: (bitmap: T, onFinished: (Int) -> Unit) -> Unit,
): T? {
    val recycled = AtomicBoolean(false)
    fun recycleOnce() {
        if (recycled.compareAndSet(false, true)) {
            recycle(bitmap)
        }
    }
    val result = withTimeoutOrNull(timeoutMs) {
        suspendCancellableCoroutine<Int> { continuation ->
            try {
                requestCopy(bitmap) { copyResult ->
                    if (continuation.isActive) {
                        continuation.resume(copyResult)
                    } else {
                        // Timed out or cancelled while PixelCopy was still
                        // writing: the listener owns recycling now, exactly once.
                        recycleOnce()
                    }
                }
            } catch (ce: CancellationException) {
                recycleOnce()
                throw ce
            } catch (_: IllegalArgumentException) {
                recycleOnce()
                if (continuation.isActive) {
                    continuation.resume(errorUnknownCode)
                }
            } catch (_: RuntimeException) {
                recycleOnce()
                if (continuation.isActive) {
                    continuation.resume(errorUnknownCode)
                }
            }
        }
    }
    return when (result) {
        successCode -> bitmap

        null -> {
            // Timeout: PixelCopy may still write into the bitmap, so do not
            // recycle here; the listener above recycles when it fires.
            null
        }

        else -> {
            // Failure code: the listener already fired (or requestCopy failed
            // synchronously), so recycling is safe.
            recycleOnce()
            null
        }
    }
}

object McpUiAutomation {

    @Volatile
    private var activityRef: WeakReference<Activity>? = null

    private val activeSyntheticDispatchDepth = AtomicInteger(0)

    /**
     * True while [McpUiAutomation] is actively dispatching synthetic semantics,
     * accessibility, back, or touch input in-process. Human-only controls (such as
     * MCP approval buttons) check this flag to ignore automated taps.
     */
    val isSyntheticInputActive: Boolean
        get() = activeSyntheticDispatchDepth.get() > 0

    internal fun <T> withSyntheticInputDispatch(block: () -> T): T {
        val _ = activeSyntheticDispatchDepth.incrementAndGet()
        try {
            return block()
        } finally {
            val _ = activeSyntheticDispatchDepth.decrementAndGet()
        }
    }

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
        val rootView: View,
        val windowOffsetX: Int,
        val windowOffsetY: Int,
        /** In-process action dispatch (semantics action or View accessibility action). */
        val perform: (action: Int, arguments: Bundle?) -> Boolean,
    ) {
        fun performAction(action: Int): Boolean = withSyntheticInputDispatch { perform(action, null) }
        fun performAction(action: Int, arguments: Bundle): Boolean = withSyntheticInputDispatch { perform(action, arguments) }
    }

    private class CollectedTree(
        val liveNodes: List<LiveNode>,
        val truncated: Boolean,
        val windowWidthPx: Int,
        val windowHeightPx: Int,
        val density: Float,
    )

    /**
     * Discovers visible in-process root views attached to the current app process
     * (including Compose `Dialog`/`Popup` windows) ordered bottom-to-top, falling back
     * to `activity.window.decorView` when no global window views are eligible.
     */
    internal fun resolveActiveRootViews(activity: Activity): List<View> {
        val decor = activity.window.decorView
        val globalViews = runCatching { WindowInspector.getGlobalWindowViews() }
            .getOrElse { emptyList() }
        val descriptors = globalViews.map { view ->
            McpUiWindowDescriptor(
                root = view,
                attachedToWindow = view.isAttachedToWindow,
                visible = view.isVisible,
                widthPx = view.width,
                heightPx = view.height,
            )
        }
        return resolveMcpActiveWindowRoots(descriptors, fallback = decor)
    }

    private fun isModalWindowRoot(view: View, activityDecor: View): Boolean {
        if (view === activityDecor) return false
        val lp = view.layoutParams as? WindowManager.LayoutParams
        if (lp != null) {
            val notTouchModal = (lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL) != 0
            val dimsBehind = (lp.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0
            return !notTouchModal || dimsBehind
        }
        return view.javaClass.name.contains("Dialog", ignoreCase = true)
    }

    private fun activeWindowFrames(activity: Activity): List<McpUiWindowFrame<View>> {
        val decor = activity.window.decorView
        val decorScreen = IntArray(2)
        decor.getLocationOnScreen(decorScreen)
        val rootViews = resolveActiveRootViews(activity)
        return rootViews.map { rootView ->
            val rootScreen = IntArray(2)
            rootView.getLocationOnScreen(rootScreen)
            val offsetX = rootScreen[0] - decorScreen[0]
            val offsetY = rootScreen[1] - decorScreen[1]
            McpUiWindowFrame(
                root = rootView,
                bounds = McpUiBounds(
                    left = offsetX,
                    top = offsetY,
                    right = offsetX + rootView.width,
                    bottom = offsetY + rootView.height,
                ),
                isModal = isModalWindowRoot(rootView, decor),
            )
        }
    }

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

    /**
     * In-process tree walk. A locally created [AccessibilityNodeInfo] is unsealed and
     * has no accessibility connection, so `getChild()`/`performAction()` on it throw;
     * instead this walks the View hierarchy directly and, for Compose hosts, the
     * semantics tree (the same nodes TalkBack would see), dispatching actions through
     * semantics actions or [View.performAccessibilityAction].
     */
    // isChecked has no non-deprecated equivalent across supported API levels.
    @Suppress("DEPRECATION")
    private fun collectLiveNodes(activity: Activity, maxNodes: Int, maxDepth: Int): CollectedTree {
        val decor = activity.window.decorView
        val density = activity.resources.displayMetrics.density
        val decorScreen = IntArray(2)
        decor.getLocationOnScreen(decorScreen)
        val rootViews = resolveActiveRootViews(activity)
        val multiWindow = rootViews.size > 1
        val out = ArrayList<LiveNode>()
        var truncated = false

        fun addNode(
            snapshot: McpUiNodeSnapshot,
            rootView: View,
            windowOffsetX: Int,
            windowOffsetY: Int,
            perform: (Int, Bundle?) -> Boolean,
        ): Boolean {
            if (out.size >= maxNodes) {
                truncated = true
                return false
            }
            out += LiveNode(snapshot, rootView, windowOffsetX, windowOffsetY, perform)
            return true
        }

        fun semanticsOwnerOf(view: View): SemanticsOwner? {
            // AndroidComposeView is internal; its semanticsOwner is the public
            // SemanticsOwner interface. Reflection is the in-process route to the
            // same tree an accessibility service would receive.
            if (!view.javaClass.name.contains("AndroidComposeView")) return null
            return runCatching {
                val method = view.javaClass.methods.firstOrNull { it.name == "getSemanticsOwner" }
                    ?: view.javaClass.getDeclaredMethod("getSemanticsOwner")
                        .apply { isAccessible = true }
                method.invoke(view) as? SemanticsOwner
            }.getOrNull()
        }

        // Walk visible windows top-down so the topmost Dialog/Popup is always collected first
        // and lower windows covered by a modal dialog are marked occluded.
        var occludedByHigherModal = false
        for (winIdx in rootViews.lastIndex downTo 0) {
            val rootView = rootViews[winIdx]
            val rootScreen = IntArray(2)
            rootView.getLocationOnScreen(rootScreen)
            val rootWindowLoc = IntArray(2)
            rootView.getLocationInWindow(rootWindowLoc)
            val windowOffsetX = rootScreen[0] - decorScreen[0]
            val windowOffsetY = rootScreen[1] - decorScreen[1]
            val isOccluded = occludedByHigherModal

            fun walkSemantics(node: SemanticsNode, id: String, depth: Int) {
                val config = node.config
                val boundsInWindow = node.boundsInWindow
                val bounds = McpUiBounds(
                    left = boundsInWindow.left.roundToInt() - rootWindowLoc[0] + windowOffsetX,
                    top = boundsInWindow.top.roundToInt() - rootWindowLoc[1] + windowOffsetY,
                    right = boundsInWindow.right.roundToInt() - rootWindowLoc[0] + windowOffsetX,
                    bottom = boundsInWindow.bottom.roundToInt() - rootWindowLoc[1] + windowOffsetY,
                )
                val isPassword = SemanticsProperties.Password in config
                val text = config.getOrNull(SemanticsProperties.EditableText)?.text
                    ?: config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }
                val role = config.getOrNull(SemanticsProperties.Role)
                val toggleState = config.getOrNull(SemanticsProperties.ToggleableState)
                val snapshot = McpUiNodeSnapshot(
                    id = id,
                    depth = depth,
                    text = if (isPassword && text != null) "••••••" else text,
                    contentDescription = config.getOrNull(SemanticsProperties.ContentDescription)
                        ?.joinToString(" "),
                    className = role?.toString(),
                    viewIdResourceName = config.getOrNull(SemanticsProperties.TestTag),
                    hintText = null,
                    bounds = bounds,
                    clickable = SemanticsActions.OnClick in config ||
                        SemanticsActions.OnLongClick in config,
                    enabled = SemanticsProperties.Disabled !in config,
                    focused = config.getOrNull(SemanticsProperties.Focused) == true,
                    selected = config.getOrNull(SemanticsProperties.Selected) == true,
                    scrollable = SemanticsActions.ScrollBy in config,
                    checkable = toggleState != null,
                    checked = toggleState == ToggleableState.On,
                    visible = bounds.width > 0 && bounds.height > 0,
                    password = isPassword,
                    editable = SemanticsProperties.EditableText in config,
                    windowIndex = winIdx,
                    windowOffsetX = windowOffsetX,
                    windowOffsetY = windowOffsetY,
                    occluded = isOccluded,
                )
                val perform: (Int, Bundle?) -> Boolean = { action, arguments ->
                    when (action) {
                        AccessibilityNodeInfo.ACTION_CLICK ->
                            config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true

                        AccessibilityNodeInfo.ACTION_LONG_CLICK ->
                            config.getOrNull(SemanticsActions.OnLongClick)?.action?.invoke() == true

                        AccessibilityNodeInfo.ACTION_FOCUS,
                        AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS,
                        -> config.getOrNull(SemanticsActions.RequestFocus)?.action?.invoke() == true

                        AccessibilityNodeInfo.ACTION_SET_TEXT -> {
                            val value = arguments?.getCharSequence(
                                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                            )?.toString()
                            val setText = config.getOrNull(SemanticsActions.SetText)?.action
                            value != null && setText != null &&
                                setText(AnnotatedString(value))
                        }

                        AccessibilityNodeInfo.ACTION_SCROLL_FORWARD,
                        AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id,
                        -> config.getOrNull(SemanticsActions.ScrollBy)?.action
                            ?.invoke(0f, bounds.height.coerceAtLeast(1).toFloat()) == true

                        AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD,
                        AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id,
                        -> config.getOrNull(SemanticsActions.ScrollBy)?.action
                            ?.invoke(0f, -bounds.height.coerceAtLeast(1).toFloat()) == true

                        AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id ->
                            config.getOrNull(SemanticsActions.ScrollBy)?.action
                                ?.invoke(-bounds.width.coerceAtLeast(1).toFloat(), 0f) == true

                        AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id ->
                            config.getOrNull(SemanticsActions.ScrollBy)?.action
                                ?.invoke(bounds.width.coerceAtLeast(1).toFloat(), 0f) == true

                        else -> false
                    }
                }
                if (!addNode(snapshot, rootView, windowOffsetX, windowOffsetY, perform)) return
                if (depth >= maxDepth) {
                    if (node.children.isNotEmpty()) truncated = true
                    return
                }
                node.children.forEachIndexed { index, child ->
                    walkSemantics(child, "$id/$index", depth + 1)
                }
            }

            fun walkView(view: View, id: String, depth: Int) {
                val owner = semanticsOwnerOf(view)
                if (owner != null) {
                    walkSemantics(owner.rootSemanticsNode, id, depth)
                    return
                }
                val info = runCatching { view.createAccessibilityNodeInfo() }.getOrNull()
                val rect = Rect()
                info?.getBoundsInScreen(rect)
                val bounds = if (info != null && !rect.isEmpty) {
                    McpUiBounds(
                        left = rect.left - decorScreen[0],
                        top = rect.top - decorScreen[1],
                        right = rect.right - decorScreen[0],
                        bottom = rect.bottom - decorScreen[1],
                    )
                } else {
                    val loc = IntArray(2)
                    view.getLocationInWindow(loc)
                    val left = loc[0] - rootWindowLoc[0] + windowOffsetX
                    val top = loc[1] - rootWindowLoc[1] + windowOffsetY
                    McpUiBounds(
                        left = left,
                        top = top,
                        right = left + view.width,
                        bottom = top + view.height,
                    )
                }
                val rawText = info?.text?.toString()
                val snapshot = McpUiNodeSnapshot(
                    id = id,
                    depth = depth,
                    text = if (info?.isPassword == true && rawText != null) "••••••" else rawText,
                    contentDescription = info?.contentDescription?.toString()
                        ?: view.contentDescription?.toString(),
                    className = info?.className?.toString() ?: view.javaClass.name,
                    viewIdResourceName = info?.viewIdResourceName,
                    hintText = info?.hintText?.toString(),
                    bounds = bounds,
                    clickable = info?.isClickable ?: view.isClickable,
                    enabled = info?.isEnabled ?: view.isEnabled,
                    focused = info?.isFocused ?: view.isFocused,
                    selected = info?.isSelected ?: view.isSelected,
                    scrollable = info?.isScrollable ?: false,
                    checkable = info?.isCheckable ?: false,
                    checked = info?.isChecked ?: false,
                    visible = view.isVisible && view.width > 0 && view.height > 0,
                    password = info?.isPassword ?: false,
                    editable = info?.isEditable ?: false,
                    windowIndex = winIdx,
                    windowOffsetX = windowOffsetX,
                    windowOffsetY = windowOffsetY,
                    occluded = isOccluded,
                )
                if (!addNode(snapshot, rootView, windowOffsetX, windowOffsetY) { action, arguments ->
                        view.performAccessibilityAction(action, arguments)
                    }
                ) {
                    return
                }
                if (depth >= maxDepth) {
                    if (view is ViewGroup && view.isNotEmpty()) truncated = true
                    return
                }
                if (view is ViewGroup) {
                    for (index in 0 until view.childCount) {
                        walkView(view.getChildAt(index), "$id/$index", depth + 1)
                    }
                }
            }

            val rootId = if (multiWindow) "w$winIdx" else "0"
            walkView(rootView, rootId, 0)
            if (winIdx > 0 && isModalWindowRoot(rootView, decor)) {
                occludedByHigherModal = true
            }
        }

        val masked = maskSensitiveSiblingText(out.map { it.snapshot })
        val liveNodes = out.mapIndexed { index, live ->
            LiveNode(
                snapshot = masked[index],
                rootView = live.rootView,
                windowOffsetX = live.windowOffsetX,
                windowOffsetY = live.windowOffsetY,
                perform = live.perform,
            )
        }
        return CollectedTree(
            liveNodes = liveNodes,
            truncated = truncated,
            windowWidthPx = decor.width,
            windowHeightPx = decor.height,
            density = density,
        )
    }

    private class CapturedFrame(
        val bitmap: Bitmap,
        val nodes: List<McpUiNodeSnapshot>,
        val method: String,
        val secondaryWindowCount: Int,
        val failedSecondaryWindowCount: Int,
        val cappedMaxWidth: Int,
    )

    /**
     * Full-window JPEG capture. PixelCopy (API 26+, minSdk is 29) first, decorView
     * draw-to-bitmap as fallback; secondary Dialog/Popup windows are composited on top in
     * z-order, and sensitive/chat bounds across all visible windows are blacked out before
     * downscaling.
     */
    suspend fun captureUi(
        redactSensitive: Boolean = true,
        redactChat: Boolean = false,
        maxWidthPx: Int = 1080,
    ): McpUiCaptureResult {
        val captured = withContext(Dispatchers.Main) {
            val activity = requireActivity()
            val deviceTier = resolveCaptureDeviceTier(activity)
            val cappedMaxWidth = clampMcpUiCaptureMaxWidth(maxWidthPx, deviceTier)
            val decor = activity.window.decorView
            val width = decor.width
            val height = decor.height
            if (width <= 0 || height <= 0) {
                throw IllegalStateException("Foreground window has no laid-out size yet (${width}x$height).")
            }
            val collected = collectLiveNodes(activity, maxNodes = 2000, maxDepth = 64)
            val pixelCopy = pixelCopyWindow(activity, width, height)
            val bitmap = pixelCopy ?: drawDecorToBitmap(decor, width, height)
            val baseMethod = if (pixelCopy != null) "pixel_copy" else "decor_draw"
            val rootViews = resolveActiveRootViews(activity)
            val secondaryViews = rootViews.filter { it !== decor }
            var failedSecondaryCount = 0
            if (secondaryViews.isNotEmpty()) {
                val decorScreen = IntArray(2)
                decor.getLocationOnScreen(decorScreen)
                val canvas = Canvas(bitmap)
                for (secondary in secondaryViews) {
                    val secScreen = IntArray(2)
                    secondary.getLocationOnScreen(secScreen)
                    val offsetX = secScreen[0] - decorScreen[0]
                    val offsetY = secScreen[1] - decorScreen[1]
                    val lp = secondary.layoutParams as? WindowManager.LayoutParams
                    if (lp != null && (lp.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0) {
                        val dimAlpha = (lp.dimAmount.coerceIn(0f, 1f) * 255f).roundToInt()
                        if (dimAlpha > 0) {
                            canvas.drawColor(Color.argb(dimAlpha, 0, 0, 0))
                        }
                    }
                    val saveCount = canvas.save()
                    canvas.translate(offsetX.toFloat(), offsetY.toFloat())
                    val drawn = runCatching { secondary.draw(canvas) }.isSuccess
                    canvas.restoreToCount(saveCount)
                    if (!drawn) {
                        failedSecondaryCount++
                    }
                }
            }
            val method = if (secondaryViews.isNotEmpty()) "${baseMethod}_composite" else baseMethod
            CapturedFrame(
                bitmap = bitmap,
                nodes = collected.liveNodes.map { it.snapshot },
                method = method,
                secondaryWindowCount = secondaryViews.size,
                failedSecondaryWindowCount = failedSecondaryCount,
                cappedMaxWidth = cappedMaxWidth,
            )
        }
        val bitmap = captured.bitmap
        val nodes = captured.nodes
        val method = captured.method
        val cappedMaxWidth = captured.cappedMaxWidth
        return withContext(Dispatchers.Default) {
            val redactions = mcpUiRedactionBounds(nodes, redactSensitive, redactChat)
            val sourceWidth = bitmap.width
            val sourceHeight = bitmap.height
            if (redactions.isNotEmpty()) {
                try {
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
                } catch (t: Throwable) {
                    if (!bitmap.isRecycled) bitmap.recycle()
                    throw t
                }
            }
            scaleAndEncodeMcpCapture(
                source = bitmap,
                sourceWidth = sourceWidth,
                sourceHeight = sourceHeight,
                maxWidthPx = cappedMaxWidth,
                scale = { src, targetW, targetH -> src.scale(targetW, targetH) },
                recycle = Bitmap::recycle,
                isRecycled = Bitmap::isRecycled,
            ) { encodeTarget ->
                val stream = ByteArrayOutputStream()
                val encoded = encodeTarget.compress(Bitmap.CompressFormat.JPEG, 80, stream)
                if (!encoded) {
                    throw IllegalStateException("JPEG encoding of the UI capture failed.")
                }
                val chatApplied = redactions.any { it.reason == "chat" }
                val limitations = ArrayList<String>()
                if (captured.failedSecondaryWindowCount > 0) {
                    limitations += "${captured.failedSecondaryWindowCount} of ${captured.secondaryWindowCount} " +
                        "secondary dialog/popup window(s) could not be composited into the capture."
                } else if (captured.secondaryWindowCount > 0) {
                    limitations += "Composited ${captured.secondaryWindowCount} secondary dialog/popup " +
                        "window(s) onto the activity capture; SurfaceView/3D content inside secondary " +
                        "windows may not appear."
                }
                if (redactChat && !chatApplied) {
                    limitations += "redactChat was requested but no chat-like nodes " +
                        "(testTag/contentDescription mentioning chat/message/conversation) were " +
                        "identifiable, so chat text may remain visible."
                }
                if (method.startsWith("decor_draw")) {
                    limitations += "PixelCopy failed; decorView draw fallback used, so " +
                        "SurfaceView/3D content may be missing or black."
                }
                McpUiCaptureResult(
                    jpegBytes = stream.toByteArray(),
                    widthPx = encodeTarget.width,
                    heightPx = encodeTarget.height,
                    sourceWidthPx = sourceWidth,
                    sourceHeightPx = sourceHeight,
                    method = method,
                    redactions = redactions,
                    chatRedactionRequested = redactChat,
                    chatRedactionApplied = chatApplied,
                    limitation = limitations.takeIf { it.isNotEmpty() }?.joinToString(" "),
                )
            }
        }
    }

    private fun resolveCaptureDeviceTier(activity: Activity): DeviceTier = ((activity.application as? LinkpointApp) ?: (activity.applicationContext as? LinkpointApp))?.deviceTier
        ?: DeviceTier.STANDARD

    private suspend fun pixelCopyWindow(activity: Activity, width: Int, height: Int): Bitmap? {
        val bitmap = createBitmap(width, height)
        return awaitMcpPixelCopy(
            bitmap = bitmap,
            timeoutMs = 3_000L,
            successCode = PixelCopy.SUCCESS,
            errorUnknownCode = PixelCopy.ERROR_UNKNOWN,
            recycle = Bitmap::recycle,
        ) { target, onFinished ->
            PixelCopy.request(
                activity.window,
                target,
                { copyResult -> onFinished(copyResult) },
                Handler(Looper.getMainLooper()),
            )
        }
    }

    private fun drawDecorToBitmap(decor: View, width: Int, height: Int): Bitmap {
        val bitmap = createBitmap(width, height)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLACK)
        decor.draw(canvas)
        return bitmap
    }

    /** Executes one UI automation action. All view/accessibility work runs on the main thread. */
    suspend fun interact(request: McpUiInteractRequest): McpUiInteractResult {
        val action = request.action.trim().lowercase()
        if (isProtectedMcpApprovalTag(request.selector.testTag)) {
            return McpUiInteractResult(
                success = false,
                action = action,
                message = "Refusing automated '$action' targeting protected MCP approval control '${request.selector.testTag}'.",
            )
        }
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

    private fun notFound(action: String, selector: McpUiSelector): McpUiInteractResult {
        val descField = "contentDescription"
        return McpUiInteractResult(
            success = false,
            action = action,
            message = "No UI node matched selector text=${selector.text} " +
                "$descField=${selector.contentDescription} testTag=${selector.testTag}.",
        )
    }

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
            withSyntheticInputDispatch {
                component.onBackPressedDispatcher.onBackPressed()
            }
            McpUiInteractResult(
                success = true,
                action = action,
                message = "Back pressed via OnBackPressedDispatcher.",
                method = "on_back_pressed_dispatcher",
            )
        }
    }

    private fun protectedGovernanceRefusal(
        action: String,
        node: McpUiNodeSnapshot,
    ): McpUiInteractResult = McpUiInteractResult(
        success = false,
        action = action,
        message = "Refusing '$action' on protected MCP governance control ${node.id} " +
            "(${node.testTag ?: labelOf(node) ?: "governance"}): approval and safety " +
            "overlays are user-only and cannot be driven by automated input.",
        matchedNodeId = node.id,
        matchedLabel = labelOf(node),
    )

    private class TapTouchFallback(
        val targetX: Float,
        val targetY: Float,
        val rootView: View,
        val windowOffsetX: Int,
        val windowOffsetY: Int,
        val matchedNodeId: String,
        val matchedLabel: String?,
    )

    private suspend fun tap(request: McpUiInteractRequest, longPress: Boolean): McpUiInteractResult {
        val action = if (longPress) "long_press" else "tap"
        var touchFallback: TapTouchFallback? = null
        // First pass on the main thread: accessibility action when a node matches.
        val accessibilityAttempt = withContext(Dispatchers.Main) {
            val activity = requireActivity()
            if (request.selector.isEmpty) {
                null
            } else {
                val collected = collectLiveNodes(activity, maxNodes = 2000, maxDepth = 64)
                val snapshots = collected.liveNodes.map { it.snapshot }
                val match = findMcpUiNode(snapshots, request.selector)
                if (match == null) {
                    notFound(action, request.selector)
                } else if (isProtectedMcpGovernanceTarget(match, snapshots)) {
                    protectedGovernanceRefusal(action, match)
                } else {
                    val live = collected.liveNodes.first { it.snapshot.id == match.id }
                    val performed = live.performAction(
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
                        touchFallback = TapTouchFallback(
                            targetX = match.bounds.centerX,
                            targetY = match.bounds.centerY,
                            rootView = live.rootView,
                            windowOffsetX = live.windowOffsetX,
                            windowOffsetY = live.windowOffsetY,
                            matchedNodeId = match.id,
                            matchedLabel = labelOf(match),
                        )
                        null
                    }
                }
            }
        }
        if (accessibilityAttempt != null) {
            return accessibilityAttempt
        }
        val fallback = touchFallback
        val targetX = fallback?.targetX ?: request.x
        val targetY = fallback?.targetY ?: request.y
        if (targetX == null || targetY == null) {
            return McpUiInteractResult(
                success = false,
                action = action,
                message = "$action requires a matching selector or x/y coordinates.",
            )
        }
        val blocked = dispatchTouchGesture(
            action = action,
            points = listOf(targetX to targetY),
            holdMs = if (longPress) 650L else 60L,
            explicitRootView = fallback?.rootView,
            explicitOffsetX = fallback?.windowOffsetX,
            explicitOffsetY = fallback?.windowOffsetY,
        )
        if (blocked != null) return blocked
        return McpUiInteractResult(
            success = true,
            action = action,
            message = "${if (longPress) "Long-pressed" else "Tapped"} at " +
                "(${targetX.roundToInt()}, ${targetY.roundToInt()})px via synthetic touch.",
            matchedNodeId = fallback?.matchedNodeId,
            matchedLabel = fallback?.matchedLabel,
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
            val snapshots = collected.liveNodes.map { it.snapshot }
            val match = findMcpUiNode(snapshots, request.selector)
                ?: return@withContext notFound("focus", request.selector)
            if (isProtectedMcpGovernanceTarget(match, snapshots)) {
                return@withContext protectedGovernanceRefusal("focus", match)
            }
            val live = collected.liveNodes.first { it.snapshot.id == match.id }
            val performed = live.performAction(AccessibilityNodeInfo.ACTION_FOCUS) ||
                live.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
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
                snapshots.firstOrNull { it.editable && it.focused && !it.occluded }
                    ?: return@withContext McpUiInteractResult(
                        success = false,
                        action = "text",
                        message = "No focused editable node; pass a selector for the target field.",
                    )
            }
            if (isProtectedMcpGovernanceTarget(match, snapshots)) {
                return@withContext protectedGovernanceRefusal("text", match)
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
            val performed = live.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)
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
                val activeScrollables = snapshots.filter { it.scrollable && it.visible && !it.occluded }
                val topWindowIndex = activeScrollables.maxOfOrNull { it.windowIndex }
                activeScrollables
                    .filter { it.windowIndex == topWindowIndex }
                    .maxByOrNull { it.bounds.areaPx }
            }
            if (target == null) {
                null
            } else if (isProtectedMcpGovernanceTarget(target, snapshots)) {
                protectedGovernanceRefusal("scroll", target)
            } else if (!target.scrollable) {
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
                val performed = live.performAction(specificAction) ||
                    live.performAction(fallbackAction)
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
        val targetFrame = withContext(Dispatchers.Main) {
            val frames = activeWindowFrames(requireActivity())
            if (request.x != null && request.y != null) {
                resolveMcpTouchTargetWindow(frames, request.x, request.y)
            } else {
                frames.lastOrNull()
            }
        }
        val frameBounds = targetFrame?.bounds
        if (frameBounds == null || frameBounds.width <= 0 || frameBounds.height <= 0) {
            return McpUiInteractResult(
                success = false,
                action = "scroll",
                message = "No scrollable node accepted the action and the window has no size for a gesture.",
            )
        }
        val centerX = request.x ?: frameBounds.centerX
        val centerY = request.y ?: frameBounds.centerY
        val dx = frameBounds.width * 0.35f
        val dy = frameBounds.height * 0.35f
        val (startX, startY, endX, endY) = when (direction) {
            "up", "backward" -> listOf(centerX, centerY - dy, centerX, centerY + dy)
            "left" -> listOf(centerX - dx, centerY, centerX + dx, centerY)
            "right" -> listOf(centerX + dx, centerY, centerX - dx, centerY)
            else -> listOf(centerX, centerY + dy, centerX, centerY - dy)
        }
        val blocked = dispatchTouchGesture(
            action = "scroll",
            points = interpolatedPoints(startX, startY, endX, endY, steps = 10),
            holdMs = 0L,
            explicitRootView = targetFrame.root,
            explicitOffsetX = frameBounds.left,
            explicitOffsetY = frameBounds.top,
        )
        if (blocked != null) return blocked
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
        val topFrame = withContext(Dispatchers.Main) {
            val frames = activeWindowFrames(requireActivity())
            if (hasCoords) {
                resolveMcpTouchTargetWindow(frames, request.x, request.y)
            } else {
                frames.lastOrNull()
            }
        }
        val frameBounds = topFrame?.bounds
        val startX: Float
        val startY: Float
        val endX: Float
        val endY: Float
        if (hasCoords) {
            startX = request.x
            startY = request.y
            endX = request.x2
            endY = request.y2
        } else {
            if (frameBounds == null || frameBounds.width <= 0 || frameBounds.height <= 0) {
                return McpUiInteractResult(
                    success = false,
                    action = "swipe",
                    message = "Foreground window has no size for a swipe gesture.",
                )
            }
            val centerX = frameBounds.centerX
            val centerY = frameBounds.centerY
            val dx = frameBounds.width * 0.35f
            val dy = frameBounds.height * 0.35f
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
        val blocked = dispatchTouchGesture(
            action = "swipe",
            points = interpolatedPoints(startX, startY, endX, endY, steps = 12),
            holdMs = 0L,
            explicitRootView = topFrame?.root,
            explicitOffsetX = frameBounds?.left,
            explicitOffsetY = frameBounds?.top,
        )
        if (blocked != null) return blocked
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

    private class ResolvedTouchTarget(
        val rootView: View,
        val offsetX: Int,
        val offsetY: Int,
        val blockedResult: McpUiInteractResult? = null,
    )

    private suspend fun dispatchTouchGesture(
        action: String,
        points: List<Pair<Float, Float>>,
        holdMs: Long,
        explicitRootView: View? = null,
        explicitOffsetX: Int? = null,
        explicitOffsetY: Int? = null,
    ): McpUiInteractResult? {
        if (points.isEmpty()) return null
        val target = withContext(Dispatchers.Main) {
            val activity = requireActivity()
            val collected = collectLiveNodes(activity, maxNodes = 2000, maxDepth = 64)
            val snapshots = collected.liveNodes.map { it.snapshot }
            for ((px, py) in points) {
                val protectedNode = findProtectedMcpGovernanceAtPoint(snapshots, px, py)
                if (protectedNode != null) {
                    return@withContext ResolvedTouchTarget(
                        rootView = activity.window.decorView,
                        offsetX = 0,
                        offsetY = 0,
                        blockedResult = protectedGovernanceRefusal(action, protectedNode),
                    )
                }
            }
            if (explicitRootView != null && explicitOffsetX != null && explicitOffsetY != null) {
                ResolvedTouchTarget(explicitRootView, explicitOffsetX, explicitOffsetY)
            } else {
                val frames = activeWindowFrames(activity)
                val first = points.first()
                val frame = resolveMcpTouchTargetWindow(frames, first.first, first.second)
                if (frame != null) {
                    ResolvedTouchTarget(frame.root, frame.bounds.left, frame.bounds.top)
                } else {
                    ResolvedTouchTarget(activity.window.decorView, 0, 0)
                }
            }
        }
        if (target.blockedResult != null) return target.blockedResult
        val localPoints = points.map { (px, py) ->
            translateToWindowLocal(px, py, target.offsetX, target.offsetY)
        }
        val downTime = SystemClock.uptimeMillis()
        val _ = activeSyntheticDispatchDepth.incrementAndGet()
        try {
            dispatchTouch(target.rootView, MotionEvent.ACTION_DOWN, localPoints.first(), downTime)
            if (localPoints.size == 1 && holdMs > 0L) {
                delay(holdMs)
            }
            for (point in localPoints.drop(1)) {
                delay(16L)
                dispatchTouch(target.rootView, MotionEvent.ACTION_MOVE, point, downTime)
            }
            dispatchTouch(target.rootView, MotionEvent.ACTION_UP, localPoints.last(), downTime)
        } finally {
            val _ = activeSyntheticDispatchDepth.decrementAndGet()
        }
        return null
    }

    private suspend fun dispatchTouch(
        targetRoot: View,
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
                withSyntheticInputDispatch {
                    val _ = targetRoot.dispatchTouchEvent(event)
                }
            } finally {
                event.recycle()
            }
        }
    }
}

internal const val MCP_UI_CAPTURE_MIN_WIDTH_PX = 160
internal const val MCP_UI_CAPTURE_CONSTRAINED_MAX_WIDTH_PX = 720
internal const val MCP_UI_CAPTURE_STANDARD_MAX_WIDTH_PX = 4096

internal fun clampMcpUiCaptureMaxWidth(
    maxWidthPx: Int,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
): Int {
    val upperBound = when (deviceTier) {
        DeviceTier.CONSTRAINED -> MCP_UI_CAPTURE_CONSTRAINED_MAX_WIDTH_PX

        DeviceTier.STANDARD,
        DeviceTier.HIGH_END,
        -> MCP_UI_CAPTURE_STANDARD_MAX_WIDTH_PX
    }
    return maxWidthPx.coerceIn(MCP_UI_CAPTURE_MIN_WIDTH_PX, upperBound)
}

internal inline fun <B, R> scaleAndEncodeMcpCapture(
    source: B,
    sourceWidth: Int,
    sourceHeight: Int,
    maxWidthPx: Int,
    scale: (B, Int, Int) -> B,
    recycle: (B) -> Unit,
    isRecycled: (B) -> Boolean,
    encode: (B) -> R,
): R {
    var encodeTarget: B = source
    try {
        if (sourceWidth > maxWidthPx) {
            val scaledHeight = (sourceHeight.toFloat() * maxWidthPx / sourceWidth)
                .roundToInt()
                .coerceAtLeast(1)
            val scaled = scale(source, maxWidthPx, scaledHeight)
            if (scaled !== source && !isRecycled(source)) {
                recycle(source)
            }
            encodeTarget = scaled
        }
        return encode(encodeTarget)
    } finally {
        if (encodeTarget !== source && !isRecycled(source)) {
            recycle(source)
        }
        if (!isRecycled(encodeTarget)) {
            recycle(encodeTarget)
        }
    }
}
