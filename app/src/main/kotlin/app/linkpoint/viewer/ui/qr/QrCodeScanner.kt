package app.linkpoint.viewer.ui.qr

import app.linkpoint.viewer.uicomponents.R as UiComponentsR
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.tools.PairingPayload
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.safeLaunch
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.launch

/**
 * Remembers a zero-permission QR scanner launcher backed by Google Play Services Code Scanner
 * (`GmsBarcodeScanner`), with an automatic non-GMS fallback dialog that launches Android Photo
 * Picker and decodes the chosen QR image locally with `zxing:core`.
 *
 * Returns a lambda that starts a scan when invoked.
 */
@Composable
fun rememberQrScannerLauncher(
    onPayloadScanned: (PairingPayload) -> Unit,
    onScanError: (String) -> Unit,
    gmsAvailabilityChecker: GmsAvailabilityChecker = GmsAvailabilityChecker.Default,
): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showPhotoPickerFallback by remember { mutableStateOf(false) }

    val unrecognizedError = stringResource(UiComponentsR.string.qr_scan_error_unrecognized)
    val noQrInImageError = stringResource(UiComponentsR.string.qr_scan_error_no_qr_in_image)
    val nonLanError = stringResource(UiComponentsR.string.qr_scan_error_non_lan)
    val photoPickerUnavailableError = stringResource(UiComponentsR.string.picker_photo_unavailable)

    fun handleRawQrText(rawText: String) {
        val parsed = PairingPayloadCodec.parse(rawText)
        if (parsed != null) {
            onPayloadScanned(parsed)
        } else if (rawText.trim().startsWith("linkpoint://pair/local-region", ignoreCase = true)) {
            onScanError(nonLanError)
        } else {
            onScanError(unrecognizedError)
        }
    }

    val photoPickerLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.PickVisualMedia(),
        ) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            scope.launch {
                val decoded = QrCodeCodec.decodeQrFromUri(context, uri)
                if (decoded.isNullOrBlank()) {
                    onScanError(noQrInImageError)
                } else {
                    handleRawQrText(decoded)
                }
            }
        }

    if (showPhotoPickerFallback) {
        QrPhotoPickerFallbackDialog(
            onDismiss = { showPhotoPickerFallback = false },
            onChooseImage = {
                showPhotoPickerFallback = false
                val _ = photoPickerLauncher.safeLaunch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                ) {
                    onScanError(photoPickerUnavailableError)
                }
            },
        )
    }

    return remember(context, gmsAvailabilityChecker, onPayloadScanned, onScanError) {
        {
            if (!gmsAvailabilityChecker.isPlayServicesAvailable(context)) {
                showPhotoPickerFallback = true
            } else {
                val options =
                    GmsBarcodeScannerOptions.Builder()
                        .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                        .enableAutoZoom()
                        .build()
                val scanner = GmsBarcodeScanning.getClient(context, options)
                val task = scanner.startScan()
                val _ =
                    task.addOnSuccessListener { barcode ->
                        val rawValue = barcode.rawValue?.trim()
                        if (rawValue.isNullOrEmpty()) {
                            onScanError(unrecognizedError)
                        } else {
                            handleRawQrText(rawValue)
                        }
                    }
                val _ =
                    task.addOnFailureListener {
                        // Gracefully fall back to Photo Picker if GMS scanner module is unavailable.
                        showPhotoPickerFallback = true
                    }
            }
        }
    }
}

@Composable
fun QrPhotoPickerFallbackDialog(
    onDismiss: () -> Unit,
    onChooseImage: () -> Unit,
) {
    ThemedDialog(
        title = stringResource(UiComponentsR.string.qr_fallback_dialog_title),
        onDismissRequest = onDismiss,
        confirmButton = {
            ThemedButton(
                onClick = onChooseImage,
                modifier =
                Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("qr_fallback_choose_image_button"),
            ) {
                Text(stringResource(UiComponentsR.string.qr_fallback_choose_image))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier =
                Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("qr_fallback_cancel_button"),
            ) {
                Text(stringResource(UiComponentsR.string.shell_login_cancel))
            }
        },
    ) {
        Text(
            text = stringResource(UiComponentsR.string.qr_fallback_dialog_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("qr_fallback_dialog_body"),
        )
    }
}
