package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.SkeletonDetail
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner

@Composable
fun UriInspectorLoadingDialog(
    title: String,
    loadingMessage: String,
    onDismiss: () -> Unit,
    dialogTestTag: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    ThemedDialog(
        title = title,
        subtitle = loadingMessage,
        accentColor = cs.primary,
        onDismissRequest = onDismiss,
        modifier = modifier.testTag(dialogTestTag),
    ) {
        SkeletonDetail(
            contentDescription = loadingMessage,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
fun UriInspectorErrorDialog(
    title: String,
    message: String,
    fallbackMessage: String,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
    dialogTestTag: String,
    retryTestTag: String,
    closeTestTag: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    ThemedDialog(
        title = title,
        subtitle = null,
        accentColor = cs.error,
        onDismissRequest = onDismiss,
        modifier = modifier.testTag(dialogTestTag),
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag(closeTestTag),
            ) {
                Text(text = stringResource(ViewerResourceBridge.stringResByName("uri_dialog_close", "Close")))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = onRetry,
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag(retryTestTag),
            ) {
                Text(text = stringResource(ViewerResourceBridge.stringResByName("action_retry", "Retry")))
            }
        },
    ) {
        ThemedInlineStatusBanner(
            message = message.ifBlank { fallbackMessage },
            tone = StatusBadgeTone.ERROR,
            textStyle = MaterialTheme.typography.bodyMedium,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UriInspectorLoadingSheet(
    title: String,
    loadingMessage: String,
    onDismiss: () -> Unit,
    sheetTestTag: String,
    modifier: Modifier = Modifier,
) {
    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = title,
        subtitle = loadingMessage,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        modifier = modifier.testTag(sheetTestTag),
    ) {
        SkeletonDetail(
            contentDescription = loadingMessage,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UriInspectorErrorSheet(
    title: String,
    message: String,
    fallbackMessage: String,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
    sheetTestTag: String,
    retryTestTag: String,
    closeTestTag: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val listSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = title,
        subtitle = null,
        accentColor = cs.error,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        modifier = modifier.testTag(sheetTestTag),
        footer = {
            ThemedFlowActionRow(
                horizontalSpacing = listSpacing,
                verticalSpacing = listSpacing,
            ) {
                ThemedButton(
                    onClick = onDismiss,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag(closeTestTag),
                ) {
                    Text(text = stringResource(ViewerResourceBridge.stringResByName("uri_dialog_close", "Close")))
                }
                ThemedButton(
                    onClick = onRetry,
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag(retryTestTag),
                ) {
                    Text(text = stringResource(ViewerResourceBridge.stringResByName("action_retry", "Retry")))
                }
            }
        },
    ) {
        ThemedInlineStatusBanner(
            message = message.ifBlank { fallbackMessage },
            tone = StatusBadgeTone.ERROR,
            textStyle = MaterialTheme.typography.bodyMedium,
        )
    }
}
