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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedTextField

private fun String.metres(): Float = trim().replace(',', '.').toFloatOrNull() ?: Float.NaN

@Composable
internal fun OfflineLinearArrayDialog(state: OfflineBuildStudioState, onDismiss: () -> Unit) {
    var count by rememberSaveable { mutableStateOf("3") }
    var x by rememberSaveable { mutableStateOf("1") }
    var y by rememberSaveable { mutableStateOf("0") }
    var z by rememberSaveable { mutableStateOf("0") }
    val copies = count.toIntOrNull() ?: 0
    val step = Vec3(x.metres(), y.metres(), z.metres())
    val parts = state.arrayPartCount(copies, step)

    ThemedDialog(
        title = stringResource(R.string.offline_array_title),
        subtitle = stringResource(R.string.offline_array_hint),
        onDismissRequest = onDismiss,
        dismissButton = {
            ThemedButton(onClick = onDismiss, variant = ThemedButtonVariant.OUTLINED) {
                Text(stringResource(R.string.action_cancel))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = { if (state.createLinearArray(copies, step)) onDismiss() },
                enabled = parts > 0,
                modifier = Modifier.testTag("offline_array_apply"),
            ) {
                Text(stringResource(R.string.offline_array_add, parts))
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
            ThemedTextField(
                value = count,
                onValueChange = { count = it },
                label = { Text(stringResource(R.string.offline_array_count)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("offline_array_count"),
            )
            ArrayOffset("X", x) { x = it }
            ArrayOffset("Y", y) { y = it }
            ArrayOffset("Z", z) { z = it }
            if (parts == 0) Text(stringResource(R.string.offline_array_invalid))
        }
    }
}

@Composable
private fun ArrayOffset(axis: String, value: String, change: (String) -> Unit) {
    // Text keyboards also expose the minus sign on devices with unsigned decimal keyboards.
    ThemedTextField(
        value = value,
        onValueChange = change,
        label = { Text(stringResource(R.string.offline_array_step, axis)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("offline_array_step_$axis"),
    )
}
