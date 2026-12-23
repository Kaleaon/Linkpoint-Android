package app.linkpoint.viewer.ui

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import app.linkpoint.viewer.data.MapTileLoader

/**
 * Renders a grid map tile loaded through [MapTileLoader] (`OkHttpViewerHttp` + local cache)
 * instead of Coil's parcel-media-guarded `SingletonImageLoader`.
 */
@Composable
internal fun MapTileImage(
    tileUrl: String,
    mapTileLoader: MapTileLoader,
    contentScale: ContentScale,
    modifier: Modifier = Modifier,
    fallback: (@Composable () -> Unit)? = null,
) {
    val bitmap by produceState<ImageBitmap?>(
        initialValue = mapTileLoader.peekMemory(tileUrl)?.asImageBitmap(),
        key1 = tileUrl,
        key2 = mapTileLoader,
    ) {
        value = (mapTileLoader.peekMemory(tileUrl) ?: mapTileLoader.loadBitmap(tileUrl))?.asImageBitmap()
    }
    val loaded = bitmap
    if (loaded != null) {
        Image(
            bitmap = loaded,
            contentDescription = null,
            contentScale = contentScale,
            modifier = modifier,
        )
    } else {
        fallback?.invoke()
    }
}
