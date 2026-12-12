package app.linkpoint.viewer.world

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Pure-Kotlin coordinator for staged renderer initialization and incremental optional material
 * attachment with structured coroutine cancellation.
 *
 * Used by `WorldScreen`'s `LaunchedEffect(renderEngineBackend)` so backend switching or leaving
 * `WorldScreen` cleanly cancels in-flight background asset I/O and shader compilation without
 * touching Filament's main-thread `Engine` off-thread or after disposal.
 */
internal object StagedMaterialPreloader {
    /**
     * Execute staged initialization:
     * 1. Preload core material payloads off-main-thread when [needsCorePreload] is true.
     * 2. Construct the engine on the caller's (main) dispatcher after verifying coroutine liveness.
     * 3. Publish the engine via [onEngineReady].
     * 4. Incrementally prepare and attach each optional material in [optionalNames], checking
     *    cancellation before each prepare and before each main-thread attach.
     */
    suspend fun <E> initializeAndStageOptional(
        needsCorePreload: Boolean,
        optionalNames: List<String> = Materials.OPTIONAL_MATERIAL_NAMES,
        preloadCore: suspend () -> Map<String, PreparedMaterialPayload>,
        createEngine: (Map<String, PreparedMaterialPayload>?) -> E,
        onEngineReady: (E) -> Unit,
        shouldStageOptional: (E) -> Boolean,
        prepareOptional: suspend (String) -> PreparedMaterialPayload,
        attachOptional: (E, String, PreparedMaterialPayload) -> Boolean,
    ): E {
        val corePayloads = if (needsCorePreload) {
            currentCoroutineContext().ensureActive()
            preloadCore()
        } else {
            null
        }
        currentCoroutineContext().ensureActive()
        val engine = createEngine(corePayloads)
        onEngineReady(engine)

        if (shouldStageOptional(engine)) {
            for (name in optionalNames) {
                currentCoroutineContext().ensureActive()
                val payload = prepareOptional(name)
                currentCoroutineContext().ensureActive()
                val _ = attachOptional(engine, name, payload)
            }
        }
        return engine
    }
}
