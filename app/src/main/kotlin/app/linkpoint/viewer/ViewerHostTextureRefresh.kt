package app.linkpoint.viewer

import app.linkpoint.core.image.evictTextures
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.collectEntityTextureIds

/**
 * Evict cached CPU, disk, shared-pool, and active GPU textures for [target] (full linkset
 * for a world object, attachment linkset for an attachment prim, or avatar plus all worn
 * attachments for an avatar) so the renderer re-fetches fresh textures on the next frame.
 *
 * Safely returns `0` when disconnected, when [target] has no refreshable server textures,
 * or when no textures were evicted and no active render engine is attached.
 */
fun ViewerHost.refreshEntityTextures(target: SimObject): Int {
    if (session.state.value != ConnectionState.CONNECTED) return 0
    val textureIds = session.scene.collectEntityTextureIds(target)
    if (textureIds.isEmpty()) return 0
    val evictedFromFetcher = textures.evictTextures(textureIds)
    var evictedFromPool = 0
    for (id in textureIds) {
        if (sharedRenderPool.removeTexture(id)) {
            evictedFromPool++
        }
    }
    val dispatchedToRenderer = activeRenderEngineRegistry.dispatchEvictTextures(textureIds)
    return when {
        dispatchedToRenderer -> textureIds.size
        evictedFromPool > 0 -> maxOf(evictedFromPool, evictedFromFetcher)
        else -> 0
    }
}

/**
 * Evict cached CPU, disk, shared-pool, and active GPU textures for the local resident's own
 * avatar and worn attachments. Safely returns `0` when offline or when the self avatar is not
 * yet present in the scene.
 */
fun ViewerHost.refreshSelfAvatarTextures(): Int {
    if (session.state.value != ConnectionState.CONNECTED) return 0
    val selfAvatar = session.selfId?.let { session.scene.findByFullId(it) } ?: return 0
    return refreshEntityTextures(selfAvatar)
}
