package app.linkpoint.core.lsl

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Pure-Kotlin Firestorm-compatible LSL preprocessor pipeline.
 *
 * Stages:
 * 1. Decode any existing `//start_unprocessed_text` block so re-preprocessing is idempotent.
 * 2. Run `#include`, `#define`/`#undef`, `#ifdef`/`#ifndef`/`#if`/`#elif`/`#else`/`#endif`,
 *    `#warning`/`#error`, and predefined Firestorm macro expansion.
 * 3. Lower lazy-list syntax (`list[idx]`, `list[idx] = val`) if enabled.
 * 4. Lower `switch()` statements if enabled.
 * 5. Strip dead top-level globals and user functions if enabled.
 * 6. Wrap in Firestorm `//start_unprocessed_text` / `//end_unprocessed_text` envelope and
 *    enforce Second Life's 64 KiB (`65_536` UTF-8 bytes) upload budget.
 */
object LslPreprocessor {
    suspend fun preprocess(
        source: String,
        config: LslPreprocessorConfig,
        context: LslPreprocessorContext = LslPreprocessorContext(),
        includeResolver: LslIncludeResolver = LslIncludeResolver.EMPTY,
    ): LslPreprocessorResult {
        val cleanConfig = config.sanitized()
        val decoded = LslUnprocessedBlockCodec.decode(source)
        val unprocessedSource = decoded.unprocessedSource

        if (!cleanConfig.enabled) {
            val bytes = unprocessedSource.toByteArray(Charsets.UTF_8).size
            return LslPreprocessorResult(
                unprocessedSource = unprocessedSource,
                preprocessedCode = unprocessedSource,
                encodedOutput = unprocessedSource,
                diagnostics = emptyList(),
                resolvedIncludes = emptyList(),
                strippedDeclarationsCount = 0,
                outputBytes = bytes,
                maxOutputBytes = cleanConfig.maxOutputBytes,
            )
        }

        currentCoroutineContext().ensureActive()
        val macroEngine = LslMacroPreprocessor(
            config = cleanConfig,
            context = context,
            includeResolver = includeResolver,
        )
        val expanded = macroEngine.expand(unprocessedSource)
        val diagnostics = ArrayList(expanded.diagnostics)
        var code = expanded.text

        var strippedCount = 0
        if (!expanded.aborted) {
            currentCoroutineContext().ensureActive()
            if (cleanConfig.lazyListsEnabled) {
                code = LslLazyListLowerer.lower(code)
            }

            currentCoroutineContext().ensureActive()
            if (cleanConfig.switchStatementEnabled) {
                code = LslSwitchLowerer.lower(code, diagnostics)
            }

            currentCoroutineContext().ensureActive()
            if (cleanConfig.optimizerEnabled) {
                val opt = LslDeadCodeOptimizer.optimize(code)
                code = opt.text
                strippedCount = opt.strippedCount
            }
        }

        val encoded = LslUnprocessedBlockCodec.encode(
            unprocessedSource = unprocessedSource,
            preprocessedCode = code,
        )
        val encodedBytes = encoded.toByteArray(Charsets.UTF_8).size
        if (!expanded.aborted && encodedBytes > cleanConfig.maxOutputBytes) {
            diagnostics.add(
                LslPreprocessorDiagnostic(
                    severity = LslPreprocessorDiagnosticSeverity.ERROR,
                    message = "Preprocessed script size ($encodedBytes bytes) exceeds the ${cleanConfig.maxOutputBytes}-byte (64 KiB) upload limit",
                    line = 1,
                    col = 1,
                    file = context.scriptName,
                    code = LslPreprocessorDiagnosticCode.OUTPUT_SIZE_LIMIT_EXCEEDED,
                    args = listOf(encodedBytes.toString(), cleanConfig.maxOutputBytes.toString()),
                ),
            )
        }

        return LslPreprocessorResult(
            unprocessedSource = unprocessedSource,
            preprocessedCode = code,
            encodedOutput = encoded,
            diagnostics = diagnostics.toList(),
            resolvedIncludes = expanded.resolvedIncludes,
            strippedDeclarationsCount = strippedCount,
            outputBytes = encodedBytes,
            maxOutputBytes = cleanConfig.maxOutputBytes,
        )
    }
}
