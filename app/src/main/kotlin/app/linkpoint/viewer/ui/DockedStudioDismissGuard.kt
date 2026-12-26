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
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ui.components.LocaleFormatters

/**
 * Registrar provided by the docked viewport host so active creative studios can register
 * a dismiss-guard callback checked before swipe-down, soft-key Close, or Back clears `activeTool`.
 *
 * The guard returns `true` when dismissal may proceed immediately, or `false` when the studio
 * intercepted the dismissal (for example, by presenting a discard confirmation dialog).
 */
internal val LocalDockedToolDismissGuardRegistrar =
    staticCompositionLocalOf<((() -> Boolean) -> () -> Unit)?> { null }

/**
 * Registers [canDismiss] with [LocalDockedToolDismissGuardRegistrar] while this studio is composed
 * and automatically unregisters it on disposal.
 */
@Composable
internal fun RegisterDockedToolDismissGuard(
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
internal fun StudioUnsavedEditsBadge(
    testTag: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = stringResource(R.string.world_studio_unsaved_edits),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.tertiary,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.testTag(testTag),
    )
}

/**
 * Returns `true` when any buffered numeric field in [fields] differs from the committed object
 * transform baseline ([baselinePosition], [baselineScale], [baselineRotationEulerDeg]) or
 * contains an unparseable value.
 */
internal fun hasBufferedBuildTransformEdits(
    fields: BuildStudioTransformFields,
    baselinePosition: Vec3,
    baselineScale: Vec3,
    baselineRotationEulerDeg: Vec3,
    posSizeDecimals: Int,
    rotDecimals: Int,
): Boolean {
    fun axisDiffers(raw: String, baseline: Float, decimals: Int): Boolean {
        val expectedText = LocaleFormatters.formatDecimal(baseline, decimals = decimals)
        if (raw == expectedText) return false
        val parsed = LocaleFormatters.parseDecimalFloat(raw) ?: return true
        val formattedParsed = LocaleFormatters.formatDecimal(parsed, decimals = decimals)
        return formattedParsed != expectedText
    }

    return axisDiffers(fields.px, baselinePosition.x, posSizeDecimals) ||
        axisDiffers(fields.py, baselinePosition.y, posSizeDecimals) ||
        axisDiffers(fields.pz, baselinePosition.z, posSizeDecimals) ||
        axisDiffers(fields.sx, baselineScale.x, posSizeDecimals) ||
        axisDiffers(fields.sy, baselineScale.y, posSizeDecimals) ||
        axisDiffers(fields.sz, baselineScale.z, posSizeDecimals) ||
        axisDiffers(fields.rx, baselineRotationEulerDeg.x, rotDecimals) ||
        axisDiffers(fields.ry, baselineRotationEulerDeg.y, rotDecimals) ||
        axisDiffers(fields.rz, baselineRotationEulerDeg.z, rotDecimals)
}
