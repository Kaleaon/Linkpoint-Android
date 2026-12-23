package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.OfflineOutboxResult
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.UiInteractionSound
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
 * Behavioral Robolectric Compose tests verifying phone sheet host hardening across:
 * 1. [ThemedBottomSheet] and [OfflineOutboxReviewSheet] non-dismissible swipe-down protection.
 * 2. [SystemDialogSheetHost] vertical drag-to-dismiss on the drag handle and Zen navigation-bar insets.
 * 3. [WorldDockedViewportHostFrame] IME padding ordering before max-height cap and PEEK fling dismiss.
 */
@RunWith(RobolectricTestRunner::class)
class PhoneSheetHostsHardeningRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun dispatchInsets(
        view: View,
        navBottom: Int = 0,
        imeBottom: Int = 0,
    ) {
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navBottom))
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeBottom))
            .build()
        val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(
        session: Any,
        fieldName: String,
        value: T,
    ) {
        val field = session.javaClass.getDeclaredField(fieldName)
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<T>
        flow.value = value
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun themedBottomSheetBlocksSwipeDownWhenCanDismissIsFalseAndInvokesOnDismissBlocked() {
        var canDismiss by mutableStateOf(false)
        var dismissCount = 0
        var blockedCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                ThemedBottomSheet(
                    onDismissRequest = { dismissCount++ },
                    title = "Locked Sheet",
                    canDismiss = canDismiss,
                    onDismissBlocked = { blockedCount++ },
                    modifier = Modifier.testTag("locked_themed_sheet"),
                ) {
                    Text(
                        text = "Syncing outbox items",
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp)
                            .testTag("locked_themed_sheet_body"),
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_bottom_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("locked_themed_sheet_body").assertIsDisplayed()

        // Swipe down while locked: sheet must stay visible and invoke onDismissBlocked.
        val _ = composeRule.onNodeWithTag("adaptive_bottom_sheet").performTouchInput {
            swipeDown(startY = top + 24f, endY = bottom + 300f, durationMillis = 120L)
        }
        composeRule.waitForIdle()

        assertEquals("Dismiss must not fire while canDismiss is false", 0, dismissCount)
        assertTrue("onDismissBlocked must fire when swipe-down is rejected", blockedCount >= 1)
        val _ = composeRule.onNodeWithTag("adaptive_bottom_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("locked_themed_sheet_body").assertIsDisplayed()

        // Unlock dismissal and verify swipe-down now dismisses cleanly.
        composeRule.runOnUiThread { canDismiss = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_bottom_sheet").performTouchInput {
            swipeDown(startY = top + 24f, endY = bottom + 300f, durationMillis = 120L)
        }
        composeRule.waitForIdle()

        assertEquals("Dismiss must fire once canDismiss is true", 1, dismissCount)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun themedBottomSheetGuardsCustomCallerSheetStateFromStayingHiddenWhileLocked() {
        var dismissCount = 0
        var blockedCount = 0
        lateinit var customSheetState: SheetState

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                customSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                ThemedBottomSheet(
                    onDismissRequest = { dismissCount++ },
                    title = "Custom State Sheet",
                    sheetState = customSheetState,
                    canDismiss = false,
                    onDismissBlocked = { blockedCount++ },
                ) {
                    Text(
                        text = "Protected body",
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp)
                            .testTag("custom_state_sheet_body"),
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_bottom_sheet").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("adaptive_bottom_sheet").performTouchInput {
            swipeDown(startY = top + 24f, endY = bottom + 300f, durationMillis = 120L)
        }
        composeRule.waitForIdle()

        assertEquals(0, dismissCount)
        assertTrue("Custom SheetState blocked swipe must invoke onDismissBlocked", blockedCount >= 1)
        assertTrue(
            "Custom SheetState must not remain SheetValue.Hidden while canDismiss is false",
            customSheetState.currentValue != SheetValue.Hidden,
        )
        val _ = composeRule.onNodeWithTag("custom_state_sheet_body").assertIsDisplayed()
    }

    @Test
    fun offlineOutboxReviewSheetStaysVisibleOnSwipeDownWhileSyncing() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Resident"
        val scope = host.activeAccountKey()
        val item = (
            host.offlineOutboxStore.enqueueNotecardDraft(
                scope,
                "Sync Guard Note",
                "",
                "Do not trap behind scrim",
            ) as OfflineOutboxResult.Ok
            ).value
        var dismissed = false

        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    OfflineOutboxReviewSheet(
                        host = host,
                        items = listOf(item),
                        syncing = true,
                        syncNotice = "Syncing...",
                        onDismiss = { dismissed = true },
                    )
                }
            }

            composeRule.mainClock.advanceTimeBy(400L)
            val _ = composeRule.onNodeWithTag("adaptive_bottom_sheet").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("offline_outbox_review_list").assertIsDisplayed()

            val _ = composeRule.onNodeWithTag("adaptive_bottom_sheet").performTouchInput {
                swipeDown(startY = top + 24f, endY = bottom + 320f, durationMillis = 120L)
            }
            composeRule.mainClock.advanceTimeBy(500L)

            assertFalse("OfflineOutboxReviewSheet must not dismiss while syncing", dismissed)
            val _ = composeRule.onNodeWithTag("adaptive_bottom_sheet").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("offline_outbox_review_list").assertIsDisplayed()
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun systemDialogSheetHostSwipeDownOnDragHandleEmitsCloseCueOnceAndDismissesPrompt() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val session = host.session
        val capturedAudio = mutableListOf<UiInteractionSound>()
        val alert = NotificationRecord(
            id = "alert:${UUID.randomUUID()}",
            category = NotificationCategory.ALERTS,
            kind = NotificationKind.SIMULATOR_ALERT,
            title = "Region Notice",
            subtitle = "Estate",
            body = "Swipe down on the handle to close this notice.",
            timestampMs = 1_000L,
            status = NotificationStatus.UNREAD,
            modal = true,
        )

        setSessionFlow(session, "_notifications", listOf(alert))
        setSessionFlow(session, "_offers", emptyList<PendingOffer>())

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    CompositionLocalProvider(LocalUiAudioFeedback provides { capturedAudio += it }) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            SystemDialogSheetHost(
                                host = host,
                                modifier = Modifier.align(Alignment.BottomCenter),
                            )
                        }
                    }
                }
            }

            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("simulator_alert_sheet").assertIsDisplayed()
            val handle = composeRule.onNodeWithTag("system_dialog_drag_handle")
            val _ = handle.assertIsDisplayed().assertHeightIsAtLeast(48.dp)

            val _ = handle.performTouchInput {
                swipeDown(startY = centerY, endY = centerY + 320f, durationMillis = 100L)
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("simulator_alert_sheet").assertDoesNotExist()
            assertEquals(
                "Swipe-down dismiss must emit DRAWER_CLOSE exactly once",
                1,
                capturedAudio.count { it == UiInteractionSound.DRAWER_CLOSE },
            )
        } finally {
            setSessionFlow(session, "_notifications", emptyList<NotificationRecord>())
        }
    }

    @Test
    fun systemDialogSheetHostInZenModeReservesBottomNavigationBarInsets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val session = host.session
        val alert = NotificationRecord(
            id = "alert:zen:${UUID.randomUUID()}",
            category = NotificationCategory.ALERTS,
            kind = NotificationKind.SIMULATOR_ALERT,
            title = "Region restart in 5 minutes",
            subtitle = "Estate",
            body = "This region will restart in 5 minutes for maintenance.",
            timestampMs = 1_000L,
            status = NotificationStatus.UNREAD,
            modal = true,
        )
        setSessionFlow(session, "_notifications", listOf(alert))
        lateinit var hostView: View
        var navInsetPx = 0

        try {
            composeRule.setContent {
                hostView = LocalView.current
                navInsetPx = with(LocalDensity.current) { 48.dp.roundToPx() }
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        SystemDialogSheetHost(
                            host = host,
                            isZen = true,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }

            composeRule.waitForIdle()
            val sheetBefore = composeRule.onNodeWithTag("region_restart_sheet").getUnclippedBoundsInRoot()
            val hostBefore = composeRule.onNodeWithTag("system_dialog_sheet_host").getUnclippedBoundsInRoot()

            composeRule.runOnUiThread {
                dispatchInsets(hostView, navBottom = navInsetPx)
            }
            composeRule.waitForIdle()

            val sheetAfter = composeRule.onNodeWithTag("region_restart_sheet").getUnclippedBoundsInRoot()
            val hostAfter = composeRule.onNodeWithTag("system_dialog_sheet_host").getUnclippedBoundsInRoot()

            val reservedBottomDp = (hostAfter.bottom - sheetAfter.bottom) - (hostBefore.bottom - sheetBefore.bottom)
            assertTrue(
                "Zen mode SystemDialogSheetHost must reserve ~48dp bottom navigation-bar inset (got $reservedBottomDp)",
                reservedBottomDp >= 40.dp,
            )
        } finally {
            setSessionFlow(session, "_notifications", emptyList<NotificationRecord>())
        }
    }

    @Test
    fun worldDockedViewportHostFrameAppliesImePaddingBeforeMaxHeightCap() {
        lateinit var hostView: View
        var imeInsetPx = 0
        val dockMaxHeight = 320.dp

        composeRule.setContent {
            hostView = LocalView.current
            imeInsetPx = with(LocalDensity.current) { 260.dp.roundToPx() }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(modifier = Modifier.fillMaxSize()) {
                    WorldDockedViewportHostFrame(
                        dockedDetent = DockedViewportDetent.COMPACT,
                        viewportMaxHeight = 891.dp,
                        effectiveDockMaxHeight = dockMaxHeight,
                        dockedTrailingDrawerActive = false,
                        isDockedDragging = false,
                        dockedDragDeltaPx = 0f,
                        onDockedDragDeltaChange = {},
                        onDockedDragStarted = {},
                        onDockedDragEnded = {},
                        onApplyDetent = {},
                        onDismissDockedTool = {},
                        modifier = Modifier.align(Alignment.BottomCenter),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(220.dp)
                                .testTag("docked_tool_ime_content"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val contentBefore = composeRule.onNodeWithTag("docked_tool_ime_content").getUnclippedBoundsInRoot()

        composeRule.runOnUiThread {
            dispatchInsets(hostView, imeBottom = imeInsetPx)
        }
        composeRule.waitForIdle()

        val contentAfter = composeRule.onNodeWithTag("docked_tool_ime_content").getUnclippedBoundsInRoot()

        assertTrue(
            "IME inset must lift docked tool content upward (before bottom=${contentBefore.bottom}, after bottom=${contentAfter.bottom})",
            contentAfter.bottom <= contentBefore.bottom - 200.dp,
        )
        assertTrue(
            "Docked tool content must keep readable height (~220dp) instead of being crushed under dockMaxHeight (got ${contentAfter.height})",
            contentAfter.height >= 200.dp,
        )
    }

    @Test
    fun worldDockedViewportHostFrameDownwardFlingFromPeekClearsActiveToolAndCameraControls() {
        var dockedDetent by mutableStateOf(DockedViewportDetent.PEEK)
        var isDragging by mutableStateOf(false)
        var dragDeltaPx by mutableFloatStateOf(0f)
        var activeTool by mutableStateOf(ActiveWorldTool.QUICK_PREFS)
        var camControlsExpanded by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(modifier = Modifier.fillMaxSize()) {
                    if (camControlsExpanded || activeTool != ActiveWorldTool.NONE) {
                        WorldDockedViewportHostFrame(
                            dockedDetent = dockedDetent,
                            viewportMaxHeight = 891.dp,
                            effectiveDockMaxHeight = DockedViewportDetentMath.heightForDetent(dockedDetent, 891.dp),
                            dockedTrailingDrawerActive = false,
                            isDockedDragging = isDragging,
                            dockedDragDeltaPx = dragDeltaPx,
                            onDockedDragDeltaChange = { delta -> dragDeltaPx += delta },
                            onDockedDragStarted = {
                                isDragging = true
                                dragDeltaPx = 0f
                            },
                            onDockedDragEnded = {
                                isDragging = false
                                dragDeltaPx = 0f
                            },
                            onApplyDetent = { dockedDetent = it },
                            onDismissDockedTool = {
                                if (camControlsExpanded) {
                                    camControlsExpanded = false
                                } else {
                                    activeTool = ActiveWorldTool.NONE
                                }
                            },
                            modifier = Modifier.align(Alignment.BottomCenter),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(64.dp),
                            )
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_docked_drag_handle").assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        // Downward fling from PEEK clears activeTool.
        val _ = composeRule.onNodeWithTag("world_docked_drag_handle").performTouchInput {
            swipeDown(startY = centerY, endY = centerY + 260f, durationMillis = 100L)
        }
        composeRule.waitForIdle()
        assertEquals(ActiveWorldTool.NONE, activeTool)
        composeRule.onNodeWithTag("world_docked_tool_host").assertDoesNotExist()

        // Re-open with camControlsExpanded at PEEK and verify downward fling clears camControlsExpanded.
        composeRule.runOnUiThread {
            dockedDetent = DockedViewportDetent.PEEK
            camControlsExpanded = true
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_docked_drag_handle").performTouchInput {
            swipeDown(startY = centerY, endY = centerY + 260f, durationMillis = 100L)
        }
        composeRule.waitForIdle()
        assertFalse("Downward fling from PEEK must clear camControlsExpanded", camControlsExpanded)
        composeRule.onNodeWithTag("world_docked_tool_host").assertDoesNotExist()
    }

    @Test
    fun worldDockedViewportHostFrameRendersFloatingAndBottomDockedShapesInLtrAndRtl() {
        var trailingDrawerActive by mutableStateOf(true)
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        WorldDockedViewportHostFrame(
                            dockedDetent = DockedViewportDetent.COMPACT,
                            viewportMaxHeight = 891.dp,
                            effectiveDockMaxHeight = 360.dp,
                            dockedTrailingDrawerActive = trailingDrawerActive,
                            isDockedDragging = false,
                            dockedDragDeltaPx = 0f,
                            onDockedDragDeltaChange = {},
                            onDockedDragStarted = {},
                            onDockedDragEnded = {},
                            onApplyDetent = {},
                            onDismissDockedTool = {},
                            modifier = Modifier.align(
                                if (trailingDrawerActive) Alignment.TopEnd else Alignment.BottomCenter,
                            ),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(120.dp)
                                    .testTag("world_docked_shape_content"),
                            )
                        }
                    }
                }
            }
        }

        for (floating in listOf(true, false)) {
            for (direction in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
                composeRule.runOnUiThread {
                    trailingDrawerActive = floating
                    layoutDirection = direction
                }
                composeRule.waitForIdle()
                val _ = composeRule
                    .onNodeWithTag("world_docked_shape_content")
                    .assertIsDisplayed()
            }
        }
    }
}
