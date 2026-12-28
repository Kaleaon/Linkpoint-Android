package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.lsl.InventoryLslIncludeResolver
import app.linkpoint.core.lsl.LslPreprocessor
import app.linkpoint.core.lsl.LslPreprocessorConfig
import app.linkpoint.core.lsl.LslPreprocessorContext
import app.linkpoint.core.lsl.LslPreprocessorResult
import app.linkpoint.core.model.BulkScriptRecompileProgress
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.ScriptCompileResult
import app.linkpoint.core.model.ScriptLanguage
import app.linkpoint.core.model.ScriptRunStatus
import app.linkpoint.core.model.ScriptTarget
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.Messages
import app.linkpoint.core.util.DEFAULT_ASSET_BATCH_CONCURRENCY
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Run the Firestorm-compatible LSL preprocessor off the main thread (`Dispatchers.Default`),
 * resolving `#include` targets from agent inventory (and optional local storage) on `Dispatchers.IO`.
 */
internal suspend fun ViewerSession.preprocessLslScriptImpl(
    source: String,
    scriptName: String,
    assetId: UUID? = null,
    config: LslPreprocessorConfig = this@preprocessLslScriptImpl.lslPreprocessorConfigProvider(),
): LslPreprocessorResult = run {
    withContext(Dispatchers.Default) {
        val localReader = lslLocalIncludeReader
        val localFolderUri = config.localIncludeFolderUri
        val resolver = InventoryLslIncludeResolver(
            inventoryProvider = { _inventory.value },
            fetchAssetText = { includeAssetId ->
                withContext(Dispatchers.IO) {
                    fetchAssetText(includeAssetId, assetType = 10)
                }
            },
            localIncludeReader = if (localFolderUri.isNullOrBlank() || localReader == null) {
                null
            } else {
                { includeName ->
                    withContext(Dispatchers.IO) {
                        localReader(localFolderUri, includeName)
                    }
                }
            },
        )
        LslPreprocessor.preprocess(
            source = source,
            config = config,
            context = LslPreprocessorContext(
                scriptName = scriptName,
                assetId = assetId,
                agentId = selfId,
                agentName = selfName,
            ),
            includeResolver = resolver,
        )
    }
}

/**
 * Save and compile a script (LSL Mono, LSL2, or SLua) inside an in-world object via the
 * two-step `UpdateScriptTask` capability.
 */
internal suspend fun ViewerSession.saveTaskScriptImpl(
    taskId: UUID,
    itemId: UUID,
    source: String,
    target: ScriptTarget = ScriptTarget.MONO,
    running: Boolean = true,
    scriptName: String? = null,
    preprocess: Boolean = true,
    preprocessorConfig: LslPreprocessorConfig? = null,
    experienceId: UUID? = null,
): ScriptCompileResult {
    requireRlvaCanViewScript()
    requireConnected()
    if (!worldInteractionRlvaGate.requireRlvaEditAllowed(objectId = taskId)) {
        return ScriptCompileResult(success = false, compiled = false, running = false, errors = listOf("Editing objects is blocked by RLVa restrictions."))
    }
    requireCanModifyTaskObject(objectId = taskId)
    val expectedCircuit = circuit
    val reqAgentId = agentId
    val reqSessionId = sessionId
    val loadedItem = (taskInventoriesBacking[taskId] ?: _taskInventories.value[taskId])
        ?.firstOrNull { it.itemId == itemId }
    if (loadedItem != null) {
        val properties = objectPropertiesBacking[taskId] ?: _objectProperties.value[taskId]
        if (!ObjectPermissionsLogic.canModifyTaskItem(properties, loadedItem, selfId, _activeGroupId.value)) {
            val message = "You do not have modify permission for this script."
            _notices.tryEmit(ViewerNotice.Error(message, typedReason = SessionNoticeReason.NoModifyPermissionForScript))
            throw IllegalArgumentException(message)
        }
    }
    val effectiveConfig = (preprocessorConfig ?: lslPreprocessorConfigProvider()).sanitized()
    val uploadSource = if (target.language == ScriptLanguage.LSL && preprocess && effectiveConfig.enabled) {
        val preproc = preprocessLslScript(
            source = source,
            scriptName = scriptName ?: loadedItem?.name ?: "script.lsl",
            assetId = loadedItem?.assetId,
            config = effectiveConfig,
        )
        if (preproc.hasErrors) {
            return ScriptCompileResult(
                success = false,
                compiled = false,
                running = false,
                errors = preproc.errors.map { it.formatForCompilerBanner() },
                newAssetId = null,
                preprocessorDiagnostics = preproc.errors,
            )
        }
        preproc.encodedOutput
    } else {
        source
    }
    val cap = _capabilities.value["UpdateScriptTask"]
        ?: throw java.io.IOException("This region does not advertise UpdateScriptTask")
    val expectedDirGen = assetDiskCache?.dirGeneration()
    val targetWire = target.wireValueFor(_gridCapabilityProfile.value.sluaTargetWireValue)
    val reqMap = linkedMapOf<String, Any>(
        "task_id" to taskId,
        "item_id" to itemId,
        "is_script_running" to if (running) 1 else 0,
        "target" to targetWire,
    )
    if (experienceId != null && experienceId != Messages.NULL_UUID) {
        reqMap["experience"] = experienceId
    }
    val reqBody = Llsd.toXml(reqMap)
    val step1 = http.post(cap, reqBody.toByteArray(), "application/llsd+xml", mapOf("Accept" to "application/llsd+xml"), 30_000)
    if (!step1.ok) throw java.io.IOException("UpdateScriptTask request failed (HTTP ${step1.status})")
    val m1 = Llsd.parseXml(step1.body).asLlsdMap()
        ?: throw java.io.IOException("Malformed UpdateScriptTask response")
    val uploader = m1["uploader"]?.toString()
    if (uploader.isNullOrBlank()) {
        val err = m1["error"].asLlsdMap()?.get("message")?.toString() ?: m1["state"]?.toString() ?: "Script upload denied"
        throw java.io.IOException(err)
    }
    validateUploaderUrl(uploader)
    val uploadBytes = uploadSource.toByteArray(Charsets.UTF_8)
    val step2 = http.post(
        uploader,
        uploadBytes,
        "application/octet-stream",
        mapOf("Accept" to "application/llsd+xml"),
        60_000,
    )
    if (!step2.ok) throw java.io.IOException("Script upload failed (HTTP ${step2.status})")
    val m2 = Llsd.parseXml(step2.body).asLlsdMap().orEmpty()
    val compiled = when (val c = m2["compiled"]) {
        is Boolean -> c
        is Number -> c.toInt() != 0
        else -> m2["state"]?.toString() == "complete"
    }
    val errors = m2["errors"].asLlsdList().orEmpty().mapNotNull { it?.toString()?.takeIf(String::isNotBlank) }
    val newAssetId = parseReadableTextAssetId(m2["new_asset"])
    val success = m2["state"]?.toString() == "complete" || compiled
    val finalControlledRunning = compiled && running
    synchronized(scriptRunningStatesLock) {
        scriptRunningStatesBacking[taskId to itemId] = ScriptRunStatus(
            objectId = taskId,
            itemId = itemId,
            running = finalControlledRunning,
            mono = target.isMono,
            target = target,
        )
        _scriptRunningStates.value = scriptRunningStatesBacking.toMap()
    }
    if (newAssetId != null) {
        withContext(Dispatchers.IO) {
            assetDiskCache?.put(
                scriptAssetCacheKey(newAssetId),
                uploadBytes,
                expectedDirGeneration = expectedDirGen,
            )
        }
        val updated = taskInventoriesBacking.computeIfPresent(taskId) { _, list ->
            list.map { if (it.itemId == itemId) it.copy(assetId = newAssetId) else it }
        }
        if (updated != null) {
            _taskInventories.value = taskInventoriesBacking.toMap()
            putTaskInventoryState(taskId, TaskInventoryLoadState.Loaded(updated))
        }
    } else if (success && expectedCircuit != null) {
        val localId = scene.findByFullId(taskId)?.localId
        if (localId != null) {
            scheduleTaskInventoryRefresh(
                localId = localId,
                expectedCircuit = expectedCircuit,
                reqAgentId = reqAgentId,
                reqSessionId = reqSessionId,
            )
        }
    }
    return ScriptCompileResult(
        success = success,
        compiled = compiled && errors.isEmpty(),
        running = finalControlledRunning,
        errors = errors,
        newAssetId = newAssetId,
    )
}

/**
 * Fetch and recompile all [scripts] inside task object [taskId] to [target] with bounded
 * parallelism.
 *
 * Delegates to [BulkScriptRecompiler.recompileTaskScripts].
 */
internal suspend fun ViewerSession.recompileTaskScriptsImpl(
    taskId: UUID,
    scripts: List<TaskInventoryItem>,
    target: ScriptTarget,
    maxConcurrency: Int = DEFAULT_ASSET_BATCH_CONCURRENCY,
    onProgress: (BulkScriptRecompileProgress) -> Unit = {},
): BulkScriptRecompileProgress {
    requireRlvaCanViewScript()
    requireConnected()
    if (!worldInteractionRlvaGate.requireRlvaEditAllowed(objectId = taskId)) {
        return BulkScriptRecompileProgress(taskId = taskId, target = target, totalCount = scripts.size, completedCount = 0, results = emptyList(), cancelled = true)
    }
    return BulkScriptRecompiler.recompileTaskScripts(
        session = this,
        taskId = taskId,
        scripts = scripts,
        target = target,
        propertiesLookup = { objectPropertiesBacking[taskId] ?: _objectProperties.value[taskId] },
        maxConcurrency = maxConcurrency,
        onProgress = onProgress,
    )
}

/** Backward-compatible overload accepting [isMono] for legacy LSL Mono / LSL2 callers. */
internal suspend fun ViewerSession.saveTaskScriptImpl(
    taskId: UUID,
    itemId: UUID,
    source: String,
    isMono: Boolean,
    running: Boolean = true,
): ScriptCompileResult = run {
    saveTaskScript(
        taskId = taskId,
        itemId = itemId,
        source = source,
        target = ScriptTarget.fromMonoFlag(isMono),
        running = running,
    )
}

/**
 * Save and compile a script (LSL Mono, LSL2, or SLua) stored in the resident's Inventory via
 * the two-step `UpdateScriptAgent` capability.
 */
internal suspend fun ViewerSession.saveAgentScriptImpl(
    itemId: UUID,
    source: String,
    target: ScriptTarget = ScriptTarget.MONO,
    scriptName: String? = null,
    preprocess: Boolean = true,
    preprocessorConfig: LslPreprocessorConfig? = null,
): ScriptCompileResult {
    requireRlvaCanViewScript()
    requireConnected()
    val existingItem = _inventory.value.findItem(itemId)
    val resolvedItemId = existingItem?.let { existing ->
        requireEditableInventoryItem(existing, "script").id
    } ?: itemId
    val effectiveConfig = (preprocessorConfig ?: lslPreprocessorConfigProvider()).sanitized()
    val uploadSource = if (target.language == ScriptLanguage.LSL && preprocess && effectiveConfig.enabled) {
        val preproc = preprocessLslScript(
            source = source,
            scriptName = scriptName ?: existingItem?.name ?: "script.lsl",
            assetId = existingItem?.assetId,
            config = effectiveConfig,
        )
        if (preproc.hasErrors) {
            return ScriptCompileResult(
                success = false,
                compiled = false,
                running = false,
                errors = preproc.errors.map { it.formatForCompilerBanner() },
                newAssetId = null,
                preprocessorDiagnostics = preproc.errors,
            )
        }
        preproc.encodedOutput
    } else {
        source
    }
    val cap = _capabilities.value["UpdateScriptAgent"]
        ?: throw java.io.IOException("This region does not advertise UpdateScriptAgent")
    val expectedDirGen = assetDiskCache?.dirGeneration()
    val targetWire = target.wireValueFor(_gridCapabilityProfile.value.sluaTargetWireValue)
    val reqBody = Llsd.toXml(
        mapOf(
            "item_id" to resolvedItemId,
            "target" to targetWire,
        ),
    )
    val step1 = http.post(cap, reqBody.toByteArray(), "application/llsd+xml", mapOf("Accept" to "application/llsd+xml"), 30_000)
    if (!step1.ok) throw java.io.IOException("UpdateScriptAgent request failed (HTTP ${step1.status})")
    val m1 = Llsd.parseXml(step1.body).asLlsdMap()
        ?: throw java.io.IOException("Malformed UpdateScriptAgent response")
    val uploader = m1["uploader"]?.toString()
    if (uploader.isNullOrBlank()) {
        val err = m1["error"].asLlsdMap()?.get("message")?.toString() ?: m1["state"]?.toString() ?: "Script upload denied"
        throw java.io.IOException(err)
    }
    validateUploaderUrl(uploader)
    val uploadBytes = uploadSource.toByteArray(Charsets.UTF_8)
    val step2 = http.post(
        uploader,
        uploadBytes,
        "application/octet-stream",
        mapOf("Accept" to "application/llsd+xml"),
        60_000,
    )
    if (!step2.ok) throw java.io.IOException("Script upload failed (HTTP ${step2.status})")
    val m2 = Llsd.parseXml(step2.body).asLlsdMap().orEmpty()
    val compiled = when (val c = m2["compiled"]) {
        is Boolean -> c
        is Number -> c.toInt() != 0
        else -> m2["state"]?.toString() == "complete"
    }
    val errors = m2["errors"].asLlsdList().orEmpty().mapNotNull { it?.toString()?.takeIf(String::isNotBlank) }
    val newAssetId = parseReadableTextAssetId(m2["new_asset"])
    if (newAssetId != null) {
        withContext(Dispatchers.IO) {
            assetDiskCache?.put(
                scriptAssetCacheKey(newAssetId),
                uploadBytes,
                expectedDirGeneration = expectedDirGen,
            )
        }
        updateInventoryState { state, _ ->
            val updatedItems = state.items.mapValues { (_, list) ->
                list.map { item -> if (item.id == resolvedItemId) item.copy(assetId = newAssetId).withRecomputedCrc32() else item }
            }
            state.copy(items = updatedItems)
        }
    }
    return ScriptCompileResult(
        success = m2["state"]?.toString() == "complete" || compiled,
        compiled = compiled && errors.isEmpty(),
        running = false,
        errors = errors,
        newAssetId = newAssetId,
    )
}

/** Backward-compatible overload accepting [isMono] for legacy LSL Mono / LSL2 callers. */
internal suspend fun ViewerSession.saveAgentScriptImpl(
    itemId: UUID,
    source: String,
    isMono: Boolean,
): ScriptCompileResult = run {
    saveAgentScript(
        itemId = itemId,
        source = source,
        target = ScriptTarget.fromMonoFlag(isMono),
    )
}
