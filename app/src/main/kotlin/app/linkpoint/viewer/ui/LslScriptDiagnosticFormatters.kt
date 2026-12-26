package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import app.linkpoint.core.lsl.LslPreprocessorDiagnostic
import app.linkpoint.core.lsl.LslPreprocessorDiagnosticCode
import app.linkpoint.core.lsl.LslPreprocessorDiagnosticSeverity
import app.linkpoint.core.script.ScriptLintDiagnostic
import app.linkpoint.core.script.ScriptLintReason
import app.linkpoint.core.script.ScriptLintSeverity
import app.linkpoint.viewer.R

internal fun formatScriptLintDiagnostic(
    context: Context,
    diagnostic: ScriptLintDiagnostic,
): String {
    val severityTag = when (diagnostic.severity) {
        ScriptLintSeverity.ERROR -> context.getString(R.string.world_lsl_script_editor_lint_severity_error)
        ScriptLintSeverity.WARNING -> context.getString(R.string.world_lsl_script_editor_lint_severity_warning)
    }
    val message = when (val reason = diagnostic.reason) {
        ScriptLintReason.UnterminatedLslBlockComment ->
            context.getString(R.string.world_lsl_script_editor_lint_unterminated_lsl_comment)

        ScriptLintReason.UnterminatedSluaBlockComment ->
            context.getString(R.string.world_lsl_script_editor_lint_unterminated_slua_comment)

        ScriptLintReason.UnterminatedMultiLineString ->
            context.getString(R.string.world_lsl_script_editor_lint_unterminated_multiline_string)

        ScriptLintReason.UnterminatedString ->
            context.getString(R.string.world_lsl_script_editor_lint_unterminated_string)

        is ScriptLintReason.UnexpectedClosingDelimiter ->
            context.getString(
                R.string.world_lsl_script_editor_lint_unexpected_closing_delimiter,
                reason.closer.toString(),
                reason.expectedOpener.toString(),
            )

        is ScriptLintReason.MismatchedClosingDelimiter ->
            context.getString(
                R.string.world_lsl_script_editor_lint_mismatched_closing_delimiter,
                reason.closer.toString(),
                reason.expectedCloser.toString(),
                reason.opener.toString(),
                reason.openerLine,
            )

        is ScriptLintReason.UnclosedDelimiter ->
            context.getString(
                R.string.world_lsl_script_editor_lint_unclosed_delimiter,
                reason.opener.toString(),
                reason.expectedCloser.toString(),
            )

        is ScriptLintReason.UnknownLslFunction ->
            context.getString(
                R.string.world_lsl_script_editor_lint_unknown_lsl_function,
                reason.functionName,
            )

        is ScriptLintReason.UnknownSluaFunction ->
            context.getString(
                R.string.world_lsl_script_editor_lint_unknown_slua_function,
                reason.functionName,
            )

        is ScriptLintReason.WrongArgCount ->
            context.resources.getQuantityString(
                R.plurals.world_lsl_script_editor_lint_wrong_arg_count,
                reason.expectedArgs,
                reason.functionName,
                reason.expectedArgs,
                reason.actualArgs,
                reason.signature,
            )

        ScriptLintReason.MissingSemicolon ->
            context.getString(R.string.world_lsl_script_editor_lint_missing_semicolon)

        ScriptLintReason.SluaUnexpectedUntil ->
            context.getString(R.string.world_lsl_script_editor_lint_slua_unexpected_until)

        ScriptLintReason.SluaUnexpectedEnd ->
            context.getString(R.string.world_lsl_script_editor_lint_slua_unexpected_end)

        is ScriptLintReason.SluaRepeatClosedWithEnd ->
            context.getString(
                R.string.world_lsl_script_editor_lint_slua_repeat_closed_with_end,
                reason.repeatLine,
            )

        is ScriptLintReason.SluaUnclosedBlock ->
            context.getString(
                R.string.world_lsl_script_editor_lint_slua_unclosed_block,
                reason.opener,
                reason.expectedCloser,
            )
    }
    return "(${diagnostic.line}, ${diagnostic.column}) : $severityTag : $message"
}

internal fun formatLslPreprocessorDiagnostic(
    context: Context,
    diagnostic: LslPreprocessorDiagnostic,
): String {
    val prefix = when (diagnostic.severity) {
        LslPreprocessorDiagnosticSeverity.ERROR ->
            context.getString(R.string.world_lsl_preproc_severity_error)

        LslPreprocessorDiagnosticSeverity.WARNING ->
            context.getString(R.string.world_lsl_preproc_severity_warning)
    }
    val arg0 = diagnostic.args.getOrNull(0).orEmpty()
    val arg1 = diagnostic.args.getOrNull(1).orEmpty()
    val arg2 = diagnostic.args.getOrNull(2).orEmpty()
    val message = when (diagnostic.code) {
        LslPreprocessorDiagnosticCode.UNTERMINATED_CONDITIONAL ->
            context.getString(R.string.world_lsl_preproc_diag_unterminated_conditional)

        LslPreprocessorDiagnosticCode.EXPECTED_MACRO_NAME_AFTER_IFDEF ->
            context.getString(R.string.world_lsl_preproc_diag_expected_macro_name_after_ifdef)

        LslPreprocessorDiagnosticCode.EXPECTED_MACRO_NAME_AFTER_IFNDEF ->
            context.getString(R.string.world_lsl_preproc_diag_expected_macro_name_after_ifndef)

        LslPreprocessorDiagnosticCode.UNEXPECTED_ELIF ->
            context.getString(R.string.world_lsl_preproc_diag_unexpected_elif)

        LslPreprocessorDiagnosticCode.ELIF_AFTER_ELSE ->
            context.getString(R.string.world_lsl_preproc_diag_elif_after_else)

        LslPreprocessorDiagnosticCode.UNEXPECTED_ELSE ->
            context.getString(R.string.world_lsl_preproc_diag_unexpected_else)

        LslPreprocessorDiagnosticCode.DUPLICATE_ELSE ->
            context.getString(R.string.world_lsl_preproc_diag_duplicate_else)

        LslPreprocessorDiagnosticCode.UNEXPECTED_ENDIF ->
            context.getString(R.string.world_lsl_preproc_diag_unexpected_endif)

        LslPreprocessorDiagnosticCode.EXPECTED_MACRO_NAME_AFTER_UNDEF ->
            context.getString(R.string.world_lsl_preproc_diag_expected_macro_name_after_undef)

        LslPreprocessorDiagnosticCode.WARNING_DIRECTIVE ->
            arg0.ifEmpty { context.getString(R.string.world_lsl_preproc_diag_warning_directive_empty) }

        LslPreprocessorDiagnosticCode.ERROR_DIRECTIVE ->
            arg0.ifEmpty { context.getString(R.string.world_lsl_preproc_diag_error_directive_empty) }

        LslPreprocessorDiagnosticCode.UNKNOWN_DIRECTIVE ->
            context.getString(R.string.world_lsl_preproc_diag_unknown_directive, arg0)

        LslPreprocessorDiagnosticCode.INVALID_DEFINE_DIRECTIVE ->
            context.getString(R.string.world_lsl_preproc_diag_invalid_define_directive)

        LslPreprocessorDiagnosticCode.UNTERMINATED_MACRO_PARAM_LIST ->
            context.getString(R.string.world_lsl_preproc_diag_unterminated_macro_param_list, arg0)

        LslPreprocessorDiagnosticCode.INVALID_MACRO_PARAM ->
            context.getString(R.string.world_lsl_preproc_diag_invalid_macro_param, arg0)

        LslPreprocessorDiagnosticCode.INVALID_INCLUDE_SYNTAX ->
            context.getString(R.string.world_lsl_preproc_diag_invalid_include_syntax)

        LslPreprocessorDiagnosticCode.CIRCULAR_INCLUDE ->
            context.getString(R.string.world_lsl_preproc_diag_circular_include, arg0)

        LslPreprocessorDiagnosticCode.MAX_INCLUDE_DEPTH_EXCEEDED ->
            context.getString(
                R.string.world_lsl_preproc_diag_max_include_depth_exceeded,
                arg0.toIntOrNull() ?: 0,
                arg1,
            )

        LslPreprocessorDiagnosticCode.INCLUDE_NOT_FOUND ->
            context.getString(R.string.world_lsl_preproc_diag_include_not_found, arg0)

        LslPreprocessorDiagnosticCode.INCLUDE_NOT_FOUND_WITH_LOCATIONS ->
            context.getString(
                R.string.world_lsl_preproc_diag_include_not_found_with_locations,
                arg0,
                arg1,
            )

        LslPreprocessorDiagnosticCode.INCLUDE_LOAD_FAILED ->
            context.getString(
                R.string.world_lsl_preproc_diag_include_load_failed,
                arg0,
                arg1,
            )

        LslPreprocessorDiagnosticCode.MACRO_ARG_COUNT_MISMATCH -> {
            val expectedCount = arg1.toIntOrNull() ?: 0
            val actualCount = arg2.toIntOrNull() ?: 0
            context.resources.getQuantityString(
                R.plurals.world_lsl_preproc_diag_macro_arg_count_mismatch,
                expectedCount,
                arg0,
                expectedCount,
                actualCount,
            )
        }

        LslPreprocessorDiagnosticCode.EMPTY_IF_EXPRESSION ->
            context.getString(R.string.world_lsl_preproc_diag_empty_if_expression)

        LslPreprocessorDiagnosticCode.IF_EXPR_UNEXPECTED_TOKEN ->
            context.getString(R.string.world_lsl_preproc_diag_if_expr_unexpected_token, arg0)

        LslPreprocessorDiagnosticCode.IF_EXPR_EXPECTED_TERNARY_COLON ->
            context.getString(R.string.world_lsl_preproc_diag_if_expr_expected_ternary_colon)

        LslPreprocessorDiagnosticCode.IF_EXPR_DIVISION_BY_ZERO ->
            context.getString(R.string.world_lsl_preproc_diag_if_expr_division_by_zero)

        LslPreprocessorDiagnosticCode.IF_EXPR_MODULO_BY_ZERO ->
            context.getString(R.string.world_lsl_preproc_diag_if_expr_modulo_by_zero)

        LslPreprocessorDiagnosticCode.IF_EXPR_MISSING_CLOSING_PAREN ->
            context.getString(R.string.world_lsl_preproc_diag_if_expr_missing_closing_paren)

        LslPreprocessorDiagnosticCode.IF_EXPR_INVALID_HEX_LITERAL ->
            context.getString(R.string.world_lsl_preproc_diag_if_expr_invalid_hex_literal, arg0)

        LslPreprocessorDiagnosticCode.IF_EXPR_INVALID_INT_LITERAL ->
            context.getString(R.string.world_lsl_preproc_diag_if_expr_invalid_int_literal, arg0)

        LslPreprocessorDiagnosticCode.IF_EXPR_EXPECTED_EXPRESSION ->
            context.getString(R.string.world_lsl_preproc_diag_if_expr_expected_expression)

        LslPreprocessorDiagnosticCode.EXPANSION_CHAR_BUDGET_EXCEEDED ->
            context.getString(
                R.string.world_lsl_preproc_diag_expansion_char_budget_exceeded,
                arg0.toLongOrNull() ?: 0L,
            )

        LslPreprocessorDiagnosticCode.MAX_MACRO_EXPANSIONS_EXCEEDED ->
            context.getString(
                R.string.world_lsl_preproc_diag_max_macro_expansions_exceeded,
                arg0.toIntOrNull() ?: 0,
                arg1,
            )

        LslPreprocessorDiagnosticCode.MAX_INCLUDE_EXPANSIONS_EXCEEDED ->
            context.getString(
                R.string.world_lsl_preproc_diag_max_include_expansions_exceeded,
                arg0.toIntOrNull() ?: 0,
                arg1,
            )

        LslPreprocessorDiagnosticCode.SWITCH_UNTERMINATED_EXPRESSION ->
            context.getString(R.string.world_lsl_preproc_diag_switch_unterminated_expression)

        LslPreprocessorDiagnosticCode.SWITCH_EXPECTED_OPEN_BRACE ->
            context.getString(R.string.world_lsl_preproc_diag_switch_expected_open_brace, arg0)

        LslPreprocessorDiagnosticCode.SWITCH_UNTERMINATED_BLOCK ->
            context.getString(R.string.world_lsl_preproc_diag_switch_unterminated_block)

        LslPreprocessorDiagnosticCode.SWITCH_DUPLICATE_DEFAULT ->
            context.getString(R.string.world_lsl_preproc_diag_switch_duplicate_default, arg0)

        LslPreprocessorDiagnosticCode.OUTPUT_SIZE_LIMIT_EXCEEDED -> {
            val count = arg0.toIntOrNull() ?: 0
            val limit = arg1.toIntOrNull() ?: 0
            context.resources.getQuantityString(
                R.plurals.world_lsl_preproc_diag_output_size_limit_exceeded,
                count,
                count,
                limit,
            )
        }
    }
    val fileSuffix = diagnostic.file?.takeIf(String::isNotBlank)?.let { " [$it]" }.orEmpty()
    val line = diagnostic.line
    return if (line != null && line > 0) {
        val safeCol = (diagnostic.col ?: 1).coerceAtLeast(1)
        "($line, $safeCol) : $prefix$fileSuffix: $message"
    } else {
        "$prefix$fileSuffix: $message"
    }
}
