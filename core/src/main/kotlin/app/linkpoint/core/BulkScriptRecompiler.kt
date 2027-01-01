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
import app.linkpoint.core.util.DEFAULT_ASSET_BATCH_CONCURRENCY
import app.linkpoint.core.util.mapBoundedParallel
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
 * Internal non-[CancellationException] signal thrown by a worker coroutine when the simulator
 * disconnects mid-run so [mapBoundedParallel]'s structured `coroutineScope` immediately cancels
 * all sibling workers.
 */
private class SimulatorDisconnectedException : Exception("Simulator disconnected during bulk script recompilation")

/**
 * Bounded-parallel bulk script recompilation runner for in-world objects, mirroring Firestorm's
 * `LLFloaterCompileQueue`.
 */
internal object BulkScriptRecompiler {

    suspend fun recompileTaskScripts(
        session: ViewerSession,
        taskId: UUID,
        scripts: List<TaskInventoryItem>,
        target: ScriptTarget,
        propertiesLookup: () -> ObjectPropertiesInfo?,
        maxConcurrency: Int = DEFAULT_ASSET_BATCH_CONCURRENCY,
        onProgress: (BulkScriptRecompileProgress) -> Unit = {},
    ): BulkScriptRecompileProgress {
        require(maxConcurrency >= 1) { "maxConcurrency must be >= 1 (was $maxConcurrency)" }
        val progressLock = Any()
        val results = scripts.mapTo(ArrayList(scripts.size)) { script ->
            BulkScriptRecompileItemResult(
                itemId = script.itemId,
                itemName = script.name,
                state = BulkScriptRecompileItemState.PENDING,
                target = target,
            )
        }
        var completedCount = 0
        var disconnected = false

        fun isSessionDisconnected(): Boolean = session.state.value != ConnectionState.CONNECTED || session.circuit == null

        fun snapshotLocked(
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

        fun resetCompilingToPendingLocked() {
            for (idx in results.indices) {
                if (results[idx].state == BulkScriptRecompileItemState.COMPILING) {
                    results[idx] = results[idx].copy(state = BulkScriptRecompileItemState.PENDING)
                }
            }
        }

        fun abortOnDisconnect(): Nothing {
            synchronized(progressLock) {
                disconnected = true
            }
            throw SimulatorDisconnectedException()
        }

        fun emitCompiling(index: Int, script: TaskInventoryItem) {
            synchronized(progressLock) {
                if (disconnected) throw SimulatorDisconnectedException()
                results[index] = BulkScriptRecompileItemResult(
                    itemId = script.itemId,
                    itemName = script.name,
                    state = BulkScriptRecompileItemState.COMPILING,
                    target = target,
                )
                onProgress(snapshotLocked(currentIndex = index))
            }
        }

        fun emitTerminal(index: Int, result: BulkScriptRecompileItemResult) {
            synchronized(progressLock) {
                if (disconnected) throw SimulatorDisconnectedException()
                results[index] = result
                completedCount++
                onProgress(snapshotLocked())
            }
        }

        if (scripts.isEmpty()) {
            val emptyProgress = synchronized(progressLock) {
                val progress = snapshotLocked()
                onProgress(progress)
                progress
            }
            return emptyProgress
        }

        synchronized(progressLock) {
            onProgress(snapshotLocked())
        }
        val hasMetadataCap = !session.capabilities.value["GetMetadata"].isNullOrBlank()
        val hasCreatorExperiencesCap = !session.capabilities.value["GetCreatorExperiences"].isNullOrBlank()
        val authorizedExperienceIds: Set<UUID>? = if (hasMetadataCap && hasCreatorExperiencesCap) {
            session.fetchCreatorExperiences()
                .getOrNull()
                ?.mapTo(HashSet()) { it.experienceId }
        } else {
            null
        }
        val parentContext = currentCoroutineContext()
        try {
            val _ = mapBoundedParallel(
                items = scripts,
                maxConcurrency = maxConcurrency,
            ) { index, script ->
                parentContext.ensureActive()
                currentCoroutineContext().ensureActive()
                if (isSessionDisconnected()) {
                    abortOnDisconnect()
                }

                val properties = propertiesLookup()
                if (!ObjectPermissionsLogic.canModifyTaskItem(properties, script, session.selfId, session.activeGroupId.value)) {
                    emitTerminal(
                        index,
                        BulkScriptRecompileItemResult(
                            itemId = script.itemId,
                            itemName = script.name,
                            state = BulkScriptRecompileItemState.SKIPPED,
                            target = target,
                            skipReason = BulkScriptRecompileSkipReason.NO_MODIFY_PERMISSION,
                        ),
                    )
                    return@mapBoundedParallel
                }

                emitCompiling(index, script)

                val boundExperienceId: UUID? = if (hasMetadataCap) {
                    val metadataResult = session.fetchTaskScriptExperience(taskId, script.itemId)
                    if (metadataResult.isFailure) {
                        if (isSessionDisconnected()) {
                            abortOnDisconnect()
                        }
                        emitTerminal(
                            index,
                            BulkScriptRecompileItemResult(
                                itemId = script.itemId,
                                itemName = script.name,
                                state = BulkScriptRecompileItemState.FAILED,
                                target = target,
                                detailMessage = metadataResult.exceptionOrNull()?.message?.takeIf(String::isNotBlank),
                            ),
                        )
                        return@mapBoundedParallel
                    }
                    metadataResult.getOrNull()
                } else {
                    null
                }

                if (boundExperienceId != null && (authorizedExperienceIds == null || boundExperienceId !in authorizedExperienceIds)) {
                    emitTerminal(
                        index,
                        BulkScriptRecompileItemResult(
                            itemId = script.itemId,
                            itemName = script.name,
                            state = BulkScriptRecompileItemState.SKIPPED,
                            target = target,
                            skipReason = BulkScriptRecompileSkipReason.EXPERIENCE_UNAUTHORIZED,
                        ),
                    )
                    return@mapBoundedParallel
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
                    emitTerminal(
                        index,
                        BulkScriptRecompileItemResult(
                            itemId = script.itemId,
                            itemName = script.name,
                            state = BulkScriptRecompileItemState.SKIPPED,
                            target = target,
                            skipReason = BulkScriptRecompileSkipReason.INSUFFICIENT_PERMISSIONS,
                        ),
                    )
                    return@mapBoundedParallel
                } catch (err: Exception) {
                    if (isSessionDisconnected()) {
                        abortOnDisconnect()
                    }
                    emitTerminal(
                        index,
                        BulkScriptRecompileItemResult(
                            itemId = script.itemId,
                            itemName = script.name,
                            state = BulkScriptRecompileItemState.FAILED,
                            target = target,
                            detailMessage = err.message?.takeIf(String::isNotBlank),
                        ),
                    )
                    return@mapBoundedParallel
                }

                currentCoroutineContext().ensureActive()
                val preprocessorConfig = if (target.language == ScriptLanguage.LSL) {
                    session.lslPreprocessorConfigProvider().sanitized()
                } else {
                    null
                }
                val shouldPreprocessLsl = preprocessorConfig?.enabled == true
                val effectiveSource = if (shouldPreprocessLsl) {
                    LslUnprocessedBlockCodec.decode(source).unprocessedSource
                } else {
                    source
                }
                val detectedLanguage = ScriptLanguageDetector.detectSourceLanguage(
                    source = effectiveSource,
                    scriptName = script.name,
                )
                if (detectedLanguage != target.language) {
                    emitTerminal(
                        index,
                        BulkScriptRecompileItemResult(
                            itemId = script.itemId,
                            itemName = script.name,
                            state = BulkScriptRecompileItemState.SKIPPED,
                            target = target,
                            skipReason = BulkScriptRecompileSkipReason.LANGUAGE_MISMATCH,
                        ),
                    )
                    return@mapBoundedParallel
                }

                val preserveRunning = session.scriptRunningStates.value[taskId to script.itemId]?.running ?: true
                val itemResult = try {
                    val compileResult = session.saveTaskScript(
                        taskId = taskId,
                        itemId = script.itemId,
                        source = effectiveSource,
                        target = target,
                        running = preserveRunning,
                        scriptName = script.name,
                        preprocess = shouldPreprocessLsl,
                        preprocessorConfig = preprocessorConfig,
                        experienceId = boundExperienceId,
                    )
                    if (compileResult.compiled) {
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
                    BulkScriptRecompileItemResult(
                        itemId = script.itemId,
                        itemName = script.name,
                        state = BulkScriptRecompileItemState.SKIPPED,
                        target = target,
                        skipReason = BulkScriptRecompileSkipReason.NO_MODIFY_PERMISSION,
                    )
                } catch (err: Exception) {
                    if (isSessionDisconnected()) {
                        abortOnDisconnect()
                    }
                    BulkScriptRecompileItemResult(
                        itemId = script.itemId,
                        itemName = script.name,
                        state = BulkScriptRecompileItemState.FAILED,
                        target = target,
                        detailMessage = err.message?.takeIf(String::isNotBlank),
                    )
                }
                emitTerminal(index, itemResult)
            }
        } catch (_: SimulatorDisconnectedException) {
            return synchronized(progressLock) {
                resetCompilingToPendingLocked()
                val disconnectedProgress = snapshotLocked(cancelled = true)
                onProgress(disconnectedProgress)
                disconnectedProgress
            }
        } catch (ce: CancellationException) {
            synchronized(progressLock) {
                resetCompilingToPendingLocked()
                onProgress(snapshotLocked(cancelled = true))
            }
            throw ce
        }

        return synchronized(progressLock) {
            val finalProgress = snapshotLocked()
            onProgress(finalProgress)
            finalProgress
        }
    }
}
