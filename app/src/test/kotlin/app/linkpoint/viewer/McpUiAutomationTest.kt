package app.linkpoint.viewer

import app.linkpoint.core.DeviceTier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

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
        windowIndex: Int = 0,
        windowOffsetX: Int = 0,
        windowOffsetY: Int = 0,
        occluded: Boolean = false,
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
        windowIndex = windowIndex,
        windowOffsetX = windowOffsetX,
        windowOffsetY = windowOffsetY,
        occluded = occluded,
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

    @Test
    fun `resolveMcpActiveWindowRoots filters ineligible windows and preserves bottom-to-top order`() {
        val windows = listOf(
            McpUiWindowDescriptor("activity", attachedToWindow = true, visible = true, widthPx = 1080, heightPx = 2400),
            McpUiWindowDescriptor("detached", attachedToWindow = false, visible = true, widthPx = 500, heightPx = 500),
            McpUiWindowDescriptor("hidden", attachedToWindow = true, visible = false, widthPx = 500, heightPx = 500),
            McpUiWindowDescriptor("zero_size", attachedToWindow = true, visible = true, widthPx = 0, heightPx = 500),
            McpUiWindowDescriptor("dialog", attachedToWindow = true, visible = true, widthPx = 800, heightPx = 600),
            McpUiWindowDescriptor("popup", attachedToWindow = true, visible = true, widthPx = 300, heightPx = 200),
        )
        val resolved = resolveMcpActiveWindowRoots(windows, fallback = "fallback_decor")
        assertEquals(listOf("activity", "dialog", "popup"), resolved)
    }

    @Test
    fun `resolveMcpActiveWindowRoots falls back to activity decorView when no windows are eligible`() {
        assertEquals(
            listOf("activity_decor"),
            resolveMcpActiveWindowRoots(emptyList(), fallback = "activity_decor"),
        )
        val allIneligible = listOf(
            McpUiWindowDescriptor("hidden", attachedToWindow = true, visible = false, widthPx = 1080, heightPx = 2400),
            McpUiWindowDescriptor("detached", attachedToWindow = false, visible = true, widthPx = 1080, heightPx = 2400),
        )
        assertEquals(
            listOf("activity_decor"),
            resolveMcpActiveWindowRoots(allIneligible, fallback = "activity_decor"),
        )
    }

    @Test
    fun `touch target resolution and coordinate translation handle offset modal dialogs and popups`() {
        val activityFrame = McpUiWindowFrame("activity", McpUiBounds(0, 0, 1080, 2400), isModal = false)
        val dialogFrame = McpUiWindowFrame("dialog", McpUiBounds(140, 600, 940, 1400), isModal = true)
        val popupFrame = McpUiWindowFrame("popup", McpUiBounds(200, 700, 600, 900), isModal = false)

        // Tap inside popup hits popup and translates into popup-local coordinates.
        val hitPopup = resolveMcpTouchTargetWindow(listOf(activityFrame, dialogFrame, popupFrame), x = 350f, y = 800f)
        assertEquals("popup", hitPopup?.root)
        assertEquals(150f to 100f, translateToWindowLocal(350f, 800f, hitPopup!!.bounds.left, hitPopup.bounds.top))

        // Tap outside non-modal popup but inside modal dialog hits dialog and translates into dialog-local coordinates.
        val hitDialog = resolveMcpTouchTargetWindow(listOf(activityFrame, dialogFrame, popupFrame), x = 700f, y = 1100f)
        assertEquals("dialog", hitDialog?.root)
        assertEquals(560f to 500f, translateToWindowLocal(700f, 1100f, hitDialog!!.bounds.left, hitDialog.bounds.top))

        // Tap outside modal dialog still routes to modal dialog (never leaks to occluded activity).
        val outsideModal = resolveMcpTouchTargetWindow(listOf(activityFrame, dialogFrame), x = 50f, y = 50f)
        assertEquals("dialog", outsideModal?.root)

        // Tap outside a non-modal popup without a modal dialog falls through to activity with zero offset.
        val outsidePopup = resolveMcpTouchTargetWindow(listOf(activityFrame, popupFrame), x = 900f, y = 2000f)
        assertEquals("activity", outsidePopup?.root)
        assertEquals(900f to 2000f, translateToWindowLocal(900f, 2000f, outsidePopup!!.bounds.left, outsidePopup.bounds.top))
    }

    @Test
    fun `matching prefers topmost non-occluded dialog node over occluded activity node`() {
        val nodes = listOf(
            node(
                id = "w1/0",
                text = "Save",
                bounds = McpUiBounds(200, 700, 500, 800),
                clickable = true,
                windowIndex = 1,
                windowOffsetX = 140,
                windowOffsetY = 600,
                occluded = false,
            ),
            node(
                id = "w0/0",
                text = "Save",
                bounds = McpUiBounds(100, 100, 300, 200),
                clickable = true,
                windowIndex = 0,
                occluded = true,
            ),
        )
        val match = findMcpUiNode(nodes, McpUiSelector(text = "Save"))
        assertEquals("w1/0", match?.id)
        assertEquals(1, match?.windowIndex)
        assertEquals(140, match?.windowOffsetX)
        assertEquals(600, match?.windowOffsetY)
    }

    @Test
    fun `diagnostics ignore occluded background nodes and cross-window overlaps`() {
        val nodes = listOf(
            // Non-modal popup button over an activity button at identical screen bounds.
            node("w1/0", bounds = McpUiBounds(100, 100, 300, 200), clickable = true, windowIndex = 1),
            node("w0/0", bounds = McpUiBounds(100, 100, 300, 200), clickable = true, windowIndex = 0),
            // Occluded background node behind a modal dialog is excluded from active diagnostics.
            node("w0/1", bounds = McpUiBounds(950, 950, 1100, 1100), clickable = true, windowIndex = 0, occluded = true),
        )
        val diag = computeMcpUiDiagnostics(nodes, windowWidthPx = 1000, windowHeightPx = 1000, density = 1f)
        assertEquals(0, diag.overlappingPairCount)
        assertEquals(0, diag.clippedCount)
        assertEquals(2, diag.visibleCount)
    }

    @Test
    fun `redaction applies across both activity and offset dialog windows`() {
        val nodes = listOf(
            node(
                id = "w1/0",
                password = true,
                editable = true,
                bounds = McpUiBounds(200, 650, 800, 720),
                windowIndex = 1,
                windowOffsetX = 140,
                windowOffsetY = 600,
            ),
            node(
                id = "w0/0",
                text = "Bearer token",
                bounds = McpUiBounds(40, 120, 400, 180),
                windowIndex = 0,
                occluded = true,
            ),
        )
        val redactions = mcpUiRedactionBounds(nodes, redactSensitive = true, redactChat = false)
        assertEquals(listOf("w1/0", "w0/0"), redactions.map { it.nodeId })
        assertEquals(McpUiBounds(200, 650, 800, 720), redactions[0].bounds)
    }

    @Test
    fun `protected MCP governance overlays are blocked across activity and dialog windows`() {
        val nodes = listOf(
            node(
                id = "w1/0",
                testTag = "mcp_approval_card",
                bounds = McpUiBounds(100, 200, 900, 600),
                windowIndex = 1,
                windowOffsetX = 100,
                windowOffsetY = 200,
            ),
            node(
                id = "w1/0/1",
                text = "Approve once",
                bounds = McpUiBounds(120, 480, 420, 560),
                clickable = true,
                windowIndex = 1,
                windowOffsetX = 100,
                windowOffsetY = 200,
            ),
            node(
                id = "w0/2",
                testTag = "world_mcp_kill_switch_chip",
                bounds = McpUiBounds(20, 20, 220, 90),
                clickable = true,
                windowIndex = 0,
            ),
            node(
                id = "w1/1",
                text = "Rename",
                testTag = "ao_rename_confirm",
                bounds = McpUiBounds(100, 700, 300, 800),
                clickable = true,
                windowIndex = 1,
            ),
        )
        // Direct governance node and untagged descendant inside mcp_approval_card are both blocked.
        assertTrue(isProtectedMcpGovernanceTarget(nodes[0], nodes))
        assertTrue(isProtectedMcpGovernanceTarget(nodes[1], nodes))
        assertTrue(isProtectedMcpGovernanceTarget(nodes[2], nodes))
        // Normal dialog button is allowed.
        assertFalse(isProtectedMcpGovernanceTarget(nodes[3], nodes))

        // Synthetic touch coordinates inside mcp_approval_card or kill-switch chip are blocked.
        assertEquals("w1/0", findProtectedMcpGovernanceAtPoint(nodes, 300f, 520f)?.id)
        assertEquals("w0/2", findProtectedMcpGovernanceAtPoint(nodes, 100f, 50f)?.id)
        assertNull(findProtectedMcpGovernanceAtPoint(nodes, 200f, 750f))
    }

    @Test
    fun `awaitMcpPixelCopy returns bitmap without recycling on success`() = runTest {
        val fakeBitmap = Any()
        val recycleCount = AtomicInteger(0)

        val captured = awaitMcpPixelCopy(
            bitmap = fakeBitmap,
            timeoutMs = 100L,
            successCode = 0,
            errorUnknownCode = 1,
            recycle = { val _ = recycleCount.incrementAndGet() },
        ) { _, onFinished ->
            onFinished(0)
        }

        assertSame(fakeBitmap, captured)
        assertEquals(0, recycleCount.get())
    }

    @Test
    fun `awaitMcpPixelCopy recycles bitmap once and returns null on non-success status code`() = runTest {
        val fakeBitmap = Any()
        val recycleCount = AtomicInteger(0)

        val captured = awaitMcpPixelCopy(
            bitmap = fakeBitmap,
            timeoutMs = 100L,
            successCode = 0,
            errorUnknownCode = 1,
            recycle = { val _ = recycleCount.incrementAndGet() },
        ) { _, onFinished ->
            onFinished(3)
        }

        assertNull(captured)
        assertEquals(1, recycleCount.get())
    }

    @Test
    fun `awaitMcpPixelCopy catches synchronous IllegalArgumentException recycles once and returns null`() = runTest {
        val fakeBitmap = Any()
        val recycleCount = AtomicInteger(0)

        val captured = awaitMcpPixelCopy(
            bitmap = fakeBitmap,
            timeoutMs = 100L,
            successCode = 0,
            errorUnknownCode = 1,
            recycle = { val _ = recycleCount.incrementAndGet() },
        ) { _, _ ->
            throw IllegalArgumentException("Window doesn't have a backing surface!")
        }

        assertNull(captured)
        assertEquals(1, recycleCount.get())
    }

    @Test
    fun `awaitMcpPixelCopy catches synchronous RuntimeException recycles once and returns null`() = runTest {
        val fakeBitmap = Any()
        val recycleCount = AtomicInteger(0)

        val captured = awaitMcpPixelCopy(
            bitmap = fakeBitmap,
            timeoutMs = 100L,
            successCode = 0,
            errorUnknownCode = 1,
            recycle = { val _ = recycleCount.incrementAndGet() },
        ) { _, _ ->
            throw IllegalStateException("Unexpected PixelCopy failure")
        }

        assertNull(captured)
        assertEquals(1, recycleCount.get())
    }

    @Test
    fun `awaitMcpPixelCopy rethrows CancellationException and recycles bitmap once`() = runTest {
        val fakeBitmap = Any()
        val recycleCount = AtomicInteger(0)
        var caughtCancellation = false

        try {
            val _ = awaitMcpPixelCopy(
                bitmap = fakeBitmap,
                timeoutMs = 100L,
                successCode = 0,
                errorUnknownCode = 1,
                recycle = { val _ = recycleCount.incrementAndGet() },
            ) { _, _ ->
                throw CancellationException("Cancelled during request")
            }
        } catch (_: CancellationException) {
            caughtCancellation = true
        }

        assertTrue(caughtCancellation)
        assertEquals(1, recycleCount.get())
    }

    @Test
    fun `awaitMcpPixelCopy preserves listener-owned exact-once recycling on timeout`() = runTest {
        val fakeBitmap = Any()
        val recycleCount = AtomicInteger(0)
        var delayedCallback: ((Int) -> Unit)? = null

        val captured = awaitMcpPixelCopy(
            bitmap = fakeBitmap,
            timeoutMs = 50L,
            successCode = 0,
            errorUnknownCode = 1,
            recycle = { val _ = recycleCount.incrementAndGet() },
        ) { _, onFinished ->
            delayedCallback = onFinished
        }

        assertNull(captured)
        // Must not recycle on timeout while PixelCopy may still be writing.
        assertEquals(0, recycleCount.get())

        // Once the delayed callback fires, it owns recycling exactly once.
        val callback = requireNotNull(delayedCallback)
        callback(0)
        assertEquals(1, recycleCount.get())
        // Subsequent invocations must not double-recycle.
        callback(1)
        assertEquals(1, recycleCount.get())
    }

    @Test
    fun `clampMcpUiCaptureMaxWidth caps CONSTRAINED tier to 160-720 and STANDARD or HIGH_END to 160-4096`() {
        assertEquals(160, clampMcpUiCaptureMaxWidth(80, DeviceTier.CONSTRAINED))
        assertEquals(720, clampMcpUiCaptureMaxWidth(720, DeviceTier.CONSTRAINED))
        assertEquals(720, clampMcpUiCaptureMaxWidth(1080, DeviceTier.CONSTRAINED))
        assertEquals(720, clampMcpUiCaptureMaxWidth(4096, DeviceTier.CONSTRAINED))

        assertEquals(160, clampMcpUiCaptureMaxWidth(80, DeviceTier.STANDARD))
        assertEquals(1080, clampMcpUiCaptureMaxWidth(1080, DeviceTier.STANDARD))
        assertEquals(4096, clampMcpUiCaptureMaxWidth(8192, DeviceTier.STANDARD))
        assertEquals(4096, clampMcpUiCaptureMaxWidth(8192, DeviceTier.HIGH_END))
    }

    @Test
    fun `scaleAndEncodeMcpCapture recycles source bitmap before encoding when downscaled`() {
        class FakeBitmap(val label: String, val width: Int, val height: Int) {
            var recycled = false
            var recycleCount = 0
        }

        val events = mutableListOf<String>()
        val source = FakeBitmap("source", 1440, 2880)
        var createdScaled: FakeBitmap? = null
        var sourceWasRecycledAtEncodeStart = false

        val result = scaleAndEncodeMcpCapture(
            source = source,
            sourceWidth = source.width,
            sourceHeight = source.height,
            maxWidthPx = 720,
            scale = { _, targetW, targetH ->
                events += "scale:${targetW}x$targetH"
                FakeBitmap("scaled", targetW, targetH).also { createdScaled = it }
            },
            recycle = { bmp ->
                bmp.recycled = true
                bmp.recycleCount++
                events += "recycle:${bmp.label}"
            },
            isRecycled = { it.recycled },
        ) { target ->
            sourceWasRecycledAtEncodeStart = source.recycled
            events += "encode:${target.label}:${target.width}x${target.height}"
            "${target.width}x${target.height}"
        }

        assertEquals("720x1440", result)
        assertTrue("Source bitmap must be recycled before JPEG encoding starts", sourceWasRecycledAtEncodeStart)
        assertEquals(1, source.recycleCount)
        assertEquals(1, createdScaled!!.recycleCount)
        assertEquals(
            listOf("scale:720x1440", "recycle:source", "encode:scaled:720x1440", "recycle:scaled"),
            events,
        )
    }

    @Test
    fun `scaleAndEncodeMcpCapture keeps source alive during encode when not downscaled and recycles on error`() {
        class FakeBitmap(val label: String) {
            var recycled = false
            var recycleCount = 0
        }

        val small = FakeBitmap("small")
        var scaleCalled = false
        var wasAliveDuringEncode = false
        val encoded = scaleAndEncodeMcpCapture(
            source = small,
            sourceWidth = 480,
            sourceHeight = 800,
            maxWidthPx = 720,
            scale = { _, _, _ ->
                scaleCalled = true
                FakeBitmap("unexpected")
            },
            recycle = {
                it.recycled = true
                it.recycleCount++
            },
            isRecycled = { it.recycled },
        ) { target ->
            assertSame(small, target)
            wasAliveDuringEncode = !target.recycled
            "ok"
        }

        assertEquals("ok", encoded)
        assertFalse(scaleCalled)
        assertTrue(wasAliveDuringEncode)
        assertEquals(1, small.recycleCount)

        // Verify source is still recycled if scaling throws.
        val failingSource = FakeBitmap("failing")
        var caught = false
        try {
            val _ = scaleAndEncodeMcpCapture(
                source = failingSource,
                sourceWidth = 1440,
                sourceHeight = 2880,
                maxWidthPx = 720,
                scale = { _, _, _ -> throw OutOfMemoryError("simulated OOM") },
                recycle = {
                    it.recycled = true
                    it.recycleCount++
                },
                isRecycled = { it.recycled },
            ) { "unreachable" }
        } catch (_: OutOfMemoryError) {
            caught = true
        }
        assertTrue(caught)
        assertEquals(1, failingSource.recycleCount)
    }

    @Test
    fun `resolveMcpAccessibilityNodeChecked uses tri-state getChecked on API 36+`() {
        data class FakeNodeInfo(val checkedState: Int, val legacyChecked: Boolean)

        var legacyReads = 0
        var modernReads = 0

        fun evaluate(sdkInt: Int, checkedState: Int, legacyChecked: Boolean = true): Boolean = resolveMcpAccessibilityNodeChecked(
            info = FakeNodeInfo(checkedState = checkedState, legacyChecked = legacyChecked),
            sdkInt = sdkInt,
            readCheckedState = {
                modernReads++
                it.checkedState
            },
            readLegacyChecked = {
                legacyReads++
                it.legacyChecked
            },
        )

        // CHECKED_STATE_TRUE (1) -> true
        assertTrue(evaluate(sdkInt = 36, checkedState = 1, legacyChecked = false))
        assertTrue(evaluate(sdkInt = 37, checkedState = 1, legacyChecked = false))
        // CHECKED_STATE_FALSE (0) -> false
        assertFalse(evaluate(sdkInt = 36, checkedState = 0, legacyChecked = true))
        // CHECKED_STATE_PARTIAL (2) -> false (matches legacy isChecked and Compose ToggleableState.On)
        assertFalse(evaluate(sdkInt = 36, checkedState = 2, legacyChecked = true))

        assertEquals(4, modernReads)
        assertEquals(0, legacyReads)
    }

    @Test
    fun `resolveMcpAccessibilityNodeChecked uses legacy isChecked fallback on API 29-35`() {
        data class FakeNodeInfo(val checkedState: Int, val legacyChecked: Boolean)

        var legacyReads = 0
        var modernReads = 0

        fun evaluate(sdkInt: Int, legacyChecked: Boolean): Boolean = resolveMcpAccessibilityNodeChecked(
            info = FakeNodeInfo(checkedState = 1, legacyChecked = legacyChecked),
            sdkInt = sdkInt,
            readCheckedState = {
                modernReads++
                it.checkedState
            },
            readLegacyChecked = {
                legacyReads++
                it.legacyChecked
            },
        )

        assertTrue(evaluate(sdkInt = 29, legacyChecked = true))
        assertFalse(evaluate(sdkInt = 29, legacyChecked = false))
        assertTrue(evaluate(sdkInt = 35, legacyChecked = true))
        assertFalse(evaluate(sdkInt = 35, legacyChecked = false))

        assertEquals(0, modernReads)
        assertEquals(4, legacyReads)
    }

    @Test
    fun `resolveMcpAccessibilityNodeChecked returns false for null info without invoking readers`() {
        var modernReads = 0
        var legacyReads = 0

        assertFalse(
            resolveMcpAccessibilityNodeChecked<Any>(
                info = null,
                sdkInt = 36,
                readCheckedState = {
                    modernReads++
                    1
                },
                readLegacyChecked = {
                    legacyReads++
                    true
                },
            ),
        )
        assertFalse(
            resolveMcpAccessibilityNodeChecked<Any>(
                info = null,
                sdkInt = 35,
                readCheckedState = {
                    modernReads++
                    1
                },
                readLegacyChecked = {
                    legacyReads++
                    true
                },
            ),
        )

        assertEquals(0, modernReads)
        assertEquals(0, legacyReads)
    }
}
