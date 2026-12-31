package app.linkpoint.viewer.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Registrar provided by the docked viewport host so active creative studios can register
 * a dismiss-guard callback checked before swipe-down, soft-key Close, or Back clears `activeTool`.
 *
 * The guard returns `true` when dismissal may proceed immediately, or `false` when the studio
 * intercepted the dismissal (for example, by presenting a discard confirmation dialog).
 */
val LocalDockedToolDismissGuardRegistrar =
    staticCompositionLocalOf<((() -> Boolean) -> () -> Unit)?> { null }

/**
 * Registers [canDismiss] with [LocalDockedToolDismissGuardRegistrar] while this studio is composed
 * and automatically unregisters it on disposal.
 */
@Composable
fun RegisterDockedToolDismissGuard(
    canDismiss: () -> Boolean,
) {
    val registrar = LocalDockedToolDismissGuardRegistrar.current
    val currentCanDismiss by rememberUpdatedState(canDismiss)
    DisposableEffect(registrar) {
        if (registrar == null) {
            onDispose {}
        } else {
            val guard: () -> Boolean = { currentCanDismiss() }
            val unregister = registrar(guard)
            onDispose { unregister() }
        }
    }
}

/**
 * Theme-token-styled header status badge shown in docked creative studios when local edits differ
 * from the committed baseline, matching `lsl_unsaved_indicator` in `LslScriptEditorDialog`.
 */
@Composable
fun StudioUnsavedEditsBadge(
    testTag: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = stringResource(UiComponentsR.string.world_studio_unsaved_edits),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.tertiary,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.testTag(testTag),
    )
}
