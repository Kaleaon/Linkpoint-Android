package app.linkpoint.core

import app.linkpoint.core.lsl.LslUnprocessedBlockCodec
import app.linkpoint.core.model.BulkScriptRecompileItemResult
import app.linkpoint.core.model.BulkScriptRecompileItemState
import app.linkpoint.core.model.BulkScriptRecompileProgress
import app.linkpoint.core.model.BulkScriptRecompileSkipReason
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.ScriptLanguage
import app.linkpoint.core.model.ScriptLanguageDetector
import app.linkpoint.core.model.ScriptTarget
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.UUID

/**
 * Thrown by [ViewerSession.fetchTaskAssetBytes] when the simulator rejects a UDP task-asset
 * transfer with [Messages.TRANSFER_STATUS_INSUFFICIENT_PERMISSIONS].
 */
internal class InsufficientTransferPermissionsException(message: String) : java.io.IOException(message)

/**
 * Sequential bulk script recompilation runner for in-world objects, mirroring Firestorm's
 * `LLFloaterCompileQueue`.
 */
internal object BulkScriptRecompiler {

    suspend fun recompileTaskScripts(
        session: ViewerSession,
        taskId: UUID,
        scripts: List<TaskInventoryItem>,
        target: ScriptTarget,
        propertiesLookup: () -> ObjectPropertiesInfo?,
        onProgress: (BulkScriptRecompileProgress) -> Unit = {},
    ): BulkScriptRecompileProgress {
        val results = scripts.mapTo(ArrayList(scripts.size)) { script ->
            BulkScriptRecompileItemResult(
                itemId = script.itemId,
                itemName = script.name,
                state = BulkScriptRecompileItemState.PENDING,
                target = target,
            )
        }
        var completedCount = 0

        fun snapshot(
            currentIndex: Int? = null,
            cancelled: Boolean = false,
        ): BulkScriptRecompileProgress {
            val activeScript = currentIndex?.let { scripts.getOrNull(it) }
            return BulkScriptRecompileProgress(
                taskId = taskId,
                target = target,
                totalCount = scripts.size,
                completedCount = completedCount,
                currentIndex = currentIndex,
                currentItemId = activeScript?.itemId,
                currentItemName = activeScript?.name,
                results = results.toList(),
                cancelled = cancelled,
            )
        }

        if (scripts.isEmpty()) {
            val emptyProgress = snapshot()
            onProgress(emptyProgress)
            return emptyProgress
        }

        onProgress(snapshot())
        val hasMetadataCap = !session.capabilities.value["GetMetadata"].isNullOrBlank()
        val hasCreatorExperiencesCap = !session.capabilities.value["GetCreatorExperiences"].isNullOrBlank()
        val authorizedExperienceIds: Set<UUID>? = if (hasMetadataCap && hasCreatorExperiencesCap) {
            session.fetchCreatorExperiences()
                .getOrNull()
                ?.mapTo(HashSet()) { it.experienceId }
        } else {
            null
        }
        try {
            for ((index, script) in scripts.withIndex()) {
                currentCoroutineContext().ensureActive()
                if (session.state.value != ConnectionState.CONNECTED || session.circuit == null) {
                    val disconnectedProgress = snapshot(cancelled = true)
                    onProgress(disconnectedProgress)
                    return disconnectedProgress
                }

                val properties = propertiesLookup()
                if (!ObjectPermissionsLogic.canModifyTaskItem(properties, script, session.selfId, session.activeGroupId.value)) {
                    results[index] = BulkScriptRecompileItemResult(
                        itemId = script.itemId,
                        itemName = script.name,
                        state = BulkScriptRecompileItemState.SKIPPED,
                        target = target,
                        skipReason = BulkScriptRecompileSkipReason.NO_MODIFY_PERMISSION,
                    )
                    completedCount++
                    onProgress(snapshot())
                    continue
                }

                results[index] = BulkScriptRecompileItemResult(
                    itemId = script.itemId,
                    itemName = script.name,
                    state = BulkScriptRecompileItemState.COMPILING,
                    target = target,
                )
                onProgress(snapshot(currentIndex = index))

                val boundExperienceId: UUID? = if (hasMetadataCap) {
                    val metadataResult = session.fetchTaskScriptExperience(taskId, script.itemId)
                    if (metadataResult.isFailure) {
                        if (session.state.value != ConnectionState.CONNECTED || session.circuit == null) {
                            results[index] = BulkScriptRecompileItemResult(
                                itemId = script.itemId,
                                itemName = script.name,
                                state = BulkScriptRecompileItemState.PENDING,
                                target = target,
                            )
                            val disconnectedProgress = snapshot(cancelled = true)
                            onProgress(disconnectedProgress)
                            return disconnectedProgress
                        }
                        results[index] = BulkScriptRecompileItemResult(
                            itemId = script.itemId,
                            itemName = script.name,
                            state = BulkScriptRecompileItemState.FAILED,
                            target = target,
                            detailMessage = metadataResult.exceptionOrNull()?.message?.takeIf(String::isNotBlank),
                        )
                        completedCount++
                        onProgress(snapshot())
                        continue
                    }
                    metadataResult.getOrNull()
                } else {
                    null
                }

                if (boundExperienceId != null && (authorizedExperienceIds == null || boundExperienceId !in authorizedExperienceIds)) {
                    results[index] = BulkScriptRecompileItemResult(
                        itemId = script.itemId,
                        itemName = script.name,
                        state = BulkScriptRecompileItemState.SKIPPED,
                        target = target,
                        skipReason = BulkScriptRecompileSkipReason.EXPERIENCE_UNAUTHORIZED,
                    )
                    completedCount++
                    onProgress(snapshot())
                    continue
                }

                val source = try {
                    // A sentinel asset id (null/blank/invisible/
                    // default-avatar/BoM) is
                    // masked, not readable: fetch via the task transfer
                    // instead of failing the ViewerAsset text fetch.
                    val readableAssetId = script.assetId?.takeUnless {
                        it == Messages.NULL_UUID ||
                            it == FaceAppearance.BLANK_ID ||
                            AvatarTextureSlots.isInvisibleTexture(it) ||
                            it == AvatarTextureSlots.IMG_DEFAULT_AVATAR ||
                            AvatarTextureSlots.isBomSentinel(it)
                    }
                    if (readableAssetId != null) {
                        session.fetchAssetText(readableAssetId, assetType = 10)
                    } else {
                        session.fetchTaskAssetText(
                            taskId = taskId,
                            itemId = script.itemId,
                            assetType = 10,
                            ownerId = script.ownerId,
                            assetId = script.assetId,
                        )
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: InsufficientTransferPermissionsException) {
                    results[index] = BulkScriptRecompileItemResult(
                        itemId = script.itemId,
                        itemName = script.name,
                        state = BulkScriptRecompileItemState.SKIPPED,
                        target = target,
                        skipReason = BulkScriptRecompileSkipReason.INSUFFICIENT_PERMISSIONS,
                    )
                    completedCount++
                    onProgress(snapshot())
                    continue
                } catch (err: Exception) {
                    if (session.state.value != ConnectionState.CONNECTED || session.circuit == null) {
                        results[index] = BulkScriptRecompileItemResult(
                            itemId = script.itemId,
                            itemName = script.name,
                            state = BulkScriptRecompileItemState.PENDING,
                            target = target,
                        )
                        val disconnectedProgress = snapshot(cancelled = true)
                        onProgress(disconnectedProgress)
                        return disconnectedProgress
                    }
                    results[index] = BulkScriptRecompileItemResult(
                        itemId = script.itemId,
                        itemName = script.name,
                        state = BulkScriptRecompileItemState.FAILED,
                        target = target,
                        detailMessage = err.message?.takeIf(String::isNotBlank),
                    )
                    completedCount++
                    onProgress(snapshot())
                    continue
                }

                currentCoroutineContext().ensureActive()
                val effectiveSource = if (target.language == ScriptLanguage.LSL) {
                    LslUnprocessedBlockCodec.decode(source).unprocessedSource
                } else {
                    source
                }
                val detectedLanguage = ScriptLanguageDetector.detectSourceLanguage(
                    source = effectiveSource,
                    scriptName = script.name,
                )
                if (detectedLanguage != target.language) {
                    results[index] = BulkScriptRecompileItemResult(
                        itemId = script.itemId,
                        itemName = script.name,
                        state = BulkScriptRecompileItemState.SKIPPED,
                        target = target,
                        skipReason = BulkScriptRecompileSkipReason.LANGUAGE_MISMATCH,
                    )
                    completedCount++
                    onProgress(snapshot())
                    continue
                }

                val preserveRunning = session.scriptRunningStates.value[taskId to script.itemId]?.running ?: true
                try {
                    val compileResult = session.saveTaskScript(
                        taskId = taskId,
                        itemId = script.itemId,
                        source = effectiveSource,
                        target = target,
                        running = preserveRunning,
                        scriptName = script.name,
                        preprocess = target.language == ScriptLanguage.LSL,
                        experienceId = boundExperienceId,
                    )
                    results[index] = if (compileResult.compiled) {
                        BulkScriptRecompileItemResult(
                            itemId = script.itemId,
                            itemName = script.name,
                            state = BulkScriptRecompileItemState.COMPILED,
                            target = target,
                        )
                    } else {
                        BulkScriptRecompileItemResult(
                            itemId = script.itemId,
                            itemName = script.name,
                            state = BulkScriptRecompileItemState.FAILED,
                            target = target,
                            errors = compileResult.errors,
                        )
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: IllegalArgumentException) {
                    results[index] = BulkScriptRecompileItemResult(
                        itemId = script.itemId,
                        itemName = script.name,
                        state = BulkScriptRecompileItemState.SKIPPED,
                        target = target,
                        skipReason = BulkScriptRecompileSkipReason.NO_MODIFY_PERMISSION,
                    )
                } catch (err: Exception) {
                    if (session.state.value != ConnectionState.CONNECTED || session.circuit == null) {
                        results[index] = BulkScriptRecompileItemResult(
                            itemId = script.itemId,
                            itemName = script.name,
                            state = BulkScriptRecompileItemState.PENDING,
                            target = target,
                        )
                        val disconnectedProgress = snapshot(cancelled = true)
                        onProgress(disconnectedProgress)
                        return disconnectedProgress
                    }
                    results[index] = BulkScriptRecompileItemResult(
                        itemId = script.itemId,
                        itemName = script.name,
                        state = BulkScriptRecompileItemState.FAILED,
                        target = target,
                        detailMessage = err.message?.takeIf(String::isNotBlank),
                    )
                }
                completedCount++
                onProgress(snapshot())
            }
        } catch (ce: CancellationException) {
            for (idx in results.indices) {
                if (results[idx].state == BulkScriptRecompileItemState.COMPILING) {
                    results[idx] = results[idx].copy(state = BulkScriptRecompileItemState.PENDING)
                }
            }
            onProgress(snapshot(cancelled = true))
            throw ce
        }

        val finalProgress = snapshot()
        onProgress(finalProgress)
        return finalProgress
    }
}
