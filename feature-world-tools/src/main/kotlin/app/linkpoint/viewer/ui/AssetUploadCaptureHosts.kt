package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * On-Device PBR Scanner & zero-L$ local face preview card hosted inside Build Studio's PBR tab.
 */
@Composable
fun BuildStudioPbrScannerCard(
    host: ViewerHost,
    liveObject: SimObject,
    faceIdx: Int,
    inspectionFaceIdx: Int,
    onStatus: (String, Boolean) -> Unit,
    onSceneVersionRefresh: () -> Unit,
    onClose: () -> Unit,
) {
    val session = host.session
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val pbrContext = LocalContext.current
    val localPbrMaterials by session.localTextures.activePbrMaterials.collectAsStateWithLifecycle()
    val localPbrBindings by session.localTextures.activePbrBindings.collectAsStateWithLifecycle()
    var showPbrScannerDialog by remember { mutableStateOf(false) }
    val pbrCameraPermissionRequester = rememberCameraPermissionRequester(
        host = host,
        reason = CameraPermissionReason.TEXTURE_CAPTURE,
        onGranted = { showPbrScannerDialog = true },
        onDenied = {
            onStatus(pbrContext.getString(ViewerResourceBridge.stringResByName("upload_camera_permission_denied", "Camera permission is required to capture a texture photo. You can still use Photo Picker or Files without camera permission.")), true)
        },
    )
    val activeLocalPbrBinding =
        remember(localPbrBindings, liveObject.localId, faceIdx, inspectionFaceIdx) {
            localPbrBindings.firstOrNull { binding ->
                binding.localId == liveObject.localId &&
                    (binding.faceIndex == faceIdx || binding.faceIndex == inspectionFaceIdx)
            }
        }
    val activeLocalPbrEntry =
        remember(localPbrMaterials, activeLocalPbrBinding) {
            activeLocalPbrBinding?.let { binding ->
                localPbrMaterials.firstOrNull { it.id == binding.localMaterialId }
            }
        }

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().testTag("build_pbr_local_scanner_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth().padding(LocalLinkpointLook.current.densityTokens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedSectionTitle(
                title = stringResource(FeatureWorldToolsR.string.world_build_studio_pbr_local_section_title),
            )
            if (activeLocalPbrEntry != null) {
                ThemedInlineStatusBanner(
                    message = stringResource(FeatureWorldToolsR.string.world_build_studio_pbr_local_badge),
                    tone = StatusBadgeTone.NEUTRAL,
                    icon = null,
                    textStyle = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.testTag("build_pbr_local_banner"),
                    bottomAction = {
                        Text(
                            text = activeLocalPbrEntry.displayName,
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
            }
            ThemedFlowActionRow(
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                verticalSpacing = 6.dp,
            ) {
                ThemedButton(
                    onClick = {
                        if (!hasCameraHardware(pbrContext)) {
                            onStatus(pbrContext.getString(ViewerResourceBridge.stringResByName("upload_camera_unavailable", "Camera preview unavailable on this device.")), true)
                        } else {
                            pbrCameraPermissionRequester.request()
                        }
                    },
                    variant = ThemedButtonVariant.TONAL,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_pbr_scan_btn"),
                ) {
                    Icon(LinkpointIcons.Media.CameraSnapshot, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                    Text(stringResource(FeatureWorldToolsR.string.world_build_studio_pbr_local_scan_btn))
                }
                val previewCandidate = activeLocalPbrEntry ?: localPbrMaterials.lastOrNull()
                if (previewCandidate != null) {
                    ThemedButton(
                        onClick = {
                            val applied = session.applyLocalPbrMaterialOverride(
                                localId = liveObject.localId,
                                faceIdx = faceIdx,
                                localMaterialId = previewCandidate.id,
                            )
                            if (applied) {
                                onSceneVersionRefresh()
                                onStatus(
                                    pbrContext.getString(
                                        FeatureWorldToolsR.string.world_build_studio_pbr_local_applied_status,
                                        previewCandidate.displayName,
                                    ),
                                    false,
                                )
                            } else {
                                onStatus(pbrContext.getString(FeatureWorldToolsR.string.world_build_studio_pbr_local_apply_failed), true)
                            }
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_pbr_local_preview_btn"),
                    ) {
                        Icon(LinkpointIcons.Action.VisibilityOn, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(stringResource(FeatureWorldToolsR.string.world_build_studio_pbr_local_preview_btn))
                    }
                    if (activeLocalPbrEntry != null) {
                        ThemedButton(
                            onClick = {
                                session.clearLocalPbrMaterialOverride(liveObject.localId, faceIdx)
                                onSceneVersionRefresh()
                                onStatus(
                                    pbrContext.getString(FeatureWorldToolsR.string.world_build_studio_pbr_local_reverted_status),
                                    false,
                                )
                            },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_pbr_local_revert"),
                        ) {
                            Icon(LinkpointIcons.Action.ResetUndo, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                            Text(stringResource(FeatureWorldToolsR.string.world_build_studio_pbr_local_revert_btn))
                        }
                    }
                    ThemedButton(
                        onClick = {
                            host.promoteLocalPbrMaterialToUpload(previewCandidate.id)
                            onClose()
                        },
                        variant = ThemedButtonVariant.PRIMARY,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_pbr_local_upload_pack"),
                    ) {
                        Icon(LinkpointIcons.System.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(stringResource(FeatureWorldToolsR.string.world_build_studio_pbr_local_upload_pack_btn))
                    }
                }
            }
        }
    }

    if (showPbrScannerDialog) {
        FeatureWorldToolsHostBridge.modals.CameraTextureCaptureDialog(
            mode = CameraCaptureMode.PBR_MATERIAL,
            maxDimension = session.localTextures.maxDimension,
            memoryTrimEvents = host.creativeToolTrimEvent,
            onDismiss = { showPbrScannerDialog = false },
            onCaptured = { bmp, _ ->
                if (!bmp.isRecycled) bmp.recycle()
                showPbrScannerDialog = false
            },
            onPbrCaptured = { maps, capturedName ->
                showPbrScannerDialog = false
                scope.launch {
                    val label = capturedName.substringBeforeLast('.').ifBlank {
                        "pbr_scan_${System.currentTimeMillis() / 1000L}"
                    }
                    val (entry, evictedIds) = withContext(Dispatchers.Default) {
                        session.localTextures.registerPbrMaterial(
                            displayName = label,
                            maps = maps,
                        )
                    }
                    if (evictedIds.isNotEmpty()) {
                        host.evictLocalTextureIds(evictedIds)
                    }
                    val applied = session.applyLocalPbrMaterialOverride(
                        localId = liveObject.localId,
                        faceIdx = faceIdx,
                        localMaterialId = entry.id,
                    )
                    if (applied) {
                        onSceneVersionRefresh()
                        onStatus(
                            pbrContext.getString(
                                FeatureWorldToolsR.string.world_build_studio_pbr_local_applied_status,
                                entry.displayName,
                            ),
                            false,
                        )
                    } else {
                        onStatus(pbrContext.getString(FeatureWorldToolsR.string.world_build_studio_pbr_local_apply_failed), true)
                    }
                }
            },
        )
    }
}

@Composable
fun AssetUploadCaptureDialogs(
    showCameraCaptureDialog: Boolean,
    showMicRecordDialog: Boolean,
    host: ViewerHost? = null,
    audioFocusCoordinator: app.linkpoint.viewer.audio.AppAudioFocusCoordinator? = host?.audioFocusCoordinator,
    onCameraCaptured: (ByteArray, String) -> Unit,
    onDismissCamera: () -> Unit,
    onMicRecorded: (ByteArray, String) -> Unit,
    onDismissMic: () -> Unit,
    onMicMultiChunkExport: ((SoundStudioMultiChunkExport) -> Unit)? = null,
    initialMicPcm: ShortArray? = null,
    initialMicClipName: String? = null,
    initialCameraBitmap: Bitmap? = null,
    pngEncoder: (Bitmap) -> ByteArray = LocalTextureBitmapHelper::encodeBitmapToPngBytes,
    cameraSessionBinderFactory: ((maxDimension: Int) -> CameraSessionBinder)? = null,
) {
    val scope = rememberCoroutineScope()
    var isEncodingCameraPng by remember { mutableStateOf(false) }
    val cameraMaxDimension = host?.session?.localTextures?.maxDimension ?: LocalTextureRegistry.MAX_DIMENSION

    if (showCameraCaptureDialog) {
        FeatureWorldToolsHostBridge.modals.CameraTextureCaptureDialog(
            isConfirmBusy = isEncodingCameraPng,
            maxDimension = cameraMaxDimension,
            memoryTrimEvents = host?.creativeToolTrimEvent,
            cameraSessionBinder = cameraSessionBinderFactory?.invoke(cameraMaxDimension),
            initialCapturedBitmap = initialCameraBitmap,
            onCaptured = { capturedBitmap, capturedName ->
                if (isEncodingCameraPng) return@CameraTextureCaptureDialog
                isEncodingCameraPng = true
                scope.launch {
                    val pngResult = withContext(Dispatchers.Default) {
                        try {
                            Result.success(pngEncoder(capturedBitmap))
                        } catch (ce: kotlinx.coroutines.CancellationException) {
                            throw ce
                        } catch (err: Exception) {
                            Result.failure(err)
                        } finally {
                            if (!capturedBitmap.isRecycled) {
                                capturedBitmap.recycle()
                            }
                        }
                    }
                    isEncodingCameraPng = false
                    pngResult.onSuccess { pngBytes ->
                        onCameraCaptured(pngBytes, capturedName)
                    }.onFailure {
                        onDismissCamera()
                    }
                }
            },
            onDismiss = {
                if (!isEncodingCameraPng) {
                    onDismissCamera()
                }
            },
        )
    }
    if (showMicRecordDialog) {
        MicSoundRecorderDialog(
            host = host,
            initialRecordedPcm = initialMicPcm,
            initialClipName = initialMicClipName,
            onRecorded = onMicRecorded,
            onMultiChunkExport = onMicMultiChunkExport,
            maxDurationSec = resolveSoundStudioMaxDurationSec(host, onMicMultiChunkExport != null),
            onDismiss = onDismissMic,
            audioFocusCoordinator = audioFocusCoordinator ?: host?.audioFocusCoordinator,
        )
    }
}
