package app.linkpoint.viewer.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ChatConversationKey
import app.linkpoint.viewer.ChatNavigationStateStore

@Composable
fun rememberPersistedTranscriptSearchState(
    store: ChatNavigationStateStore,
    conversationKey: ChatConversationKey,
): TranscriptSearchState {
    val resetEpoch by store.resetEpoch.collectAsStateWithLifecycle()
    val navState by store.state.collectAsStateWithLifecycle()
    val state = remember(store, conversationKey, resetEpoch) {
        val persisted = store.transcriptSearchFor(conversationKey)
        TranscriptSearchState(
            initialOpen = persisted.isOpen,
            initialQuery = persisted.query,
            initialActiveMatchIndex = persisted.activeMatchIndex,
            onStateChanged = { isOpen, query, activeMatchIndex ->
                store.setTranscriptSearch(
                    key = conversationKey,
                    isOpen = isOpen,
                    query = query,
                    activeMatchIndex = activeMatchIndex,
                    expectedResetEpoch = resetEpoch,
                )
            },
        )
    }
    val persistedOpen = navState.transcriptSearchStates[conversationKey]?.isOpen ?: false
    LaunchedEffect(state, persistedOpen) {
        if (persistedOpen && !state.isOpen) {
            state.open()
        } else if (!persistedOpen && state.isOpen) {
            state.close()
        }
    }
    return state
}
