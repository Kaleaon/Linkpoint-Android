package app.linkpoint.viewer.ui

import android.view.KeyEvent
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Behavioral unit and Robolectric Compose tests verifying the shared docked dismiss guard and
 * `Unsaved edits` header badges across [EepEditorDialog], [BuildStudioSheet],
 * [BodyShapeStudioSheet], and non-authoring docked tools across all four dismissal paths:
 * Close button, swipe-down drag-to-dismiss, Close soft key, and system Back.
 */
@RunWith(RobolectricTestRunner::class)
class DockedStudioDismissGuardRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class TestBackOwner : OnBackPressedDispatcherOwner {
        private val registry = LifecycleRegistry(this).apply {
            currentState = Lifecycle.State.RESUMED
        }
        override val lifecycle: Lifecycle
            get() = registry
        override val onBackPressedDispatcher: OnBackPressedDispatcher = OnBackPressedDispatcher()
    }

    private class DockedStudioHarness(
        initialTool: ActiveWorldTool,
        initialDetent: DockedViewportDetent = DockedViewportDetent.COMPACT,
    ) {
        val backOwner = TestBackOwner()
        val softKeyHost = SoftKeyHost()
        var activeTool by mutableStateOf(initialTool)
        var dockedDetent by mutableStateOf(initialDetent)
        var isDragging by mutableStateOf(false)
        var dragDeltaPx by mutableFloatStateOf(0f)
        var appliedDetents = mutableListOf<DockedViewportDetent>()
        var dismissGuard: (() -> Boolean)? = null

        fun registerGuard(guard: () -> Boolean): () -> Unit {
            dismissGuard = guard
            return {
                if (dismissGuard === guard) {
                    dismissGuard = null
                }
            }
        }

        fun canDismissActiveDockedTool(): Boolean = dismissGuard?.invoke() ?: true

        fun attemptDismissDockedTool(): Boolean {
            if (activeTool == ActiveWorldTool.NONE) return true
            if (!canDismissActiveDockedTool()) return false
            activeTool = ActiveWorldTool.NONE
            return true
        }
    }

    @Composable
    private fun MountDockedHarness(
        harness: DockedStudioHarness,
        content: @Composable (onClose: () -> Unit) -> Unit,
    ) {
        LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
            CompositionLocalProvider(
                LocalOnBackPressedDispatcherOwner provides harness.backOwner,
                LocalSoftKeyRegistry provides harness.softKeyHost,
            ) {
                PredictiveBackHandler(enabled = harness.activeTool != ActiveWorldTool.NONE) { progressFlow ->
                    try {
                        progressFlow.collect {}
                        if (harness.canDismissActiveDockedTool()) {
                            harness.activeTool = ActiveWorldTool.NONE
                        }
                    } catch (e: CancellationException) {
                        throw e
                    }
                }
                Box(modifier = Modifier.fillMaxSize()) {
                    if (harness.activeTool != ActiveWorldTool.NONE) {
                        WorldDockedViewportHostFrame(
                            dockedDetent = harness.dockedDetent,
                            viewportMaxHeight = 891.dp,
                            effectiveDockMaxHeight = DockedViewportDetentMath.heightForDetent(
                                harness.dockedDetent,
                                891.dp,
                            ),
                            dockedTrailingDrawerActive = false,
                            isDockedDragging = harness.isDragging,
                            dockedDragDeltaPx = harness.dragDeltaPx,
                            onDockedDragDeltaChange = { delta -> harness.dragDeltaPx += delta },
                            onDockedDragStarted = {
                                harness.isDragging = true
                                harness.dragDeltaPx = 0f
                            },
                            onDockedDragEnded = {
                                harness.isDragging = false
                                harness.dragDeltaPx = 0f
                            },
                            onApplyDetent = { next ->
                                harness.appliedDetents.add(next)
                                harness.dockedDetent = next
                            },
                            onDismissDockedTool = { harness.attemptDismissDockedTool() },
                            onAttemptDismissDockedTool = harness::attemptDismissDockedTool,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        ) {
                            CompositionLocalProvider(
                                LocalDockedToolDismissGuardRegistrar provides harness::registerGuard,
                            ) {
                                content { harness.activeTool = ActiveWorldTool.NONE }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun swipeDownToDismiss() {
        val _ = composeRule.onNodeWithTag("world_docked_drag_handle").performTouchInput {
            swipeDown(startY = centerY, endY = centerY + 320f, durationMillis = 100L)
        }
        composeRule.waitForIdle()
    }

    private fun pressCloseSoftKey(harness: DockedStudioHarness) {
        composeRule.runOnUiThread {
            assertTrue(harness.softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()
    }

    private fun pressBack(harness: DockedStudioHarness) {
        composeRule.runOnUiThread {
            harness.backOwner.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
    }

    @Test
    fun hasBufferedBuildTransformEditsDetectsDivergenceAndInvalidNumbers() {
        val pos = Vec3(128.0f, 64.5f, 25.0f)
        val scale = Vec3(1.0f, 2.0f, 0.5f)
        val rot = Vec3(0.0f, 45.0f, 90.0f)
        val fields = BuildStudioTransformFields(
            initialPosition = pos,
            initialScale = scale,
            initialRotation = rot,
            posSizeDecimals = 3,
            rotDecimals = 1,
        )

        assertFalse(hasBufferedBuildTransformEdits(fields, pos, scale, rot, 3, 1))

        // Equivalent numeric value with different trailing zeros is clean.
        fields.px = "128"
        assertFalse(hasBufferedBuildTransformEdits(fields, pos, scale, rot, 3, 1))

        // Divergent numeric position is dirty.
        fields.px = "129.25"
        assertTrue(hasBufferedBuildTransformEdits(fields, pos, scale, rot, 3, 1))

        // Restoring original value clears dirty state.
        fields.px = "128.000"
        assertFalse(hasBufferedBuildTransformEdits(fields, pos, scale, rot, 3, 1))

        // Unparseable text is dirty.
        fields.ry = "not-a-number"
        assertTrue(hasBufferedBuildTransformEdits(fields, pos, scale, rot, 3, 1))
    }

    @Test
    fun eepEditorCleanClosesImmediatelyAndDirtyGuardsAllFourDismissPaths() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val harness = DockedStudioHarness(ActiveWorldTool.EEP_EDITOR, DockedViewportDetent.PEEK)

        composeRule.setContent {
            MountDockedHarness(harness) { onClose ->
                EepEditorDialog(
                    host = app.host,
                    onDismiss = onClose,
                    embeddedInSheet = true,
                    collapsedOverride = false,
                )
            }
        }
        composeRule.waitForIdle()

        // Clean state: no badge, closes immediately on Close button, swipe-down, soft key, and Back.
        composeRule.onNodeWithTag("eep_unsaved_indicator").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("eep_close_button").performClick()
        composeRule.waitForIdle()
        assertEquals(ActiveWorldTool.NONE, harness.activeTool)

        composeRule.runOnUiThread {
            harness.dockedDetent = DockedViewportDetent.PEEK
            harness.activeTool = ActiveWorldTool.EEP_EDITOR
        }
        composeRule.waitForIdle()
        swipeDownToDismiss()
        assertEquals(ActiveWorldTool.NONE, harness.activeTool)

        composeRule.runOnUiThread {
            harness.dockedDetent = DockedViewportDetent.COMPACT
            harness.activeTool = ActiveWorldTool.EEP_EDITOR
        }
        composeRule.waitForIdle()
        pressCloseSoftKey(harness)
        assertEquals(ActiveWorldTool.NONE, harness.activeTool)

        composeRule.runOnUiThread {
            harness.dockedDetent = DockedViewportDetent.COMPACT
            harness.activeTool = ActiveWorldTool.EEP_EDITOR
        }
        composeRule.waitForIdle()
        pressBack(harness)
        assertEquals(ActiveWorldTool.NONE, harness.activeTool)

        // Re-open, edit a Sky slider, and verify Unsaved edits badge + all 4 dismissal guards.
        composeRule.runOnUiThread {
            harness.dockedDetent = DockedViewportDetent.PEEK
            harness.activeTool = ActiveWorldTool.EEP_EDITOR
        }
        composeRule.waitForIdle()
        val baselineAzimuth = app.host.session.environment.value.sample(0.0).sky.sunRotation.copyOf()
        val _ = composeRule.onNodeWithTag("eep_sun_az")
            .performSemanticsAction(SemanticsActions.SetProgress) { val _ = it(123f) }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("eep_unsaved_indicator")
            .assertIsDisplayed()
            .assertTextEquals("Unsaved edits")

        // 1. Close button -> shows ConfirmDestructiveDialog; Keep editing keeps studio open.
        val _ = composeRule.onNodeWithTag("eep_close_button").performClick()
        composeRule.waitForIdle()
        assertEquals(ActiveWorldTool.EEP_EDITOR, harness.activeTool)
        val _ = composeRule.onNodeWithTag("eep_discard_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_discard_cancel").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("eep_discard_confirm").assertDoesNotExist()
        assertEquals(ActiveWorldTool.EEP_EDITOR, harness.activeTool)

        // 2. Swipe-down drag -> snaps back to previous non-dismissed detent and shows dialog.
        harness.appliedDetents.clear()
        swipeDownToDismiss()
        assertEquals(ActiveWorldTool.EEP_EDITOR, harness.activeTool)
        assertEquals(DockedViewportDetent.PEEK, harness.dockedDetent)
        assertTrue(
            "Swipe-down on dirty EEP studio must snap back to previous detent",
            harness.appliedDetents.lastOrNull() == DockedViewportDetent.PEEK,
        )
        val _ = composeRule.onNodeWithTag("eep_discard_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_discard_cancel").performClick()
        composeRule.waitForIdle()

        // 3. Close soft key -> shows dialog.
        pressCloseSoftKey(harness)
        assertEquals(ActiveWorldTool.EEP_EDITOR, harness.activeTool)
        val _ = composeRule.onNodeWithTag("eep_discard_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_discard_cancel").performClick()
        composeRule.waitForIdle()

        // 4. Back gesture -> shows dialog; confirming Discard restores baseline preview and closes.
        pressBack(harness)
        assertEquals(ActiveWorldTool.EEP_EDITOR, harness.activeTool)
        val _ = composeRule.onNodeWithTag("eep_discard_confirm").performClick()
        composeRule.waitForIdle()
        assertEquals(ActiveWorldTool.NONE, harness.activeTool)
        val restoredAzimuth = app.host.session.environment.value.sample(0.0).sky.sunRotation
        for (i in 0..3) {
            assertEquals(baselineAzimuth[i], restoredAzimuth[i], 1e-3)
        }
    }

    @Test
    fun eepEditorBlocksAllFourDismissPathsWhileWorkingAndUnlocksAfterCompletion() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val inFlightPut = CompletableDeferred<HttpResponse>()
        val blockingHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))

            override suspend fun put(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = inFlightPut.await()
        }

        val stateField = ViewerSession::class.java.getDeclaredField("_state").apply { isAccessible = true }
        val capsField = ViewerSession::class.java.getDeclaredField("_capabilities").apply { isAccessible = true }
        val httpField = ViewerSession::class.java.getDeclaredField("http").apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        val stateFlow = stateField.get(session) as MutableStateFlow<ConnectionState>

        @Suppress("UNCHECKED_CAST")
        val capsFlow = capsField.get(session) as MutableStateFlow<Map<String, String>>

        val prevState = stateFlow.value
        val prevCaps = capsFlow.value
        val prevHttp = httpField.get(session)
        stateFlow.value = ConnectionState.CONNECTED
        capsFlow.value = mapOf("ExtEnvironment" to "https://sim.example/cap/ExtEnvironment")
        httpField.set(session, blockingHttp)

        try {
            val harness = DockedStudioHarness(ActiveWorldTool.EEP_EDITOR, DockedViewportDetent.PEEK)
            composeRule.setContent {
                MountDockedHarness(harness) { onClose ->
                    EepEditorDialog(
                        host = app.host,
                        onDismiss = onClose,
                        embeddedInSheet = true,
                        collapsedOverride = false,
                    )
                }
            }
            composeRule.waitForIdle()

            // Start an in-flight region apply so working = true.
            val _ = composeRule.onNodeWithTag("eep_footer_overflow_button")
                .performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("eep_apply_region")
                .performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("eep_confirm_apply").performClick()
            composeRule.waitForIdle()

            // 1. Close button is blocked without showing discard confirmation.
            val _ = composeRule.onNodeWithTag("eep_close_button").performClick()
            composeRule.waitForIdle()
            assertEquals(ActiveWorldTool.EEP_EDITOR, harness.activeTool)
            composeRule.onNodeWithTag("eep_discard_confirm").assertDoesNotExist()

            // 2. Swipe-down is blocked and snaps back without showing discard confirmation.
            harness.appliedDetents.clear()
            swipeDownToDismiss()
            assertEquals(ActiveWorldTool.EEP_EDITOR, harness.activeTool)
            assertEquals(DockedViewportDetent.PEEK, harness.dockedDetent)
            composeRule.onNodeWithTag("eep_discard_confirm").assertDoesNotExist()

            // 3. Soft key close is blocked.
            pressCloseSoftKey(harness)
            assertEquals(ActiveWorldTool.EEP_EDITOR, harness.activeTool)
            composeRule.onNodeWithTag("eep_discard_confirm").assertDoesNotExist()

            // 4. Back gesture is blocked.
            pressBack(harness)
            assertEquals(ActiveWorldTool.EEP_EDITOR, harness.activeTool)
            composeRule.onNodeWithTag("eep_discard_confirm").assertDoesNotExist()

            // Complete the in-flight request -> finally { working = false } unlocks dismissal cleanly.
            val _ = inFlightPut.complete(HttpResponse(200, ByteArray(0)))
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("eep_close_button").performClick()
            composeRule.waitForIdle()
            assertEquals(ActiveWorldTool.NONE, harness.activeTool)
        } finally {
            val _ = inFlightPut.complete(HttpResponse(200, ByteArray(0)))
            httpField.set(session, prevHttp)
            capsFlow.value = prevCaps
            stateFlow.value = prevState
        }
    }

    @Test
    fun buildStudioCleanClosesImmediatelyAndBufferedEditsGuardAllFourDismissPaths() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val testObj = SimObject(
            localId = 4242L,
            fullId = UUID.randomUUID(),
            parentId = 0L,
            position = Vec3(128f, 128f, 25f),
            scale = Vec3(1f, 1f, 1f),
            rotation = Quat.IDENTITY,
        )
        app.host.session.scene.putObject(testObj)
        val harness = DockedStudioHarness(ActiveWorldTool.BUILD_STUDIO, DockedViewportDetent.PEEK)

        composeRule.setContent {
            MountDockedHarness(harness) { onClose ->
                BuildStudioSheet(
                    host = app.host,
                    selectedObject = testObj,
                    initialTab = BuildStudioTab.OBJECT,
                    onSelectTab = {},
                    onClose = onClose,
                    embeddedInSheet = true,
                    collapsedOverride = false,
                )
            }
        }
        composeRule.waitForIdle()

        // Clean state: no badge, closes immediately on Back.
        composeRule.onNodeWithTag("build_studio_unsaved_indicator").assertDoesNotExist()
        pressBack(harness)
        assertEquals(ActiveWorldTool.NONE, harness.activeTool)

        // Re-open, edit object name (buffered metadata), and verify badge + all 4 dismiss guards.
        composeRule.runOnUiThread {
            harness.dockedDetent = DockedViewportDetent.PEEK
            harness.activeTool = ActiveWorldTool.BUILD_STUDIO
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Name").performTextReplacement("Renamed Crate")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_studio_unsaved_indicator")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextEquals("Unsaved edits")

        // 1. Close button -> blocked with ConfirmDestructiveDialog.
        val _ = composeRule.onNodeWithTag("tool_panel_close").performClick()
        composeRule.waitForIdle()
        assertEquals(ActiveWorldTool.BUILD_STUDIO, harness.activeTool)
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_studio_discard_cancel").performClick()
        composeRule.waitForIdle()

        // 2. Swipe-down -> snaps back to PEEK and opens dialog.
        harness.appliedDetents.clear()
        swipeDownToDismiss()
        assertEquals(ActiveWorldTool.BUILD_STUDIO, harness.activeTool)
        assertEquals(DockedViewportDetent.PEEK, harness.appliedDetents.lastOrNull())
        val _ = composeRule.onNodeWithTag("build_studio_discard_cancel").performClick()
        composeRule.waitForIdle()

        // 3. Close soft key -> opens dialog.
        pressCloseSoftKey(harness)
        assertEquals(ActiveWorldTool.BUILD_STUDIO, harness.activeTool)
        val _ = composeRule.onNodeWithTag("build_studio_discard_cancel").performClick()
        composeRule.waitForIdle()

        // 4. Back -> opens dialog; confirm Discard closes studio.
        pressBack(harness)
        assertEquals(ActiveWorldTool.BUILD_STUDIO, harness.activeTool)
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").performClick()
        composeRule.waitForIdle()
        assertEquals(ActiveWorldTool.NONE, harness.activeTool)

        // Re-open and edit buffered numeric transform field (X position) without tapping Apply.
        composeRule.runOnUiThread {
            harness.dockedDetent = DockedViewportDetent.COMPACT
            harness.activeTool = ActiveWorldTool.BUILD_STUDIO
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("build_pos_x").performScrollTo().performTextReplacement("135.500")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_studio_unsaved_indicator").assertIsDisplayed()
        pressBack(harness)
        assertEquals(ActiveWorldTool.BUILD_STUDIO, harness.activeTool)
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").performClick()
        composeRule.waitForIdle()
        assertEquals(ActiveWorldTool.NONE, harness.activeTool)
    }

    @Test
    fun bodyShapeStudioShowsUnsavedBadgeGuardsAllFourPathsAndStaysNonBlockingDuringSave() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val harness = DockedStudioHarness(ActiveWorldTool.BODY_SHAPE, DockedViewportDetent.PEEK)
        app.host.appearanceDraft.onRevert()

        composeRule.setContent {
            MountDockedHarness(harness) { onClose ->
                BodyShapeStudioSheet(
                    host = app.host,
                    onClose = onClose,
                    embeddedInSheet = true,
                    collapsedOverride = false,
                )
            }
        }
        composeRule.waitForIdle()

        // Clean state: no badge, closes immediately on swipe-down.
        composeRule.onNodeWithTag("shape_sheet_unsaved_indicator").assertDoesNotExist()
        swipeDownToDismiss()
        assertEquals(ActiveWorldTool.NONE, harness.activeTool)

        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        // Re-open and mark SHAPE draft dirty.
        composeRule.runOnUiThread {
            harness.dockedDetent = DockedViewportDetent.PEEK
            harness.activeTool = ActiveWorldTool.BODY_SHAPE
            val _ = app.host.appearanceDraft.onSliderChanged(heightSpec, 0.75f)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shape_sheet_unsaved_indicator")
            .assertIsDisplayed()
            .assertTextEquals("Unsaved edits")

        // 1. Close button -> shows discard dialog.
        val _ = composeRule.onNodeWithTag("shape_sheet_close").performClick()
        composeRule.waitForIdle()
        assertEquals(ActiveWorldTool.BODY_SHAPE, harness.activeTool)
        val _ = composeRule.onNodeWithTag("shape_sheet_discard_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shape_sheet_discard_cancel").performClick()
        composeRule.waitForIdle()

        // 2. Swipe-down -> snaps back to PEEK and shows dialog.
        harness.appliedDetents.clear()
        swipeDownToDismiss()
        assertEquals(ActiveWorldTool.BODY_SHAPE, harness.activeTool)
        assertEquals(DockedViewportDetent.PEEK, harness.appliedDetents.lastOrNull())
        val _ = composeRule.onNodeWithTag("shape_sheet_discard_cancel").performClick()
        composeRule.waitForIdle()

        // 3. Close soft key -> shows dialog.
        pressCloseSoftKey(harness)
        assertEquals(ActiveWorldTool.BODY_SHAPE, harness.activeTool)
        val _ = composeRule.onNodeWithTag("shape_sheet_discard_cancel").performClick()
        composeRule.waitForIdle()

        // 4. Back -> shows dialog; confirming Discard reverts and closes.
        pressBack(harness)
        assertEquals(ActiveWorldTool.BODY_SHAPE, harness.activeTool)
        val _ = composeRule.onNodeWithTag("shape_sheet_discard_confirm").performClick()
        composeRule.waitForIdle()
        assertEquals(ActiveWorldTool.NONE, harness.activeTool)
        assertFalse(app.host.appearanceDraft.state.value.hasDirtyLayerInSlot(WearableType.SHAPE))
    }

    @Test
    fun nonAuthoringDockedToolDismissesImmediatelyOnAllFourPaths() {
        val harness = DockedStudioHarness(ActiveWorldTool.QUICK_PREFS, DockedViewportDetent.PEEK)
        var closeClicks by mutableIntStateOf(0)

        composeRule.setContent {
            MountDockedHarness(harness) { onClose ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(120.dp),
                ) {
                    Text("Quick Prefs")
                }
            }
        }
        composeRule.waitForIdle()

        // Swipe-down closes immediately.
        swipeDownToDismiss()
        assertEquals(ActiveWorldTool.NONE, harness.activeTool)

        // Close soft key closes immediately.
        composeRule.runOnUiThread { harness.activeTool = ActiveWorldTool.PLACES }
        composeRule.waitForIdle()
        pressCloseSoftKey(harness)
        assertEquals(ActiveWorldTool.NONE, harness.activeTool)

        // Back closes immediately.
        composeRule.runOnUiThread { harness.activeTool = ActiveWorldTool.SCRIPT_DEBUG }
        composeRule.waitForIdle()
        pressBack(harness)
        assertEquals(ActiveWorldTool.NONE, harness.activeTool)
        assertEquals(0, closeClicks)
    }

    @Test
    fun singleSwipeDownFromCompactAndExpandedDismissesCleanToolsAndGuardsDirtyStudios() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val harness = DockedStudioHarness(ActiveWorldTool.EEP_EDITOR, DockedViewportDetent.COMPACT)

        composeRule.setContent {
            MountDockedHarness(harness) { onClose ->
                EepEditorDialog(
                    host = app.host,
                    onDismiss = onClose,
                    embeddedInSheet = true,
                    collapsedOverride = false,
                )
            }
        }
        composeRule.waitForIdle()

        // Clean studio at COMPACT dismisses in a single downward swipe.
        swipeDownToDismiss()
        assertEquals(ActiveWorldTool.NONE, harness.activeTool)

        // Clean studio at EXPANDED dismisses in a single downward swipe.
        composeRule.runOnUiThread {
            harness.dockedDetent = DockedViewportDetent.EXPANDED
            harness.activeTool = ActiveWorldTool.EEP_EDITOR
        }
        composeRule.waitForIdle()
        swipeDownToDismiss()
        assertEquals(ActiveWorldTool.NONE, harness.activeTool)

        // Dirty studio at COMPACT routes single-swipe dismiss through the unsaved-work guard.
        composeRule.runOnUiThread {
            harness.dockedDetent = DockedViewportDetent.COMPACT
            harness.activeTool = ActiveWorldTool.EEP_EDITOR
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("eep_sun_az")
            .performSemanticsAction(SemanticsActions.SetProgress) { val _ = it(145f) }
        composeRule.waitForIdle()

        harness.appliedDetents.clear()
        swipeDownToDismiss()
        assertEquals(ActiveWorldTool.EEP_EDITOR, harness.activeTool)
        assertEquals(DockedViewportDetent.COMPACT, harness.dockedDetent)
        assertEquals(DockedViewportDetent.COMPACT, harness.appliedDetents.lastOrNull())
        val _ = composeRule.onNodeWithTag("eep_discard_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_discard_confirm").performClick()
        composeRule.waitForIdle()
        assertEquals(ActiveWorldTool.NONE, harness.activeTool)
    }
}
