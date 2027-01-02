package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.chat.GestureTriggerSuggestion
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.OutfitsInventorySnapshot
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.GestureStep
import app.linkpoint.viewer.ChatDraftKey
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.input.ActionWheelCategory
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
class WorldActionDispatcherMigrationComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val createdHosts = mutableListOf<ViewerHost>()

    @After
    fun tearDown() {
        createdHosts.forEach { it.close() }
        createdHosts.clear()
    }

    private fun createHost(name: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(name, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp)).also { host ->
            host.worldInput.worldActive = true
            host.worldInput.viewportFocused = true
            createdHosts += host
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: Any, fieldName: String, value: T) {
        val (owner, field) = try {
            session to session.javaClass.getDeclaredField(fieldName)
        } catch (_: NoSuchFieldException) {
            session.javaClass.declaredFields.filter { it.name.endsWith("State") }
                .firstNotNullOf { delegateField ->
                    delegateField.isAccessible = true
                    val delegate = delegateField.get(session) ?: return@firstNotNullOf null
                    try {
                        delegate to delegate.javaClass.getDeclaredField(fieldName)
                    } catch (_: NoSuchFieldException) {
                        null
                    }
                }
        }
        field.isAccessible = true
        val flow = field.get(owner) as MutableStateFlow<T>
        flow.value = value
    }

    @Test
    fun phototoolsForceRebakeShowsErrorOnFailureAndSentOnlyOnSuccess() {
        val host = createHost("phototools_rebake_feedback")
        val sentText = host.app.getString(FeatureWorldToolsR.string.phototools_avatar_rebake_sent)
        var shouldFail = true

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PhototoolsAvatarQuickPrepCard(
                    host = host,
                    onForceRebake = {
                        if (shouldFail) {
                            throw IOException("bake cap 503")
                        }
                    },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("phototools_force_rebake").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("phototools_rebake_status").assertIsDisplayed()
        val errorNodeText = composeRule.onNodeWithTag("phototools_rebake_status")
            .fetchSemanticsNode()
            .config
            .let { cfg ->
                cfg.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }
                    ?.joinToString("") { it.text }
                    .orEmpty()
            }
        assertTrue("Inline error status must be non-blank", errorNodeText.isNotBlank())
        assertNotEquals("Failed rebake must not show sent confirmation", sentText, errorNodeText)

        shouldFail = false
        composeRule.onNodeWithTag("phototools_force_rebake").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("phototools_rebake_status")
            .assertIsDisplayed()
            .assertTextEquals(sentText)
    }

    @Test
    fun gamepadActionWheelReportsOutfitFailureUnlessNoticeAlreadyEmitted() {
        val host = createHost("action_wheel_outfit_result_feedback")
        val renderer = FakeWorldRenderEngine()
        val outfitFolderId = UUID.randomUUID()
        val outfitFolder = InventoryFolder(
            id = outfitFolderId,
            parentId = UUID.randomUUID(),
            name = "Cyber Jacket",
            typeDefault = 47,
            version = 1,
        )
        setSessionFlow(
            host.session,
            "_outfitsInventorySnapshot",
            OutfitsInventorySnapshot(savedOutfitFolders = listOf(outfitFolder)),
        )

        val snackbarHostState = SnackbarHostState()
        var nextResult: OutfitActionResult = OutfitActionResult.Failed("Missing outfit asset")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                    GamepadActionWheelOverlay(
                        host = host,
                        renderer = renderer,
                        onToggleTool = {},
                        wearOutfitFolderResult = { nextResult },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val outfitsCategoryIndex = ActionWheelCategory.DEFAULT_SLOTS.indexOf(ActionWheelCategory.OUTFITS)
        composeRule.runOnUiThread { host.worldInput.openActionWheelSubRing(outfitsCategoryIndex) }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("gamepad_action_wheel_slice_0").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertFalse(host.worldInput.actionWheelState.value.isOpen)
        assertEquals(
            "Missing outfit asset",
            snackbarHostState.currentSnackbarData?.visuals?.message,
        )

        snackbarHostState.currentSnackbarData?.dismiss()
        nextResult = OutfitActionResult.NotConnected
        composeRule.runOnUiThread { host.worldInput.openActionWheelSubRing(outfitsCategoryIndex) }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("gamepad_action_wheel_slice_0").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertFalse(host.worldInput.actionWheelState.value.isOpen)
        assertNull(
            "NotConnected has noticeAlreadyEmitted=true and must not show a duplicate snackbar",
            snackbarHostState.currentSnackbarData,
        )
    }

    @Test
    fun gamepadActionWheelReportsDisconnectedFeedbackForSitStandSlice() {
        val host = createHost("action_wheel_sit_stand_disconnected")
        val renderer = FakeWorldRenderEngine()
        val snackbarHostState = SnackbarHostState()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                    GamepadActionWheelOverlay(
                        host = host,
                        renderer = renderer,
                        onToggleTool = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val sitStandIndex = ActionWheelCategory.DEFAULT_SLOTS.indexOf(ActionWheelCategory.SIT_STAND)
        composeRule.runOnUiThread { host.worldInput.openActionWheel() }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("gamepad_action_wheel_slice_$sitStandIndex").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertFalse(host.worldInput.actionWheelState.value.isOpen)
        assertNotNull(
            "Disconnected sit/stand wheel slice must surface localized snackbar feedback",
            snackbarHostState.currentSnackbarData?.visuals?.message,
        )
    }

    @Test
    fun chatComposerGestureTriggerFailureShowsSnackbarAndSkipsUsageRecording() {
        val host = createHost("chat_composer_gesture_failure")
        val accountScope = host.activeAccountKey()
        val gesture = ActiveGesture(
            itemId = UUID.randomUUID(),
            assetId = UUID.randomUUID(),
            name = "Salute",
            trigger = "/salute",
            steps = listOf(GestureStep.Chat("o7")),
            loaded = true,
        )
        setSessionFlow(host.session, "_activeGestures", listOf(gesture))

        val snackbarHostState = SnackbarHostState()
        var capturedController: ChatComposerAssistController? = null
        var draftText by mutableStateOf("/salute")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                    val autoReplace = rememberChatAutoReplaceController(
                        host = host,
                        text = draftText,
                        onTextChange = { draftText = it },
                        isLocalChat = true,
                    )
                    capturedController = rememberChatComposerAssistController(
                        host = host,
                        threadKey = ChatDraftKey.Local,
                        autoReplace = autoReplace,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val controller = requireNotNull(capturedController)
        composeRule.runOnUiThread {
            controller.onPlayGestureTrigger(
                GestureTriggerSuggestion(
                    gesture = gesture,
                    trigger = "/salute",
                    displayName = "Salute",
                    isFavorite = false,
                    lastUsedAtMs = 0L,
                ),
            )
        }
        composeRule.waitForIdle()

        val stateAfterFailure = runBlocking { host.gestureSoundboardStore.load(accountScope) }
        assertNull(
            "Failed chat gesture trigger must not record usage in gestureSoundboardStore",
            stateAfterFailure.recentUsedAtMs[gesture.itemId],
        )
        assertNotNull(
            "Failed chat gesture trigger must show localized snackbar feedback",
            snackbarHostState.currentSnackbarData?.visuals?.message,
        )
    }

    @Test
    fun desktopMenuActionReportsDisconnectedNoticeForRebakeAndSitToggle() {
        val host = createHost("desktop_menu_disconnected_feedback")
        assertNotEquals(ConnectionState.CONNECTED, host.session.state.value)
        val feedback = mutableListOf<String>()

        executeDesktopMenuAction(
            action = DesktopMenuAction.ForceAppearanceRebake,
            host = host,
            session = host.session,
            onOpenAppearance = {},
            onSelectDestination = {},
            onToggleFloater = {},
            onActionFeedback = { feedback += it },
        )
        executeDesktopMenuAction(
            action = DesktopMenuAction.ToggleSit,
            host = host,
            session = host.session,
            onOpenAppearance = {},
            onSelectDestination = {},
            onToggleFloater = {},
            onActionFeedback = { feedback += it },
        )

        assertEquals(
            "Both ForceAppearanceRebake and ToggleSit must emit disconnected feedback when offline",
            2,
            feedback.size,
        )
        assertTrue(feedback.all { it.isNotBlank() })
    }

    @Test
    fun quickSoundboardStripDoesNotRecordUsageOnFailureAndRecordsOnlyOnSuccess() {
        val host = createHost("quick_soundboard_failure_and_success")
        val accountScope = host.activeAccountKey()
        val gesture = ActiveGesture(
            itemId = UUID.randomUUID(),
            assetId = UUID.randomUUID(),
            name = "Wave",
            trigger = "/wave",
            steps = listOf(GestureStep.Chat("Hello!")),
            loaded = true,
        )
        runBlocking {
            val _ = host.gestureSoundboardStore.setQuickStripVisible(accountScope, true)
        }
        setSessionFlow(host.session, "_activeGestures", listOf(gesture))

        val snackbarHostState = SnackbarHostState()
        var shouldFail = true

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                    WorldQuickSoundboardStripHost(
                        host = host,
                        playGestureAction = {
                            if (shouldFail) {
                                throw IllegalStateException("Not connected")
                            }
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val chipTag = "world_quick_soundboard_chip_${gesture.itemId}"
        composeRule.onNodeWithTag(chipTag).assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val failedState = runBlocking { host.gestureSoundboardStore.load(accountScope) }
        assertNull(
            "Failed gesture playback must not record usage in gestureSoundboardStore",
            failedState.recentUsedAtMs[gesture.itemId],
        )
        assertNotNull(
            "Failed gesture playback must show localized snackbar feedback",
            snackbarHostState.currentSnackbarData?.visuals?.message,
        )

        snackbarHostState.currentSnackbarData?.dismiss()
        val revisionBeforeSuccess = host.gestureSoundboardStore.revision.value
        shouldFail = false
        composeRule.onNodeWithTag(chipTag).performClick()
        composeRule.waitForIdle()

        val _ = runBlocking {
            withTimeout(2_000L) {
                host.gestureSoundboardStore.revision.first { it > revisionBeforeSuccess }
            }
        }
        val recordedAt = runBlocking { host.gestureSoundboardStore.load(accountScope).recentUsedAtMs[gesture.itemId] }
        assertNotNull(
            "Successful gesture playback must record usage in gestureSoundboardStore",
            recordedAt,
        )
    }
}
