package app.linkpoint.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McpUiAutomationTest {

    private fun node(
        id: String,
        depth: Int = 1,
        text: String? = null,
        contentDescription: String? = null,
        testTag: String? = null,
        bounds: McpUiBounds = McpUiBounds(0, 0, 100, 100),
        clickable: Boolean = false,
        enabled: Boolean = true,
        visible: Boolean = true,
        password: Boolean = false,
        editable: Boolean = false,
    ): McpUiNodeSnapshot = McpUiNodeSnapshot(
        id = id,
        depth = depth,
        text = text,
        contentDescription = contentDescription,
        viewIdResourceName = testTag,
        bounds = bounds,
        clickable = clickable,
        enabled = enabled,
        visible = visible,
        password = password,
        editable = editable,
    )

    @Test
    fun `diagnostics flag clipped nodes but not the root or invisible nodes`() {
        val nodes = listOf(
            node("0", depth = 0, bounds = McpUiBounds(0, 0, 400, 800)),
            node("0/0", bounds = McpUiBounds(0, 0, 400, 100)),
            node("0/1", bounds = McpUiBounds(350, 700, 450, 850)),
            node("0/2", bounds = McpUiBounds(-50, 0, 50, 100), visible = false),
        )
        val diag = computeMcpUiDiagnostics(nodes, windowWidthPx = 400, windowHeightPx = 800, density = 2f)
        assertEquals(1, diag.clippedCount)
        assertEquals(listOf("0/1"), diag.clippedNodeIds)
        assertEquals(4, diag.nodeCount)
        assertEquals(3, diag.visibleCount)
    }

    @Test
    fun `diagnostics count substantial clickable overlaps excluding ancestors`() {
        val nodes = listOf(
            node("0/0", bounds = McpUiBounds(0, 0, 200, 200), clickable = true),
            // Descendant of 0/0: normal structure, never an overlap defect.
            node("0/0/0", depth = 2, bounds = McpUiBounds(0, 0, 200, 200), clickable = true),
            // Sibling overlapping 0/0 by half its area: a defect.
            node("0/1", bounds = McpUiBounds(100, 0, 300, 200), clickable = true),
            // Barely touching 0/1 (under 25% of the smaller): not counted.
            node("0/2", bounds = McpUiBounds(290, 0, 490, 200), clickable = true),
            // Non-clickable overlap is ignored.
            node("0/3", bounds = McpUiBounds(0, 0, 200, 200), clickable = false),
        )
        val diag = computeMcpUiDiagnostics(nodes, windowWidthPx = 1000, windowHeightPx = 1000, density = 1f)
        // Both 0/0 and its child 0/0/0 overlap 0/1 substantially; only their
        // ancestor pair is excluded, so two pairs count.
        assertEquals(2, diag.overlappingPairCount)
        assertEquals(
            setOf("0/0" to "0/1", "0/0/0" to "0/1"),
            diag.overlappingPairs.map { it.firstNodeId to it.secondNodeId }.toSet(),
        )
        assertEquals(4, diag.clickableCount)
    }

    @Test
    fun `diagnostics flag touch targets under 48dp on either axis`() {
        val nodes = listOf(
            // 96px at density 2 = 48dp: exactly at the floor, passes.
            node("0/0", bounds = McpUiBounds(0, 0, 96, 96), clickable = true),
            // 40px wide at density 2 = 20dp: too small.
            node("0/1", bounds = McpUiBounds(200, 0, 240, 96), clickable = true),
            // Small but not clickable: ignored.
            node("0/2", bounds = McpUiBounds(300, 0, 320, 20), clickable = false),
        )
        val diag = computeMcpUiDiagnostics(nodes, windowWidthPx = 1000, windowHeightPx = 1000, density = 2f)
        assertEquals(1, diag.smallTargetCount)
        assertEquals(listOf("0/1"), diag.smallTargetNodeIds)
    }

    @Test
    fun `matching prefers exact over substring and clickable over inert`() {
        val nodes = listOf(
            node("0/0", text = "Settings and more", clickable = true),
            node("0/1", text = "Settings", clickable = false),
            node("0/2", text = "Settings", clickable = true),
        )
        val match = findMcpUiNode(nodes, McpUiSelector(text = "settings"))
        assertEquals("0/2", match?.id)
    }

    @Test
    fun `matching falls back to substring and requires every criterion`() {
        val nodes = listOf(
            node("0/0", text = "Open diagnostics panel", testTag = "more_diagnostics"),
            node("0/1", text = "Open diagnostics panel", testTag = "other_tag"),
        )
        val match = findMcpUiNode(
            nodes,
            McpUiSelector(text = "diagnostics", testTag = "more_diag"),
        )
        assertEquals("0/0", match?.id)
        assertNull(findMcpUiNode(nodes, McpUiSelector(text = "diagnostics", testTag = "missing")))
        assertNull(findMcpUiNode(nodes, McpUiSelector()))
    }

    @Test
    fun `tree contains helpers search text descriptions and test tags`() {
        val nodes = listOf(
            node("0/0", contentDescription = "Back to Chat", testTag = "tab_chat"),
        )
        assertTrue(mcpUiTreeContainsText(nodes, "chat"))
        assertFalse(mcpUiTreeContainsText(nodes, "radar"))
        assertTrue(mcpUiTreeContainsTestTag(nodes, "tab_chat"))
        assertFalse(mcpUiTreeContainsTestTag(nodes, "tab_map"))
        assertFalse(mcpUiTreeContainsText(nodes, "  "))
    }

    @Test
    fun `redaction masks password fields and sensitive keywords when enabled`() {
        val nodes = listOf(
            node("0/0", password = true, editable = true, bounds = McpUiBounds(0, 0, 200, 50)),
            node("0/1", text = "Relay token", bounds = McpUiBounds(0, 60, 200, 110)),
            node("0/2", text = "Display name", bounds = McpUiBounds(0, 120, 200, 170)),
            node("0/3", password = true, visible = false, bounds = McpUiBounds(0, 180, 200, 230)),
        )
        val redactions = mcpUiRedactionBounds(nodes, redactSensitive = true, redactChat = false)
        assertEquals(listOf("0/0", "0/1"), redactions.map { it.nodeId })
        assertEquals("password_field", redactions[0].reason)
        assertEquals("sensitive_keyword", redactions[1].reason)

        val disabled = mcpUiRedactionBounds(nodes, redactSensitive = false, redactChat = false)
        assertTrue(disabled.isEmpty())
    }

    @Test
    fun `redaction masks chat-like nodes only when requested`() {
        val nodes = listOf(
            node("0/0", testTag = "local_chat_list", bounds = McpUiBounds(0, 0, 400, 600)),
            node("0/1", contentDescription = "Message input", bounds = McpUiBounds(0, 620, 400, 680)),
            node("0/2", text = "Radar", testTag = "tab_radar", bounds = McpUiBounds(0, 700, 100, 760)),
        )
        val redactions = mcpUiRedactionBounds(nodes, redactSensitive = false, redactChat = true)
        assertEquals(listOf("0/0", "0/1"), redactions.map { it.nodeId })
        assertTrue(redactions.all { it.reason == "chat" })
        assertTrue(isChatLikeMcpUiNode(nodes[0]))
        assertFalse(isChatLikeMcpUiNode(nodes[2]))
    }

    @Test
    fun `bounds intersection area handles disjoint and partial overlap`() {
        val a = McpUiBounds(0, 0, 100, 100)
        assertEquals(0L, a.intersectionAreaPx(McpUiBounds(100, 0, 200, 100)))
        assertEquals(2500L, a.intersectionAreaPx(McpUiBounds(50, 50, 150, 150)))
        assertEquals(50f, a.centerX)
        assertEquals(100, a.width)
    }

    @Test
    fun `selector matching blocks mcp_approve tags and approval button descendants`() {
        val nodes = listOf(
            node("0/0", text = "Approve", testTag = "mcp_approve_once_button", clickable = true),
            node("0/0/0", depth = 2, text = "Approve Once Label", clickable = false),
            node("0/1", text = "Allow for session", testTag = "mcp_approve_session_button", clickable = true),
            node("0/2", text = "Deny", testTag = "mcp_deny_button", clickable = true),
            node("0/3", text = "Continue", testTag = "normal_continue_button", clickable = true),
        )
        assertTrue(isProtectedMcpApprovalTag("mcp_approve_once_button"))
        assertTrue(isProtectedMcpApprovalTag("MCP_APPROVE_SESSION_BUTTON"))
        assertFalse(isProtectedMcpApprovalTag("mcp_deny_button"))
        assertFalse(isProtectedMcpApprovalTag(null))

        assertNull(findMcpUiNode(nodes, McpUiSelector(testTag = "mcp_approve_once_button")))
        assertNull(findMcpUiNode(nodes, McpUiSelector(testTag = "mcp_approve_session_button")))
        assertNull(findMcpUiNode(nodes, McpUiSelector(text = "Approve")))
        assertNull(findMcpUiNode(nodes, McpUiSelector(text = "Approve Once Label")))
        assertNull(findMcpUiNode(nodes, McpUiSelector(text = "Allow for session")))
        assertEquals("0/3", findMcpUiNode(nodes, McpUiSelector(testTag = "normal_continue_button"))?.id)
    }

    @Test
    fun `withSyntheticInputDispatch tracks nested active state and resets on exception`() {
        assertFalse(McpUiAutomation.isSyntheticInputActive)
        val result = McpUiAutomation.withSyntheticInputDispatch {
            assertTrue(McpUiAutomation.isSyntheticInputActive)
            McpUiAutomation.withSyntheticInputDispatch {
                assertTrue(McpUiAutomation.isSyntheticInputActive)
            }
            assertTrue(McpUiAutomation.isSyntheticInputActive)
            42
        }
        assertEquals(42, result)
        assertFalse(McpUiAutomation.isSyntheticInputActive)

        var caught = false
        try {
            McpUiAutomation.withSyntheticInputDispatch {
                assertTrue(McpUiAutomation.isSyntheticInputActive)
                error("synthetic failure")
            }
        } catch (_: IllegalStateException) {
            caught = true
        }
        assertTrue(caught)
        assertFalse(McpUiAutomation.isSyntheticInputActive)
    }
}
