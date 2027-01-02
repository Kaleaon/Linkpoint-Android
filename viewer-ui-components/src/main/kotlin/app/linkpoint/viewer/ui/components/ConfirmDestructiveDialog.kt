package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Standard modal confirmation dialog for irreversible server, session, credential,
 * or cache-root destructive actions. Renders through [ThemedDialog] and [ThemedButton]
 * so both chrome and buttons adapt natively to all 21 layout packs with >= 48dp touch height.
 */
@Composable
fun ConfirmDestructiveDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismissLabel: String = viewerStringResource("settings_cache_settings_cancel", "Cancel"),
    confirmTestTag: String = "confirm_destructive_confirm",
    dismissTestTag: String = "confirm_destructive_dismiss",
) {
    val buttonMinWidth = if (currentEffectiveFontScale() >= AdaptiveActionBarDefaults.COMPACT_FONT_SCALE_THRESHOLD) {
        140.dp
    } else {
        120.dp
    }
    ThemedDialog(
        title = title,
        onDismissRequest = onDismiss,
        equalWidthButtons = true,
        softKeyLeft = app.linkpoint.viewer.ui.SoftKeyAction(
            label = confirmLabel,
            onInvoke = onConfirm,
        ),
        softKeyRight = app.linkpoint.viewer.ui.SoftKeyAction(
            label = dismissLabel,
            allowDuringTextInput = true,
            onInvoke = onDismiss,
        ),
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minWidth = buttonMinWidth, minHeight = 48.dp)
                    .testTag(dismissTestTag),
            ) {
                Text(dismissLabel)
            }
        },
        confirmButton = {
            val contentCs = MaterialTheme.colorScheme
            val contentLook = LocalLinkpointLook.current
            val destructiveContent = ColorContrast.bestOnColor(
                container = contentCs.error,
                preferred = contentCs.onError,
                alternate = contentCs.onSurface,
                minRatio = contentLook.textFloor,
            )
            ThemedButton(
                onClick = onConfirm,
                variant = ThemedButtonVariant.PRIMARY,
                colors = ButtonDefaults.buttonColors(
                    containerColor = contentCs.error,
                    contentColor = destructiveContent,
                ),
                modifier = Modifier
                    .defaultMinSize(minWidth = buttonMinWidth, minHeight = 48.dp)
                    .testTag(confirmTestTag),
            ) {
                Text(confirmLabel)
            }
        },
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/**
 * Standard unsaved-draft discard confirmation dialog shared across guarded forms.
 * Delegates to [ConfirmDestructiveDialog] so all guarded forms share consistent
 * Keep Editing / Discard Changes copy, >= 48dp touch targets, and TalkBack pane semantics.
 */
@Composable
fun ConfirmDiscardChangesDialog(
    onDiscard: () -> Unit,
    onKeepEditing: () -> Unit,
    title: String = stringResource(UiComponentsR.string.form_discard_changes_title),
    message: String = stringResource(UiComponentsR.string.form_discard_changes_body),
    discardLabel: String = stringResource(UiComponentsR.string.form_discard_changes_confirm),
    keepEditingLabel: String = stringResource(UiComponentsR.string.form_discard_changes_keep_editing),
    discardTestTag: String = "form_discard_confirm",
    keepEditingTestTag: String = "form_discard_keep_editing",
) {
    ConfirmDestructiveDialog(
        title = title,
        message = message,
        confirmLabel = discardLabel,
        dismissLabel = keepEditingLabel,
        onConfirm = onDiscard,
        onDismiss = onKeepEditing,
        confirmTestTag = discardTestTag,
        dismissTestTag = keepEditingTestTag,
    )
}
