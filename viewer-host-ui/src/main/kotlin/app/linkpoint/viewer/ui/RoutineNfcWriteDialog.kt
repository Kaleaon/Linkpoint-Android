package app.linkpoint.viewer.ui

import android.nfc.NfcAdapter
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.viewer.NfcPairingHelper
import app.linkpoint.viewer.NfcWriteResult
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedAlertDialog
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun RoutineNfcWriteDialog(
    routine: QuickRoutine,
    statusMessage: String?,
    statusIsError: Boolean,
    onWriteFeedback: (message: String, isError: Boolean, dismiss: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val targetUri = remember(routine.id) { PairingPayloadCodec.encodeRoutineTrigger(routine.id).orEmpty() }
    var nfcEnabled by remember(context) {
        val adapter = runCatching { NfcAdapter.getDefaultAdapter(context) }.getOrNull()
        val enabled = adapter == null || runCatching { adapter.isEnabled }.getOrDefault(false)
        mutableStateOf(enabled)
    }

    DisposableEffect(routine.id, targetUri, context, activity, lifecycleOwner) {
        val adapter = runCatching { NfcAdapter.getDefaultAdapter(context) }.getOrNull()
        if (activity == null || adapter == null || targetUri.isEmpty()) {
            return@DisposableEffect onDispose {}
        }

        var readerModeEnabled = false

        fun isAdapterEnabled(): Boolean = runCatching { adapter.isEnabled }.getOrDefault(false)

        fun enableReaderMode() {
            if (readerModeEnabled || !isAdapterEnabled()) return
            val enabled = runCatching {
                adapter.enableReaderMode(
                    activity,
                    { tag ->
                        val result = NfcPairingHelper.writeUriToTag(tag, targetUri)
                        activity.runOnUiThread {
                            when (result) {
                                NfcWriteResult.Success -> onWriteFeedback(
                                    context.getString(ViewerResourceBridge.stringResByName("qr_nfc_write_success", "Written to NFC tag.")),
                                    false,
                                    true,
                                )

                                NfcWriteResult.InvalidPayload -> onWriteFeedback(
                                    context.getString(ViewerResourceBridge.stringResByName("qr_nfc_error_invalid_payload", "This pairing payload cannot be written to an NFC tag.")),
                                    true,
                                    false,
                                )

                                NfcWriteResult.TagNotWritable -> onWriteFeedback(
                                    context.getString(ViewerResourceBridge.stringResByName("qr_nfc_error_not_writable", "This NFC tag is read-only or not NDEF-compatible.")),
                                    true,
                                    false,
                                )

                                is NfcWriteResult.TagTooSmall -> onWriteFeedback(
                                    context.resources.getQuantityString(
                                        ViewerResourceBridge.pluralResByName("qr_nfc_error_too_small", "NFC tag is too small (%1\$d byte needed, %2\$d available).", "NFC tag is too small (%1\$d bytes needed, %2\$d available)."),
                                        result.requiredBytes,
                                        result.requiredBytes,
                                        result.maxBytes,
                                    ),
                                    true,
                                    false,
                                )

                                is NfcWriteResult.IoError -> onWriteFeedback(
                                    context.getString(
                                        ViewerResourceBridge.stringResByName("qr_nfc_error_failed", "Could not write NFC tag: %1\$s"),
                                        context.getString(
                                            ViewerResourceBridge.stringResByName(
                                                "core_error_generic",
                                                "Something went wrong. Please try again.",
                                            ),
                                        ),
                                    ),
                                    true,
                                    false,
                                )
                            }
                        }
                    },
                    NfcPairingHelper.READER_MODE_FLAGS,
                    null,
                )
            }.isSuccess
            if (enabled) {
                readerModeEnabled = true
            }
        }

        fun disableReaderMode() {
            if (!readerModeEnabled) return
            readerModeEnabled = false
            val _ = runCatching { adapter.disableReaderMode(activity) }
        }

        fun refreshAndSyncReaderMode(lifecycle: Lifecycle) {
            val currentlyEnabled = isAdapterEnabled()
            nfcEnabled = currentlyEnabled
            if (currentlyEnabled && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                enableReaderMode()
            } else {
                disableReaderMode()
            }
        }

        val lifecycle = lifecycleOwner.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> refreshAndSyncReaderMode(lifecycle)
                Lifecycle.Event.ON_PAUSE -> disableReaderMode()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        refreshAndSyncReaderMode(lifecycle)

        onDispose {
            lifecycle.removeObserver(observer)
            disableReaderMode()
        }
    }

    ThemedAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(ViewerResourceBridge.stringResByName("automation_nfc_write_dialog_title", "Write NFC Routine Tag"))) },
        text = {
            val contentCs = MaterialTheme.colorScheme
            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                Text(
                    text = stringResource(
                        UiComponentsR.string.automation_nfc_write_dialog_summary,
                        routine.localizedName(),
                        targetUri,
                    ),
                )
                Text(
                    text = stringResource(
                        if (nfcEnabled) {
                            ViewerResourceBridge.stringResByName("qr_nfc_waiting_body", "Hold a writable NFC tag near the back of your device.")
                        } else {
                            ViewerResourceBridge.stringResByName("qr_nfc_error_disabled", "NFC is turned off. Enable NFC in device settings.")
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (nfcEnabled) contentCs.primary else contentCs.error,
                )
                statusMessage?.let { status ->
                    Text(
                        text = status,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (statusIsError) contentCs.error else contentCs.primary,
                    )
                }
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("automation_cancel_button", "Cancel")))
            }
        },
    )
}
