package app.linkpoint.viewer

import android.util.Log
import app.linkpoint.core.diagnostics.TextureConsoleSnapshot
import app.linkpoint.core.image.evictTextures
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.collectEntityRefreshResources
import app.linkpoint.viewer.world.shared.buildTextureConsoleSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import java.util.UUID

/**
 * UI-observable lifecycle for long-running disk cache operations (clearing buckets/grids,
 * relocating cache storage, or running manual maintenance sweeps).
 */
sealed interface CacheOperationState {
    data object Idle : CacheOperationState

    data class Running(
        val label: String,
    ) : CacheOperationState

    data class Succeeded(
        val message: String,
    ) : CacheOperationState

    data class Failed(
        val message: String,
    ) : CacheOperationState
}

/**
 * Coordinates cache mutation operations with a non-queueing [Mutex] (`tryLock()`) so concurrent
 * taps cannot queue duplicate disk I/O while an operation is already running.
 */
class CacheOperationCoordinator(
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutex = Mutex()
    private val transitionLock = Any()
    private var activeToken = 0L
    private val _state = MutableStateFlow<CacheOperationState>(CacheOperationState.Idle)
    val state: StateFlow<CacheOperationState> = _state.asStateFlow()

    /**
     * Synchronously attempts to acquire the non-queueing mutex and transition to [CacheOperationState.Running].
     * Callers that receive `true` MUST launch a coroutine executing [runAcquired] and pass its [Job]
     * to [bindCompletion].
     */
    fun tryBegin(runningLabel: String): Boolean = synchronized(transitionLock) {
        if (!scope.isActive) return false
        if (!mutex.tryLock()) return false
        activeToken += 1L
        _state.value = CacheOperationState.Running(runningLabel)
        true
    }

    /** Executes [block] under an already-acquired lock and atomically updates [state] and unlocks [mutex]. */
    suspend fun runAcquired(
        failureFallback: String,
        block: suspend () -> String,
    ) {
        val token = synchronized(transitionLock) { activeToken }
        try {
            val successMessage = block()
            completeAndUnlock(token, CacheOperationState.Succeeded(successMessage))
        } catch (e: CancellationException) {
            completeAndUnlock(token, CacheOperationState.Idle)
            throw e
        } catch (e: Exception) {
            val _ = runCatching {
                Log.w("CacheOperation", "Cache operation failed (${e::class.java.simpleName}): ${e.message}", e)
            }
            completeAndUnlock(token, CacheOperationState.Failed(failureFallback))
        }
    }

    /** Releases an acquired [tryBegin] lock if the caller fails synchronously before launching its job. */
    fun abortBegin() {
        synchronized(transitionLock) {
            if (!mutex.isLocked) return
            activeToken += 1L
            if (_state.value is CacheOperationState.Running) {
                _state.value = CacheOperationState.Idle
            }
            mutex.unlock()
        }
    }

    /** Releases the mutex if [job] completes before [runAcquired] ran, resetting stale Running state to Idle on cancellation. */
    fun bindCompletion(job: kotlinx.coroutines.Job) {
        val token = synchronized(transitionLock) { activeToken }
        val _ = job.invokeOnCompletion { cause ->
            synchronized(transitionLock) {
                if (activeToken == token && mutex.isLocked) {
                    activeToken += 1L
                    if (cause is CancellationException && _state.value is CacheOperationState.Running) {
                        _state.value = CacheOperationState.Idle
                    }
                    mutex.unlock()
                }
            }
        }
    }

    /**
     * Attempts to start a guarded cache operation on [ioDispatcher].
     *
     * Returns `true` if the operation acquired the mutex and was launched, or `false` if another
     * cache operation is already running (or [scope] is no longer active).
     */
    fun launchGuarded(
        runningLabel: String,
        failureFallback: String,
        block: suspend () -> String,
    ): Boolean {
        if (!tryBegin(runningLabel)) return false
        val token = synchronized(transitionLock) { activeToken }
        val job = try {
            scope.launch(ioDispatcher) {
                runAcquired(failureFallback = failureFallback, block = block)
            }
        } catch (t: Throwable) {
            completeAndUnlock(token, CacheOperationState.Idle)
            throw t
        }
        bindCompletion(job)
        return true
    }

    private fun completeAndUnlock(
        expectedToken: Long,
        nextState: CacheOperationState,
    ) {
        synchronized(transitionLock) {
            if (activeToken != expectedToken || !mutex.isLocked) return
            activeToken += 1L
            _state.value = nextState
            mutex.unlock()
        }
    }

    fun setStateForTest(next: CacheOperationState) {
        _state.value = next
    }
}

/**
 * Evict cached CPU, disk, shared-pool, and active GPU textures plus referenced glTF PBR and
 * legacy Blinn-Phong material cache entries for [target] (full linkset for a world object,
 * attachment linkset for an attachment prim, or avatar plus all worn attachments for an avatar)
 * so the renderer re-fetches fresh textures and materials on the next frame.
 *
 * Safely returns `0` when disconnected, when [target] has no refreshable server textures or
 * materials, or when no textures/materials were evicted and no active render engine is attached.
 */
fun ViewerHost.refreshEntityTextures(target: SimObject): Int {
    if (session.state.value != ConnectionState.CONNECTED) return 0
    val resources = session.scene.collectEntityRefreshResources(
        target = target,
        peekGltfMaterial = materials::peek,
        peekLegacyMaterial = legacyMaterials::peek,
    )
    if (resources.isEmpty) return 0
    val textureIds = resources.textureIds
    val evictedFromFetcher = if (textureIds.isNotEmpty()) textures.evictTextures(textureIds) else 0
    var evictedFromPool = 0
    for (id in textureIds) {
        if (sharedRenderPool.removeTexture(id)) {
            evictedFromPool++
        }
    }
    val evictedMaterials = materials.evict(resources.gltfMaterialIds) +
        legacyMaterials.evict(resources.legacyMaterialIds)
    val dispatchedToRenderer = activeRenderEngineRegistry.dispatchEvictTextures(textureIds)
    val hasActiveRenderer = dispatchedToRenderer || activeRenderEngineRegistry.current() != null
    val refreshedTextures = when {
        dispatchedToRenderer -> textureIds.size
        evictedFromPool > 0 -> maxOf(evictedFromPool, evictedFromFetcher)
        else -> 0
    }
    val totalMaterialIds = resources.gltfMaterialIds.size + resources.legacyMaterialIds.size
    return when {
        refreshedTextures > 0 -> refreshedTextures
        evictedMaterials > 0 -> evictedMaterials
        hasActiveRenderer && totalMaterialIds > 0 -> totalMaterialIds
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

/**
 * Thread-safe, bounded per-texture diagnostics snapshot for the live Texture Console.
 *
 * Delegates to the active [app.linkpoint.viewer.world.WorldRenderEngine] when mounted, or falls
 * back to [sharedRenderPool]'s lock-free texture streamer tracks when no renderer is attached.
 */
fun ViewerHost.textureConsoleSnapshot(
    maxEntries: Int = TextureConsoleSnapshot.DEFAULT_MAX_ENTRIES,
): TextureConsoleSnapshot {
    val activeEngine = currentActiveWorldRenderEngine()
    if (activeEngine != null) {
        return activeEngine.textureConsoleSnapshot(maxEntries)
    }
    return buildTextureConsoleSnapshot(
        residentSnapshots = emptyMap(),
        streamTracks = sharedRenderPool.textureStreamer.streamTrackSnapshots(),
        maxEntries = maxEntries,
    )
}

/**
 * Evict a single texture UUID from [textures] (`TextureFetcher.evictTextures`),
 * [sharedRenderPool], and the active render engine's GPU cache (`WorldRenderEngine.evictTextures`)
 * so the renderer triggers a fresh fetch on the next visible frame.
 */
fun ViewerHost.evictSingleTexture(id: UUID): Boolean {
    val ids = listOf(id)
    val evictedFetcher = textures.evictTextures(ids) > 0
    val evictedPool = sharedRenderPool.removeTexture(id)
    val dispatchedRenderer = activeRenderEngineRegistry.dispatchEvictTextures(ids)
    return evictedFetcher || evictedPool || dispatchedRenderer
}
