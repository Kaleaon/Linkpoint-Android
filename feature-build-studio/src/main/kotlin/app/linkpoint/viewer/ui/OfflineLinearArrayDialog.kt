package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import app.linkpoint.core.scene.PrimAlignSolver
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.sim.PrimforgeProjectCodec
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.viewerStringResource
import java.util.Locale
import app.linkpoint.feature.buildstudio.R as BuildStudioR

private const val MAX_LINEAR_ARRAY_COPIES = 64
private const val MAX_LINEAR_ARRAY_NEW_PARTS = 512
private const val MIN_LINEAR_ARRAY_STEP_METRES = 0.001f

private data class LinearArrayFieldErrors(
    val countError: Boolean = false,
    val xError: Boolean = false,
    val yError: Boolean = false,
    val zError: Boolean = false,
)

internal fun parseLinearArrayMetres(
    raw: String,
    locale: Locale = LocaleFormatters.defaultLocale(),
): Float = LocaleFormatters.parseDecimalFloat(raw, locale) ?: Float.NaN

private fun computeLinearArrayFieldErrors(
    state: OfflineBuildStudioState,
    copies: Int,
    step: Vec3,
): LinearArrayFieldErrors {
    val copiesInRange = copies in 1..MAX_LINEAR_ARRAY_COPIES
    val roots = state.promotedSelectedRoots()
    val exceedsCapacity = if (copiesInRange && roots.isNotEmpty()) {
        val limit = minOf(MAX_LINEAR_ARRAY_NEW_PARTS, PrimforgeProjectCodec.MAX_PRIMS - state.scene.size) / copies
        val totalSourceParts = roots.sumOf { root -> state.scene.linksetMembers(root).size }
        roots.size > limit || totalSourceParts > limit
    } else {
        false
    }
    val xNonFinite = !step.x.isFinite()
    val yNonFinite = !step.y.isFinite()
    val zNonFinite = !step.z.isFinite()
    val allAxesFinite = !xNonFinite && !yNonFinite && !zNonFinite
    val stepTooSmall = allAxesFinite && step.length() < MIN_LINEAR_ARRAY_STEP_METRES

    var xOutOfBounds = false
    var yOutOfBounds = false
    var zOutOfBounds = false
    if (copiesInRange && roots.isNotEmpty()) {
        val scale = copies.toFloat()
        for (root in roots) {
            if (root.parentId != 0L) continue
            if (!xNonFinite) {
                val endX = root.position.x + step.x * scale
                if (endX !in 0f..PrimAlignSolver.DEFAULT_REGION_SIZE_X) xOutOfBounds = true
            }
            if (!yNonFinite) {
                val endY = root.position.y + step.y * scale
                if (endY !in 0f..PrimAlignSolver.DEFAULT_REGION_SIZE_Y) yOutOfBounds = true
            }
            if (!zNonFinite) {
                val endZ = root.position.z + step.z * scale
                if (endZ !in 0f..PrimAlignSolver.DEFAULT_MAX_REGION_Z) zOutOfBounds = true
            }
        }
    }

    return LinearArrayFieldErrors(
        countError = !copiesInRange || exceedsCapacity,
        xError = xNonFinite || stepTooSmall || xOutOfBounds,
        yError = yNonFinite || stepTooSmall || yOutOfBounds,
        zError = zNonFinite || stepTooSmall || zOutOfBounds,
    )
}

@Composable
fun OfflineLinearArrayDialog(state: OfflineBuildStudioState, onDismiss: () -> Unit) {
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
    var count by rememberSaveable { mutableStateOf("3") }
    var x by rememberSaveable { mutableStateOf("1") }
    var y by rememberSaveable { mutableStateOf("0") }
    var z by rememberSaveable { mutableStateOf("0") }
    val copies = count.toIntOrNull() ?: 0
    val step = Vec3(
        parseLinearArrayMetres(x, activeLocale),
        parseLinearArrayMetres(y, activeLocale),
        parseLinearArrayMetres(z, activeLocale),
    )
    val parts = state.arrayPartCount(copies, step)
    val invalidMessage = viewerStringResource("offline_array_invalid", "Check count, region bounds and step (minimum 1 mm). Limit 512 new parts and available project space.")
    val fieldErrors = if (parts == 0) {
        computeLinearArrayFieldErrors(state = state, copies = copies, step = step)
    } else {
        LinearArrayFieldErrors()
    }

    ThemedDialog(
        title = stringResource(BuildStudioR.string.offline_array_title),
        subtitle = stringResource(BuildStudioR.string.offline_array_hint),
        onDismissRequest = onDismiss,
        dismissButton = {
            ThemedButton(onClick = onDismiss, variant = ThemedButtonVariant.OUTLINED) {
                Text(viewerStringResource("action_cancel", "Cancel"))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = { if (state.createLinearArray(copies, step)) onDismiss() },
                enabled = parts > 0,
                modifier = Modifier.testTag("offline_array_apply"),
            ) {
                Text(stringResource(BuildStudioR.string.offline_array_add, parts))
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
            ThemedTextField(
                value = count,
                onValueChange = { count = it },
                label = { Text(viewerStringResource("offline_array_count", "Extra copies (1–64)")) },
                isError = fieldErrors.countError,
                errorMessage = if (fieldErrors.countError) invalidMessage else null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("offline_array_count"),
            )
            ArrayOffset(
                axis = "X",
                value = x,
                isError = fieldErrors.xError,
                errorMessage = if (fieldErrors.xError) invalidMessage else null,
            ) { x = it }
            ArrayOffset(
                axis = "Y",
                value = y,
                isError = fieldErrors.yError,
                errorMessage = if (fieldErrors.yError) invalidMessage else null,
            ) { y = it }
            ArrayOffset(
                axis = "Z",
                value = z,
                isError = fieldErrors.zError,
                errorMessage = if (fieldErrors.zError) invalidMessage else null,
            ) { z = it }
            if (parts == 0) {
                ThemedInlineStatusBanner(
                    message = invalidMessage,
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("offline_array_invalid_banner"),
                )
            }
        }
    }
}

@Composable
private fun ArrayOffset(
    axis: String,
    value: String,
    isError: Boolean,
    errorMessage: String?,
    change: (String) -> Unit,
) {
    // Text keyboards also expose the minus sign on devices with unsigned decimal keyboards.
    ThemedTextField(
        value = value,
        onValueChange = change,
        label = { Text(stringResource(BuildStudioR.string.offline_array_step, axis)) },
        isError = isError,
        errorMessage = errorMessage,
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("offline_array_step_$axis"),
    )
}
