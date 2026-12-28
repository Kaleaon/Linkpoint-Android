package app.linkpoint.core.model

import java.util.UUID

/**
 * Heuristic source-language detector shared between the script editor and bulk script recompile
 * queue to avoid compiling LSL scripts as SLua or SLua scripts as LSL/Mono.
 */
object ScriptLanguageDetector {
    fun detectSourceLanguage(source: String, scriptName: String = ""): ScriptLanguage {
        val lowerName = scriptName.lowercase()
        val hasSluaExt = lowerName.endsWith(".luau") || lowerName.endsWith(".slua")
        val hasLslExt = lowerName.endsWith(".lsl")
        if (hasLslExt) return ScriptLanguage.LSL
        val looksLikeSlua = hasSluaExt || (
            !source.contains("state_entry") &&
                (
                    source.contains("ll.") ||
                        source.contains("LLEvents.") ||
                        source.contains("LLTimers.") ||
                        (source.contains("local ") && source.contains("end"))
                    )
            )
        return if (looksLikeSlua) ScriptLanguage.SLUA else ScriptLanguage.LSL
    }
}

/** Per-script execution state inside a sequential bulk script recompile queue. */
enum class BulkScriptRecompileItemState {
    PENDING,
    COMPILING,
    COMPILED,
    SKIPPED,
    FAILED,
}

/** Reason a script was skipped during a sequential bulk script recompile queue. */
enum class BulkScriptRecompileSkipReason {
    NO_MODIFY_PERMISSION,
    INSUFFICIENT_PERMISSIONS,
    LANGUAGE_MISMATCH,
    EXPERIENCE_UNAUTHORIZED,
}

/** Per-script status entry emitted by [app.linkpoint.core.ViewerSession.recompileTaskScripts]. */
data class BulkScriptRecompileItemResult(
    val itemId: UUID,
    val itemName: String,
    val state: BulkScriptRecompileItemState,
    val target: ScriptTarget,
    val skipReason: BulkScriptRecompileSkipReason? = null,
    val errors: List<String> = emptyList(),
    val detailMessage: String? = null,
)

/** Progress snapshot emitted for each step of a sequential bulk script recompile run. */
data class BulkScriptRecompileProgress(
    val taskId: UUID,
    val target: ScriptTarget,
    val totalCount: Int,
    val completedCount: Int,
    val currentIndex: Int? = null,
    val currentItemId: UUID? = null,
    val currentItemName: String? = null,
    val results: List<BulkScriptRecompileItemResult>,
    val cancelled: Boolean = false,
) {
    val compiledCount: Int get() = results.count { it.state == BulkScriptRecompileItemState.COMPILED }
    val skippedCount: Int get() = results.count { it.state == BulkScriptRecompileItemState.SKIPPED }
    val failedCount: Int get() = results.count { it.state == BulkScriptRecompileItemState.FAILED }
    val isFinished: Boolean get() = cancelled || completedCount >= totalCount
}
