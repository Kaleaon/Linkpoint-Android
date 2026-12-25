package app.linkpoint.core.lsl

import java.util.UUID

/**
 * Configuration flags for the Firestorm-compatible LSL preprocessor pipeline.
 */
data class LslPreprocessorConfig(
    val enabled: Boolean = false,
    val optimizerEnabled: Boolean = false,
    val switchStatementEnabled: Boolean = false,
    val lazyListsEnabled: Boolean = false,
    val localIncludeFolderUri: String? = null,
    val maxIncludeDepth: Int = DEFAULT_MAX_INCLUDE_DEPTH,
    val maxOutputBytes: Int = DEFAULT_MAX_OUTPUT_BYTES,
) {
    fun sanitized(): LslPreprocessorConfig = copy(
        localIncludeFolderUri = localIncludeFolderUri?.trim()?.takeIf(String::isNotEmpty),
        maxIncludeDepth = maxIncludeDepth.coerceIn(1, 64),
        maxOutputBytes = maxOutputBytes.coerceAtLeast(1024),
    )

    companion object {
        const val DEFAULT_MAX_INCLUDE_DEPTH: Int = 16

        /** Second Life script upload budget: 64 KiB UTF-8. */
        const val DEFAULT_MAX_OUTPUT_BYTES: Int = 65_536
    }
}

/**
 * Metadata context injected into Firestorm predefined macros (`__AGENTID__`, `__AGENTNAME__`,
 * `__ASSETID__`, `__SHORTFILE__`, `__UNIXTIME__`, `__FILE__`, `__LINE__`).
 */
data class LslPreprocessorContext(
    val scriptName: String = "script.lsl",
    val assetId: UUID? = null,
    val agentId: UUID? = null,
    val agentName: String? = null,
    val unixTimeSeconds: Long = System.currentTimeMillis() / 1000L,
)

enum class LslPreprocessorDiagnosticSeverity {
    WARNING,
    ERROR,
}

/**
 * Typed diagnostic code emitted by the LSL preprocessor so UI layers can localize messages
 * from Android string resources while `:core` stays pure Kotlin.
 */
enum class LslPreprocessorDiagnosticCode {
    UNTERMINATED_CONDITIONAL,
    EXPECTED_MACRO_NAME_AFTER_IFDEF,
    EXPECTED_MACRO_NAME_AFTER_IFNDEF,
    UNEXPECTED_ELIF,
    ELIF_AFTER_ELSE,
    UNEXPECTED_ELSE,
    DUPLICATE_ELSE,
    UNEXPECTED_ENDIF,
    EXPECTED_MACRO_NAME_AFTER_UNDEF,
    WARNING_DIRECTIVE,
    ERROR_DIRECTIVE,
    UNKNOWN_DIRECTIVE,
    INVALID_DEFINE_DIRECTIVE,
    UNTERMINATED_MACRO_PARAM_LIST,
    INVALID_MACRO_PARAM,
    INVALID_INCLUDE_SYNTAX,
    CIRCULAR_INCLUDE,
    MAX_INCLUDE_DEPTH_EXCEEDED,
    INCLUDE_NOT_FOUND,
    INCLUDE_NOT_FOUND_WITH_LOCATIONS,
    INCLUDE_LOAD_FAILED,
    MACRO_ARG_COUNT_MISMATCH,
    EMPTY_IF_EXPRESSION,
    IF_EXPR_UNEXPECTED_TOKEN,
    IF_EXPR_EXPECTED_TERNARY_COLON,
    IF_EXPR_DIVISION_BY_ZERO,
    IF_EXPR_MODULO_BY_ZERO,
    IF_EXPR_MISSING_CLOSING_PAREN,
    IF_EXPR_INVALID_HEX_LITERAL,
    IF_EXPR_INVALID_INT_LITERAL,
    IF_EXPR_EXPECTED_EXPRESSION,
    EXPANSION_CHAR_BUDGET_EXCEEDED,
    MAX_MACRO_EXPANSIONS_EXCEEDED,
    MAX_INCLUDE_EXPANSIONS_EXCEEDED,
    SWITCH_UNTERMINATED_EXPRESSION,
    SWITCH_EXPECTED_OPEN_BRACE,
    SWITCH_UNTERMINATED_BLOCK,
    SWITCH_DUPLICATE_DEFAULT,
    OUTPUT_SIZE_LIMIT_EXCEEDED,
}

/**
 * Diagnostic emitted during preprocessing, mapped to a 1-based source line when available.
 */
data class LslPreprocessorDiagnostic(
    val severity: LslPreprocessorDiagnosticSeverity,
    val message: String,
    val line: Int? = null,
    val col: Int? = null,
    val file: String? = null,
    val code: LslPreprocessorDiagnosticCode,
    val args: List<String> = emptyList(),
) {
    /**
     * Format as `(line, col) : ...` when line metadata is present so `LslScriptEditorLogic`
     * can parse and jump directly to the offending source line.
     */
    fun formatForCompilerBanner(): String {
        val prefix = when (severity) {
            LslPreprocessorDiagnosticSeverity.ERROR -> "Preprocessor error"
            LslPreprocessorDiagnosticSeverity.WARNING -> "Preprocessor warning"
        }
        val fileSuffix = file?.takeIf(String::isNotBlank)?.let { " [$it]" }.orEmpty()
        return if (line != null && line > 0) {
            val safeCol = (col ?: 1).coerceAtLeast(1)
            "($line, $safeCol) : $prefix$fileSuffix: $message"
        } else {
            "$prefix$fileSuffix: $message"
        }
    }
}

/** Result of attempting to resolve a single `#include` target. */
sealed class LslIncludeResult {
    data class Found(
        val content: String,
        val resolvedLabel: String,
    ) : LslIncludeResult()

    data class NotFound(
        val searchedLocations: List<String> = emptyList(),
    ) : LslIncludeResult()

    data class Error(
        val message: String,
    ) : LslIncludeResult()
}

/** Resolves `#include "name"` targets from agent inventory or optional local storage. */
fun interface LslIncludeResolver {
    suspend fun resolveInclude(name: String): LslIncludeResult

    companion object {
        val EMPTY: LslIncludeResolver = LslIncludeResolver { LslIncludeResult.NotFound() }
    }
}

/** Result of decoding a Firestorm `//start_unprocessed_text` wrapper. */
data class DecodedLslScript(
    val unprocessedSource: String,
    val hasUnprocessedBlock: Boolean,
)

/** Full output of a single [LslPreprocessor.preprocess] invocation. */
data class LslPreprocessorResult(
    val unprocessedSource: String,
    val preprocessedCode: String,
    val encodedOutput: String,
    val diagnostics: List<LslPreprocessorDiagnostic>,
    val resolvedIncludes: List<String>,
    val strippedDeclarationsCount: Int,
    val outputBytes: Int,
    val maxOutputBytes: Int,
) {
    val errors: List<LslPreprocessorDiagnostic>
        get() = diagnostics.filter { it.severity == LslPreprocessorDiagnosticSeverity.ERROR }

    val warnings: List<LslPreprocessorDiagnostic>
        get() = diagnostics.filter { it.severity == LslPreprocessorDiagnosticSeverity.WARNING }

    val hasErrors: Boolean
        get() = diagnostics.any { it.severity == LslPreprocessorDiagnosticSeverity.ERROR }
}
