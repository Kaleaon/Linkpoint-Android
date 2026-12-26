package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.lsl.LslPreprocessorConfig
import app.linkpoint.core.model.ScriptCompileResult
import app.linkpoint.core.model.ScriptLanguage
import app.linkpoint.core.model.ScriptTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

internal suspend fun ViewerSession.saveAgentScriptHelper(
    itemId: UUID,
    source: String,
    target: ScriptTarget = ScriptTarget.MONO,
    scriptName: String? = null,
    preprocess: Boolean = true,
    preprocessorConfig: LslPreprocessorConfig? = null,
): ScriptCompileResult {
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
