package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import kotlinx.coroutines.launch

/**
 * State holder for the desktop taskbar quick-chat input, preserving drafts when dispatch returns
 * [SlashCommandDispatchResult.clearInput] == `false` and surfacing status/error feedback.
 */
@Stable
class DesktopTaskbarChatController(
    initialDraft: String,
    private val onDraftChanged: (String) -> Unit,
    private val onDispatch: (String) -> SlashCommandDispatchResult,
    private val validateError: (String) -> String?,
    private val onSurfaceFeedback: (String) -> Unit,
    private val isConnected: () -> Boolean = { true },
    private val offlineMessage: String? = null,
) {
    var draft: String by mutableStateOf(initialDraft)
        private set

    var statusAnnouncement: String by mutableStateOf("")
        private set

    var errorAnnouncement: String by mutableStateOf("")
        private set

    fun syncSavedDraft(saved: String) {
        if (draft != saved) {
            draft = saved
        }
    }

    fun updateDraft(next: String) {
        draft = next
        onDraftChanged(next)
        if (errorAnnouncement.isNotEmpty()) {
            errorAnnouncement = ""
        }
    }

    fun submit() {
        val trimmed = draft.trim()
        if (trimmed.isEmpty()) return
        val result = onDispatch(trimmed)
        when (result) {
            SlashCommandDispatchResult.Ignored -> {
                if (!isConnected()) {
                    val message = offlineMessage?.takeIf { it.isNotBlank() }
                    if (message != null) {
                        errorAnnouncement = message
                        onSurfaceFeedback(message)
                    }
                } else {
                    val validationError = validateError(trimmed)
                    if (validationError != null) {
                        errorAnnouncement = validationError
                        onSurfaceFeedback(validationError)
                    }
                }
            }

            SlashCommandDispatchResult.ChatSent -> {
                errorAnnouncement = ""
            }

            is SlashCommandDispatchResult.Status -> {
                errorAnnouncement = ""
                statusAnnouncement = result.message
                onSurfaceFeedback(result.message)
            }

            is SlashCommandDispatchResult.Error -> {
                errorAnnouncement = result.message
                onSurfaceFeedback(result.message)
            }
        }
        if (result.clearInput) {
            draft = ""
            onDraftChanged("")
        }
    }
}

@Composable
fun rememberDesktopTaskbarChatController(
    state: ShellChromeState,
): DesktopTaskbarChatController {
    val context = LocalContext.current
    val snackbarHostState = LocalSnackbarHostState.current
    val coroutineScope = rememberCoroutineScope()
    var savedDraft by rememberSaveable { mutableStateOf("") }
    val desktop = state.desktopChrome
    val host = state.host
    val isConnectedState = rememberUpdatedState(desktop.isConnected)
    val offlineMessage = context.getString(ViewerResourceBridge.stringResByName("quick_reply_error_offline", "Offline — reconnect to send."))

    val controller = remember(desktop.onSendNearbyChat, host, context, snackbarHostState, coroutineScope, offlineMessage) {
        DesktopTaskbarChatController(
            initialDraft = savedDraft,
            onDraftChanged = { savedDraft = it },
            onDispatch = desktop.onSendNearbyChat,
            validateError = { raw ->
                validateSlashCommandError(
                    raw = raw,
                    range = LocalChatRange.SAY,
                    commandLineEnabled = host.chatBarCommandLineEnabled.value,
                    context = context,
                )
            },
            onSurfaceFeedback = { message ->
                if (snackbarHostState != null) {
                    coroutineScope.launch {
                        snackbarHostState.currentSnackbarData?.dismiss()
                        val _ = snackbarHostState.showSnackbar(message)
                    }
                }
            },
            isConnected = { isConnectedState.value },
            offlineMessage = offlineMessage,
        )
    }
    controller.syncSavedDraft(savedDraft)
    return controller
}

@Composable
fun DesktopTaskbarChatAnnouncements(
    controller: DesktopTaskbarChatController,
) {
    if (controller.statusAnnouncement.isNotBlank()) {
        Box(
            modifier = Modifier
                .size(1.dp)
                .linkpointPoliteStatus(controller.statusAnnouncement)
                .testTag("desktop_taskbar_chat_status"),
        )
    }
    if (controller.errorAnnouncement.isNotBlank()) {
        Box(
            modifier = Modifier
                .size(1.dp)
                .linkpointAssertiveAlert(controller.errorAnnouncement)
                .testTag("desktop_taskbar_chat_error"),
        )
    }
}
