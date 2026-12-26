package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import kotlinx.coroutines.launch

internal data class DesktopTaskbarQuickChatBindings(
    val chatDraft: String,
    val onChatDraftChange: (String) -> Unit,
    val statusAnnouncement: String,
    val errorAnnouncement: String,
    val submitNearbyChat: () -> Unit,
)

@Composable
internal fun rememberDesktopTaskbarQuickChatBindings(
    onSendNearbyChat: (String) -> SlashCommandDispatchResult,
): DesktopTaskbarQuickChatBindings {
    var chatDraft by rememberSaveable { mutableStateOf("") }
    var slashStatusAnnouncement by rememberSaveable { mutableStateOf("") }
    var slashErrorAnnouncement by rememberSaveable { mutableStateOf("") }
    val snackbarHostState = LocalSnackbarHostState.current
    val feedbackScope = rememberCoroutineScope()

    val submitNearbyChat: () -> Unit = {
        val trimmed = chatDraft.trim()
        if (trimmed.isNotEmpty()) {
            when (val result = onSendNearbyChat(trimmed)) {
                SlashCommandDispatchResult.Ignored -> Unit

                SlashCommandDispatchResult.ChatSent -> {
                    slashErrorAnnouncement = ""
                    if (result.clearInput) {
                        chatDraft = ""
                    }
                }

                is SlashCommandDispatchResult.Status -> {
                    slashErrorAnnouncement = ""
                    slashStatusAnnouncement = result.message
                    if (result.clearInput) {
                        chatDraft = ""
                    }
                    if (snackbarHostState != null) {
                        feedbackScope.launch {
                            snackbarHostState.currentSnackbarData?.dismiss()
                            val _ = snackbarHostState.showSnackbar(result.message)
                        }
                    }
                }

                is SlashCommandDispatchResult.Error -> {
                    slashStatusAnnouncement = ""
                    slashErrorAnnouncement = result.message
                    if (result.clearInput) {
                        chatDraft = ""
                    }
                    if (snackbarHostState != null) {
                        feedbackScope.launch {
                            snackbarHostState.currentSnackbarData?.dismiss()
                            val _ = snackbarHostState.showSnackbar(result.message)
                        }
                    }
                }
            }
        }
    }

    return DesktopTaskbarQuickChatBindings(
        chatDraft = chatDraft,
        onChatDraftChange = { chatDraft = it },
        statusAnnouncement = slashStatusAnnouncement,
        errorAnnouncement = slashErrorAnnouncement,
        submitNearbyChat = submitNearbyChat,
    )
}

@Composable
internal fun DesktopTaskbarChatLiveRegions(
    statusAnnouncement: String,
    errorAnnouncement: String,
) {
    if (statusAnnouncement.isNotBlank()) {
        Box(
            modifier = Modifier
                .size(1.dp)
                .linkpointPoliteStatus(statusAnnouncement)
                .testTag("desktop_taskbar_chat_status"),
        )
    }
    if (errorAnnouncement.isNotBlank()) {
        Box(
            modifier = Modifier
                .size(1.dp)
                .linkpointAssertiveAlert(errorAnnouncement)
                .testTag("desktop_taskbar_chat_error"),
        )
    }
}
