package app.linkpoint.viewer

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.max
import kotlin.math.min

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
