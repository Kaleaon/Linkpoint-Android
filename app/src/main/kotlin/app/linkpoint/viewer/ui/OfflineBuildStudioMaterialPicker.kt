package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import app.linkpoint.core.image.LocalTextureStore
import java.util.UUID

internal data class OfflineAssetPickerRequest(
    val assetType: Int,
    val title: String,
    val onPicked: (UUID, String) -> Unit,
)

internal fun isOfflineAssetPickerSupported(assetType: Int): Boolean = assetType == InventoryActionLogic.ASSET_TEXTURE

@Composable
internal fun OfflineAssetPickerSheetHost(
    request: OfflineAssetPickerRequest?,
    textureStore: LocalTextureStore,
    unsupportedAssetTypeMessage: String,
    dependencies: LocalTexturePickerDependencies,
    onSceneVersionChanged: () -> Unit,
    onError: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    request?.let { pickerReq ->
        if (isOfflineAssetPickerSupported(pickerReq.assetType)) {
            LocalTexturePickerSheet(
                textureStore = textureStore,
                onApplyLocalTexture = { entry ->
                    pickerReq.onPicked(entry.id, entry.displayName)
                    onSceneVersionChanged()
                    true
                },
                onPromoteToUpload = null,
                onDismiss = onDismiss,
                dependencies = dependencies,
            )
        } else {
            LaunchedEffect(pickerReq) {
                onDismiss()
                onError(unsupportedAssetTypeMessage)
            }
        }
    }
}
