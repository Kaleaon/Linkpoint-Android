package app.linkpoint.core

import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

/** Media settings from ParcelProperties: the basics live in ParcelData, description/size/type/loop in MediaData (or alongside, on some grids). */
internal fun ViewerSession.parcelMediaOf(d: Map<*, *>, extra: Map<*, *>?): ParcelMedia? {
    fun str(k: String) = (extra?.get(k) ?: d[k])?.toString().orEmpty()
    fun int(k: String) = ((extra?.get(k) ?: d[k]) as? Number)?.toInt() ?: 0
    fun boolOrNull(k: String): Boolean? = when (val v = extra?.get(k) ?: d[k]) {
        is Boolean -> v
        is Number -> v.toInt() != 0
        else -> null
    }
    fun bool(k: String) = boolOrNull(k) ?: false
    val url = d["MediaURL"]?.toString().orEmpty()
    val id = (d["MediaID"] as? UUID)?.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L }
    val autoScale = boolOrNull("MediaAutoScale")
    val type = mediaType(str("MediaType"))
    val desc = str("MediaDesc")
    val width = int("MediaWidth")
    val height = int("MediaHeight")
    val loop = bool("MediaLoop")
    if (url.isBlank() && id == null && autoScale != false && type.isBlank() && desc.isBlank() && width == 0 && height == 0 && !loop) return null
    return ParcelMedia(url, id, autoScale ?: false, type, desc, width, height, loop)
}

internal fun ViewerSession.applyMediaCommand(c: Incoming.ParcelMediaCommand) {
    _mediaPlayback.update { cur ->
        when (c.command) {
            0L -> MediaPlayback(MediaState.STOPPED, 0f, cur.loop)

            // STOP
            1L -> cur.copy(state = MediaState.PAUSED)

            // PAUSE
            2L -> cur.copy(state = MediaState.PLAYING)

            // PLAY
            3L -> MediaPlayback(MediaState.PLAYING, cur.timeSeconds, true)

            // LOOP
            6L -> cur.copy(timeSeconds = c.time.coerceAtLeast(0f))

            // TIME: seek
            8L -> MediaPlayback()

            // UNLOAD
            13L -> cur.copy(loop = c.time != 0f)

            // LOOP_SET
            else -> cur // texture/url/agent/align/type/size/desc arrive as a ParcelMediaUpdate
        }
    }
    val activeMediaId = _parcelMedia.value?.mediaId
    if ((c.command == 0L || c.command == 8L) && activeMediaId != null) {
        requestParcelVideoEvictionImpl(activeMediaId)
    }
    if (c.command == 8L) _parcelMedia.value = null
}
