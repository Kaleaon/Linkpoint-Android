package app.linkpoint.viewer.ui

import android.os.StrictMode
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ScriptDialog
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.GestureStep
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.GroupNoticeDraft
import app.linkpoint.viewer.data.ScheduledGroupNotice
import app.linkpoint.viewer.data.ScheduledNoticeStatus
import app.linkpoint.viewer.groups.ScheduledGroupNoticeCoordinator
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class UiStoreOffloadStrictModeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private inline fun <T> withStrictDiskPolicy(block: () -> T): T {
        val previous = StrictMode.getThreadPolicy()
        return try {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder()
                    .detectDiskReads()
                    .detectDiskWrites()
                    .penaltyDeath()
                    .build(),
            )
            block()
        } finally {
            StrictMode.setThreadPolicy(previous)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedActiveGestures(session: ViewerSession, gestures: List<ActiveGesture>) {
        val field = ViewerSession::class.java.getDeclaredField("_activeGestures")
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<List<ActiveGesture>>
        flow.value = gestures
    }

    @Test
    fun gestureSoundboardUiSurfacesDoZeroMainThreadDiskIoUnderStrictMode() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val accountScope = app.host.activeAccountKey()
        val waveId = UUID.randomUUID()
        val _ = app.host.gestureSoundboardStore.clearAccount(accountScope)
        val _ = app.host.gestureSoundboardStore.setFavorite(accountScope, waveId, true)
        val _ = app.host.gestureSoundboardStore.setQuickStripVisible(accountScope, true)
        seedActiveGestures(
            app.host.session,
            listOf(
                ActiveGesture(
                    itemId = waveId,
                    assetId = UUID.randomUUID(),
                    name = "Friendly Wave",
                    trigger = "/wave",
                    steps = listOf(GestureStep.Chat("Hello!")),
                    loaded = true,
                ),
            ),
        )

        val ioScheduler = TestCoroutineScheduler()
        val ioDispatcher = StandardTestDispatcher(ioScheduler)
        var activeSurface by mutableStateOf(0)

        GestureSoundboardIo.withDispatcherOverrideForTest(ioDispatcher) {
            withStrictDiskPolicy {
                composeRule.setContent {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        when (activeSurface) {
                            0 -> WorldChatBar(
                                host = app.host,
                                focusRequester = remember { FocusRequester() },
                                onOpenFullChat = {},
                            )

                            1 -> WorldQuickSoundboardStripHost(
                                host = app.host,
                                barMinHeight = 56.dp,
                                suppressed = false,
                            )

                            else -> WorldGesturesSheet(
                                host = app.host,
                                onOpenManager = {},
                            )
                        }
                    }
                }
                composeRule.waitForIdle()
            }

            ioScheduler.advanceUntilIdle()
            composeRule.waitForIdle()

            // Interacting with chat trigger autocomplete must not do main-thread disk I/O.
            withStrictDiskPolicy {
                composeRule.onNodeWithTag("world_chat_input").performTextInput("/")
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("chat_gesture_chip_$waveId").performClick()
                composeRule.waitForIdle()
            }

            assertEquals(
                "Usage write should be deferred off the main thread until I/O dispatcher drains",
                null,
                app.host.gestureSoundboardStore.load(accountScope).recentUsedAtMs[waveId],
            )
            ioScheduler.advanceUntilIdle()
            assertTrue(
                "Expected deferred usage write to persist after I/O dispatcher drains",
                (app.host.gestureSoundboardStore.load(accountScope).recentUsedAtMs[waveId] ?: 0L) > 0L,
            )

            // Switch to WorldQuickSoundboardStripHost under StrictMode.
            withStrictDiskPolicy {
                composeRule.runOnUiThread { activeSurface = 1 }
                composeRule.waitForIdle()
            }
            ioScheduler.advanceUntilIdle()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("world_quick_soundboard_strip").assertIsDisplayed()

            // Switch to WorldGesturesSheet under StrictMode.
            withStrictDiskPolicy {
                composeRule.runOnUiThread { activeSurface = 2 }
                composeRule.waitForIdle()
            }
            ioScheduler.advanceUntilIdle()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("world_gestures_sheet").assertIsDisplayed()
        }
    }

    @Test
    fun scriptDialogSheetOffloadsShortcutLoadsAndPinWritesUnderStrictMode() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val accountScope = app.host.activeScriptDialogAccountScope()
        val objectId = UUID.randomUUID()
        val ownerId = UUID.randomUUID()
        val _ = app.host.scriptDialogShortcutsStore.clearAccount(accountScope)
        val _ = app.host.scriptDialogShortcutsStore.togglePinnedButton(
            accountScope = accountScope,
            objectId = objectId,
            objectName = "Lounge Chair",
            ownerId = ownerId,
            label = "Sit",
            nowMs = 1_000L,
        )

        val dialog = ScriptDialog(
            objectId = objectId,
            objectName = "Lounge Chair",
            ownerName = "Maya Linden",
            ownerId = ownerId,
            message = "Choose a pose:",
            channel = -9001,
            imageId = UUID(0, 0),
            buttons = listOf("Sit", "Stand"),
        )

        val ioScheduler = TestCoroutineScheduler()
        val ioDispatcher = StandardTestDispatcher(ioScheduler)

        ScriptDialogShortcutsIo.withDispatcherOverrideForTest(ioDispatcher) {
            withStrictDiskPolicy {
                composeRule.setContent {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        ScriptDialogSheetContent(
                            host = app.host,
                            dialog = dialog,
                            queueSize = 1,
                            isConnected = true,
                            disconnectedMsg = "Disconnected",
                            reconnectingNotice = null,
                            onDisconnected = {},
                        )
                    }
                }
                composeRule.waitForIdle()
            }

            ioScheduler.advanceUntilIdle()
            composeRule.waitForIdle()

            // Persisted pin "Sit" (index 0) should hydrate after background I/O completes.
            val _ = composeRule.onNodeWithTag("script_dialog_pinned_chip_0").assertIsDisplayed()

            // Long-pressing button 1 ("Stand") to pin it must not touch disk on the main thread.
            withStrictDiskPolicy {
                val _ = composeRule.onNodeWithTag("script_dialog_button_1").performTouchInput { longClick() }
                composeRule.waitForIdle()
            }

            assertFalse(
                "Pin mutation should be queued on ScriptDialogShortcutsIo rather than written synchronously",
                app.host.scriptDialogShortcutsStore
                    .loadForDialog(accountScope, objectId, "Lounge Chair", ownerId)
                    .pinnedButtons
                    .any { it.label == "Stand" },
            )
            ioScheduler.advanceUntilIdle()
            composeRule.waitForIdle()

            assertTrue(
                "Expected deferred pin mutation to persist after I/O dispatcher drains",
                app.host.scriptDialogShortcutsStore
                    .loadForDialog(accountScope, objectId, "Lounge Chair", ownerId)
                    .pinnedButtons
                    .any { it.label == "Stand" },
            )
        }
    }

    @Test
    fun groupDetailAndPostGroupNoticeDialogOffloadComposerIoAndGuardDraftHydration() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val groupId = UUID.randomUUID()
        val group = GroupInfo(id = groupId, name = "Builders Guild", acceptNotices = true)
        val accountScope = ScheduledGroupNoticeCoordinator.resolveAccountScope(app.host)
        val _ = app.host.groupNoticeComposerStore.clearAccount(accountScope)
        val _ = app.host.groupNoticeComposerStore.saveDraft(
            accountScope = accountScope,
            groupId = groupId,
            subject = "Persisted Draft Subject",
            body = "Persisted Draft Body",
            attachmentItemId = null,
            attachmentName = null,
        )
        val _ = app.host.groupNoticeComposerStore.scheduleNotice(
            ScheduledGroupNotice(
                id = "sched-1",
                accountScope = accountScope,
                groupId = groupId.toString(),
                groupName = group.name,
                subject = "Upcoming Build Jam",
                body = "Starts soon",
                scheduledAtMs = System.currentTimeMillis() + 3_600_000L,
                status = ScheduledNoticeStatus.PENDING,
            ),
        )

        val ioScheduler = TestCoroutineScheduler()
        val ioDispatcher = StandardTestDispatcher(ioScheduler)
        var showDialog by mutableStateOf(true)

        GroupNoticeComposerIo.withDispatcherOverrideForTest(ioDispatcher) {
            withStrictDiskPolicy {
                composeRule.setContent {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        if (showDialog) {
                            PostGroupNoticeDialog(
                                host = app.host,
                                group = group,
                                onDismiss = { showDialog = false },
                            )
                        }
                    }
                }
                composeRule.waitForIdle()
            }

            // Advance past debounce window BEFORE async draft load finishes: stored draft must NOT be overwritten with empty text!
            composeRule.mainClock.advanceTimeBy(GROUP_NOTICE_DRAFT_SAVE_DEBOUNCE_MS + 200L)
            composeRule.waitForIdle()
            assertEquals(
                "Empty initial state before async draft hydration must not overwrite stored draft",
                "Persisted Draft Subject",
                app.host.groupNoticeComposerStore.loadDraft(accountScope, groupId)?.subject,
            )

            // Drain background I/O lane so persisted draft hydrates into the composer.
            ioScheduler.advanceUntilIdle()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("group_post_notice_subject")
                .assertTextContains("Persisted Draft Subject")
            val _ = composeRule.onNodeWithTag("group_post_notice_body")
                .assertTextContains("Persisted Draft Body")

            // Dismissing must not do synchronous main-thread disk I/O.
            withStrictDiskPolicy {
                val _ = composeRule.onNodeWithTag("group_post_notice_cancel").performClick()
                composeRule.waitForIdle()
            }
            ioScheduler.advanceUntilIdle()
        }
    }

    @Test
    fun postGroupNoticeDialogContentLateDraftDoesNotClobberUserTypingAndDebouncesAutosave() {
        var initialDraft by mutableStateOf<GroupNoticeDraft?>(null)
        var draftLoaded by mutableStateOf(false)
        val savedSubjects = mutableListOf<String>()
        var scheduleAttempts = 0
        var dismissed = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PostGroupNoticeDialogContent(
                    inv = InventoryState(),
                    onSendNotice = { _, _, _ -> Result.success(Unit) },
                    onDismiss = { dismissed = true },
                    attachmentPickerSheet = { _, _ -> },
                    initialDraft = initialDraft,
                    draftLoaded = draftLoaded,
                    onSaveDraft = { subject, _, _, _ -> savedSubjects += subject },
                    onScheduleNotice = { _, _, _, _ ->
                        scheduleAttempts += 1
                        Result.failure(IllegalStateException("WorkManager unavailable"))
                    },
                )
            }
        }

        // User starts typing before async draft load completes.
        composeRule.onNodeWithTag("group_post_notice_subject").performTextInput("Fresh User Subject")
        composeRule.waitForIdle()

        // Late-arriving stored draft finishes loading; it must NOT clobber user's typed text.
        composeRule.runOnUiThread {
            initialDraft = GroupNoticeDraft(
                groupId = UUID.randomUUID().toString(),
                subject = "Old Stored Draft",
                body = "Old Stored Body",
            )
            draftLoaded = true
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("group_post_notice_subject")
            .assertTextContains("Fresh User Subject")

        // Before debounce window elapses, autosave has not fired yet.
        assertTrue("Draft autosave should be debounced", savedSubjects.isEmpty())
        composeRule.mainClock.advanceTimeBy(GROUP_NOTICE_DRAFT_SAVE_DEBOUNCE_MS + 100L)
        composeRule.waitForIdle()
        assertEquals(listOf("Fresh User Subject"), savedSubjects)

        // Scheduling failure must surface inline error and NOT dismiss the dialog.
        val _ = composeRule.onNodeWithTag("group_post_notice_mode_schedule").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("group_post_notice_send").performClick()
        composeRule.waitForIdle()
        assertEquals("Expected schedule callback to be invoked", 1, scheduleAttempts)
        assertFalse("Scheduling failure must keep dialog open", dismissed)
        val _ = composeRule.onNodeWithTag("group_post_notice_error").performScrollTo().assertIsDisplayed()
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<T>
        flow.value = value
    }

    @Test
    fun groupDetailViewOffloadsScheduledNoticesLoadUnderStrictMode() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val groupId = UUID.randomUUID()
        val group = GroupInfo(id = groupId, name = "Builders Guild", acceptNotices = true)
        val accountScope = ScheduledGroupNoticeCoordinator.resolveAccountScope(app.host)
        val _ = app.host.groupNoticeComposerStore.clearAccount(accountScope)
        val _ = app.host.groupNoticeComposerStore.scheduleNotice(
            ScheduledGroupNotice(
                id = "sched-detail-1",
                accountScope = accountScope,
                groupId = groupId.toString(),
                groupName = group.name,
                subject = "Scheduled Builder Meetup",
                body = "Bring your prims",
                scheduledAtMs = System.currentTimeMillis() + 3_600_000L,
                status = ScheduledNoticeStatus.PENDING,
            ),
        )
        setSessionFlow(app.host.session, "_groups", listOf(group))
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_GROUPS, "groups")

        val ioScheduler = TestCoroutineScheduler()
        val ioDispatcher = StandardTestDispatcher(ioScheduler)

        GroupNoticeComposerIo.withDispatcherOverrideForTest(ioDispatcher) {
            withStrictDiskPolicy {
                composeRule.setContent {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        Column {
                            GroupsScreen(app.host)
                        }
                    }
                }
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("group_name_$groupId").performClick()
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("group_tab_notices").performClick()
                composeRule.waitForIdle()
            }

            ioScheduler.advanceUntilIdle()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText("Scheduled Builder Meetup", substring = true).assertIsDisplayed()
        }
    }
}
