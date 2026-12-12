package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R

/**
 * Standard modal confirmation dialog for irreversible server, session, credential,
 * or cache-root destructive actions. Both action buttons meet the 48dp touch height guardrail.
 */
@Composable
fun ConfirmDestructiveDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismissLabel: String = stringResource(R.string.settings_cache_settings_cancel),
    confirmTestTag: String = "confirm_destructive_confirm",
    dismissTestTag: String = "confirm_destructive_dismiss",
) {
    val cs = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = cs.error,
                        contentColor = cs.onError,
                    ),
                modifier =
                    Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag(confirmTestTag),
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier =
                    Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag(dismissTestTag),
            ) {
                Text(dismissLabel)
            }
        },
    )
}
