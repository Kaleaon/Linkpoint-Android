package app.linkpoint.viewer

import app.linkpoint.core.mcp.McpExecutionResult
import app.linkpoint.core.model.SessionActionResult
import app.linkpoint.core.tools.RlvaEngine

/**
 * Evaluates RLVa teleport-home gating for MCP `teleport_history_action(action = "home")`,
 * matching [app.linkpoint.core.executeTeleportHome]: either `@tplm=n` or `@tploc=n` blocks
 * Teleport Home.
 */
internal fun checkMcpTeleportHomeRlvaAllowed(rlva: RlvaEngine): McpExecutionResult? = if (!rlva.canTeleportLocation() || !rlva.canTeleportLandmark()) {
    McpExecutionResult(isError = true, text = "Teleport Home blocked by active RLVa restriction.")
} else {
    null
}

/** Converts a non-executed [SessionActionResult] into an error [McpExecutionResult], or `null` when executed. */
internal fun SessionActionResult.toMcpErrorOrNull(): McpExecutionResult? = when (this) {
    SessionActionResult.Executed -> null
    is SessionActionResult.BlockedByRlva -> McpExecutionResult(isError = true, text = reason)
    is SessionActionResult.Skipped -> McpExecutionResult(isError = true, text = reason)
}
