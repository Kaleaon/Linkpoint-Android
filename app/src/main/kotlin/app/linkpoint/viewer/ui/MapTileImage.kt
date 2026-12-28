package app.linkpoint.viewer.ui

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import app.linkpoint.viewer.data.MapTileLoadResult
import app.linkpoint.viewer.data.MapTileLoader

/** UI-facing load state reported by [MapTileImage] for live/fallback status indicators. */
internal enum class MapTileLoadState {
    LOADING,
    LOADED,
    NOT_FOUND,
    UNAVAILABLE,
}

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
    onLoadStateChange: ((MapTileLoadState) -> Unit)? = null,
    fallback: (@Composable () -> Unit)? = null,
) {
    val latestOnLoadStateChange by rememberUpdatedState(onLoadStateChange)
    val initialBitmap = remember(tileUrl, mapTileLoader) {
        mapTileLoader.peekMemory(tileUrl)?.asImageBitmap()
    }
    val bitmap by produceState<ImageBitmap?>(
        initialValue = initialBitmap,
        key1 = tileUrl,
        key2 = mapTileLoader,
    ) {
        val cached = mapTileLoader.peekMemory(tileUrl)
        if (cached != null) {
            value = cached.asImageBitmap()
            latestOnLoadStateChange?.invoke(MapTileLoadState.LOADED)
            return@produceState
        }
        latestOnLoadStateChange?.invoke(MapTileLoadState.LOADING)
        when (val result = mapTileLoader.loadTile(tileUrl)) {
            is MapTileLoadResult.Loaded -> {
                value = result.bitmap.asImageBitmap()
                latestOnLoadStateChange?.invoke(MapTileLoadState.LOADED)
            }

            MapTileLoadResult.NotFound -> {
                value = null
                latestOnLoadStateChange?.invoke(MapTileLoadState.NOT_FOUND)
            }

            MapTileLoadResult.Unavailable -> {
                value = null
                latestOnLoadStateChange?.invoke(MapTileLoadState.UNAVAILABLE)
            }
        }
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
