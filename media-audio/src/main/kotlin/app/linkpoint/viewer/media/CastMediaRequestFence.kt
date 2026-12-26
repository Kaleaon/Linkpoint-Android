package app.linkpoint.viewer.media

/**
 * Tracks pending media selection separately from an already-bound playback listener.
 * The owning coordinator serializes all accesses with its route lock.
 */
internal class CastMediaRequestFence {
    private var generation = 0L
    private var playbackGeneration: Long? = null

    fun begin(): Long = ++generation

    fun isCurrent(request: Long): Boolean = request == generation

    fun bindPlayback(request: Long) {
        check(isCurrent(request))
        playbackGeneration = request
    }

    fun unbindPlayback() {
        playbackGeneration = null
    }

    fun acceptsPlayback(request: Long): Boolean = playbackGeneration == request

    fun supersedePending() {
        generation++
    }

    fun clearPlayback() {
        supersedePending()
        unbindPlayback()
    }
}
