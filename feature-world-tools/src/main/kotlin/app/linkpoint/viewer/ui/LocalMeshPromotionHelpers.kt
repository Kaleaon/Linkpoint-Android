package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import app.linkpoint.core.scene.MeshUploadOptions
import app.linkpoint.viewer.PendingInboundUpload
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.MovableTwoPaneLayout
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

sealed interface LocalMeshPromotionResolution {
    data class Missing(val errorMessage: String) : LocalMeshPromotionResolution

    data class Collada(
        val fileName: String,
        val assetName: String,
        val bytes: ByteArray,
        val options: MeshUploadOptions,
    ) : LocalMeshPromotionResolution

    data class DirectGltfSuccess(
        val fileName: String,
        val assetName: String,
        val options: MeshUploadOptions,
        val inspection: AssetInspection.Mesh,
        val statusNotice: String,
    ) : LocalMeshPromotionResolution

    data class DirectGltfFailure(
        val fileName: String,
        val assetName: String,
        val options: MeshUploadOptions,
        val errorMessage: String,
    ) : LocalMeshPromotionResolution
}

suspend fun resolveLocalMeshPromotion(
    host: ViewerHost,
    ctx: Context,
    pending: PendingInboundUpload.LocalMeshPromotion,
    onStartDirectGltf: () -> Unit,
): LocalMeshPromotionResolution {
    val entry = host.session.localMeshes.get(pending.localMeshId)
    if (entry == null || entry.sourceBytes.isEmpty()) {
        return LocalMeshPromotionResolution.Missing(ctx.getString(ViewerResourceBridge.stringResByName("world_local_mesh_load_failed", "Could not read the selected mesh file.")))
    }
    val pickedName = entry.sourceFileName.ifBlank { "${entry.displayName}.dae" }
    val bytes = entry.sourceBytes
    val assetName = entry.displayName.ifBlank {
        pickedName.substringBeforeLast('.').ifBlank { pickedName }
    }.take(63)
    val promotedOptions = entry.uploadOptions.copy(
        includeSkinWeights = entry.isRigged || entry.uploadOptions.includeSkinWeights,
    )
    if (AssetUploadLogic.isColladaSource(pickedName, bytes)) {
        return LocalMeshPromotionResolution.Collada(
            fileName = pickedName,
            assetName = assetName,
            bytes = bytes,
            options = promotedOptions,
        )
    }
    onStartDirectGltf()
    val result = withContext(Dispatchers.Default) {
        try {
            Result.success(
                AssetUploadLogic.prepareDirectGltfMesh(
                    bytes = bytes,
                    fileName = pickedName,
                    meshUploadOptions = promotedOptions,
                ),
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Exception) {
            Result.failure(err)
        }
    }
    return result.fold(
        onSuccess = { mesh ->
            LocalMeshPromotionResolution.DirectGltfSuccess(
                fileName = pickedName,
                assetName = assetName,
                options = promotedOptions,
                inspection = mesh,
                statusNotice = ctx.resources.getQuantityString(
                    ViewerResourceBridge.pluralResByName("commerce_upload_notice_packaged_mesh", "Packaged Multi-LOD LLMesh (%1\$d high tri, %2\$d hull verts).", "Packaged Multi-LOD LLMesh (%1\$d high tris, %2\$d hull verts)."),
                    mesh.lodPackage.highTriangles,
                    mesh.lodPackage.highTriangles,
                    mesh.lodPackage.physicsHullVertices,
                ),
            )
        },
        onFailure = { err ->
            LocalMeshPromotionResolution.DirectGltfFailure(
                fileName = pickedName,
                assetName = assetName,
                options = promotedOptions,
                errorMessage = err.toUserFacingError(
                    context = ctx,
                    fallbackResId = ViewerResourceBridge.stringResByName("commerce_upload_error_parse_gltf", "Failed to parse glTF 3D model."),
                    logTag = "MeshUploadDialog",
                ),
            )
        },
    )
}

suspend fun resolveLocalTexturePromotionPngBytes(
    host: ViewerHost,
    localTextureId: UUID,
): Pair<app.linkpoint.core.image.LocalTextureEntry, ByteArray>? {
    val entry = host.resolveLocalTextureEntry(localTextureId) ?: return null
    val pngBytes = withContext(Dispatchers.IO) { host.readLocalTexturePngBytes(localTextureId) }
        ?: entry.pngBytes.takeIf { it.isNotEmpty() }
        ?: withContext(Dispatchers.Default) {
            val data = entry.textureData.takeIf { it.levels.isNotEmpty() }
                ?: host.resolveLocalTextureData(localTextureId)
            data?.let(LocalTextureBitmapHelper::encodeTextureDataToPngBytes) ?: ByteArray(0)
        }
    return if (pngBytes.isNotEmpty()) entry to pngBytes else null
}

@Composable
fun UploadStudioResponsivePanes(
    isWide: Boolean,
    sourcePane: @Composable () -> Unit,
    metadataPane: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val unifiedScroll = LocalCompactChromeUnifiedScroll.current
    val sourceScrollState = rememberScrollState()
    val metadataScrollState = rememberScrollState()
    val singleColumnScrollState = rememberScrollState()
    val sectionSpacing = LocalLinkpointLook.current.densityTokens.sectionSpacing
    Box(modifier = modifier) {
        MovableTwoPaneLayout(
            primaryContent = { paneModifier ->
                Box(modifier = paneModifier) {
                    sourcePane()
                }
            },
            secondaryContent = { paneModifier ->
                Box(modifier = paneModifier) {
                    metadataPane()
                }
            },
            layoutKey = isWide,
        ) { movableSourcePane, movableMetadataPane ->
            if (isWide) {
                Row(
                    modifier = (if (unifiedScroll) Modifier.fillMaxWidth() else Modifier.fillMaxSize())
                        .testTag("upload_studio_two_pane_layout"),
                    horizontalArrangement = Arrangement.spacedBy(sectionSpacing),
                ) {
                    movableSourcePane(
                        Modifier
                            .weight(1.15f)
                            .then(if (unifiedScroll) Modifier else Modifier.verticalScroll(sourceScrollState))
                            .shellOverlayBottomPadding(),
                    )
                    movableMetadataPane(
                        Modifier
                            .weight(0.85f)
                            .then(if (unifiedScroll) Modifier else Modifier.verticalScroll(metadataScrollState))
                            .shellOverlayBottomPadding(),
                    )
                }
            } else {
                Column(
                    modifier = (if (unifiedScroll) Modifier.fillMaxWidth() else Modifier.fillMaxSize())
                        .then(if (unifiedScroll) Modifier else Modifier.verticalScroll(singleColumnScrollState))
                        .shellOverlayBottomPadding()
                        .testTag("upload_studio_single_column_layout"),
                    verticalArrangement = Arrangement.spacedBy(sectionSpacing),
                ) {
                    movableSourcePane(Modifier.fillMaxWidth())
                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                    movableMetadataPane(Modifier.fillMaxWidth())
                }
            }
        }
    }
}
