package app.linkpoint.viewer.ui

import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Shared CameraX [PreviewView] composable for scrollable dialogs.
 *
 * Scrollable [app.linkpoint.viewer.ui.components.ThemedDialog] bodies use vertical scroll containers
 * and rounded viewfinder clips, where [PreviewView.ImplementationMode.PERFORMANCE] (`SurfaceView`)
 * can ignore clip bounds or detach during scrolling. This component defaults to
 * [PreviewView.ImplementationMode.COMPATIBLE] (`TextureView`) and
 * [PreviewView.ScaleType.FILL_CENTER], exposes the created [PreviewView] for CameraX binding via
 * [onPreviewViewCreated], and clears the reference via [onPreviewViewReleased] in `onRelease`.
 */
@Composable
internal fun DialogCameraPreview(
    onPreviewViewCreated: (PreviewView) -> Unit,
    onPreviewViewReleased: (PreviewView) -> Unit,
    modifier: Modifier = Modifier,
    implementationMode: PreviewView.ImplementationMode = PreviewView.ImplementationMode.COMPATIBLE,
    scaleType: PreviewView.ScaleType = PreviewView.ScaleType.FILL_CENTER,
) {
    val currentOnCreated by rememberUpdatedState(onPreviewViewCreated)
    val currentOnReleased by rememberUpdatedState(onPreviewViewReleased)

    AndroidView(
        factory = { viewCtx ->
            PreviewView(viewCtx).apply {
                this.implementationMode = implementationMode
                this.scaleType = scaleType
            }.also { createdView ->
                currentOnCreated(createdView)
            }
        },
        update = { view ->
            if (view.implementationMode != implementationMode) {
                view.implementationMode = implementationMode
            }
            if (view.scaleType != scaleType) {
                view.scaleType = scaleType
            }
        },
        onRelease = { releasedView ->
            currentOnReleased(releasedView)
        },
        modifier = modifier,
    )
}
