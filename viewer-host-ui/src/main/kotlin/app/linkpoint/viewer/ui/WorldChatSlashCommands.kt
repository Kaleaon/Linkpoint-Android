package app.linkpoint.viewer.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.error
import app.linkpoint.core.REZ_PLATFORM_DEFAULT_WIDTH_METERS
import app.linkpoint.core.REZ_PLATFORM_MAX_WIDTH_METERS
import app.linkpoint.core.REZ_PLATFORM_MIN_WIDTH_METERS
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.chat.DiceRoller
import app.linkpoint.core.chat.LocalChatCommandParser
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.RlvaNearbyFilter
import app.linkpoint.viewer.RlvaPrivacyRedactor
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.world.WorldRenderOptimization
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Parses a raw 3D local chat bar string into a simulator-ready message, chat type, and channel.
 * Standard SL `/<int> <text>` sends `<text>` on `<int>` (positive or negative channels).
 * Plain text or non-channel slash text (e.g. `/me waves`) remains on channel `0`.
 */
fun parseLocalChatCommand(
    raw: String,
    range: LocalChatRange = LocalChatRange.SAY,
): ParsedLocalChatCommand? {
    val parsed = LocalChatCommandParser.parse(raw, defaultChatType = range.chatType) ?: return null
    return ParsedLocalChatCommand(
        message = parsed.message,
        chatType = parsed.chatType,
        channel = parsed.channel,
    )
}

private val FIRESTORM_COMMAND_TOKENS = setOf(
    "gth",
    "gtp",
    "flr",
    "tp2cam",
    "tp2",
    "tph",
    "mapto",
    "dd",
    "cao",
    "clrchat",
    "calc",
    "rezplat",
)

const val DEFAULT_SLASH_COMMAND_MAX_RESULTS: Int = 8
private const val MIN_BARE_COMMAND_PREFIX_LENGTH: Int = 2

/**
 * Static metadata describing a viewer slash command or Firestorm chat bar command
 * for live autocomplete suggestions and inline syntax hints.
 */
data class ChatSlashCommandSpec(
    val token: String,
    val argsSyntax: String,
    val description: String,
    val takesArguments: Boolean,
    val supportsBareToken: Boolean,
) {
    /** Formatted command token preserving `/` when typed or required by the command. */
    fun displayToken(hasLeadingSlash: Boolean): String = if (hasLeadingSlash || !supportsBareToken) "/$token" else token

    /** Full syntax template such as `/tp <x> <y> [z]` or `gtp <x> <y> [z]`. */
    fun syntaxTemplate(hasLeadingSlash: Boolean): String {
        val cmd = displayToken(hasLeadingSlash)
        return if (argsSyntax.isEmpty()) cmd else "$cmd $argsSyntax"
    }
}

/**
 * Active slash or Firestorm command query extracted from the start of a local chat composer.
 *
 * When [isTypingArguments] is `false`, the cursor is within the command token and autocomplete
 * suggests matching commands. When [isTypingArguments] is `true`, a recognized command token
 * precedes whitespace and the strip renders an inline argument syntax hint.
 */
data class ChatSlashCommandQuery(
    val startIndex: Int,
    val endIndex: Int,
    val rawToken: String,
    val hasLeadingSlash: Boolean,
    val isTypingArguments: Boolean,
)

/** Ranked slash or Firestorm command autocomplete suggestion or inline syntax hint. */
data class ChatSlashCommandSuggestion(
    val spec: ChatSlashCommandSpec,
    val hasLeadingSlash: Boolean,
    val isArgumentHint: Boolean = false,
) {
    val displayToken: String
        get() = spec.displayToken(hasLeadingSlash)

    val argsSyntax: String
        get() = spec.argsSyntax

    val syntaxTemplate: String
        get() = spec.syntaxTemplate(hasLeadingSlash)

    val description: String
        get() = spec.description

    val takesArguments: Boolean
        get() = spec.takesArguments
}

/** Result of inserting a selected slash or Firestorm command into composer text. */
data class ChatSlashCommandReplacement(
    val text: String,
    val cursorPosition: Int,
    val suggestion: ChatSlashCommandSuggestion,
)

/**
 * Ordered catalog of built-in viewer slash commands and Firestorm chat bar commands derived from
 * [FIRESTORM_COMMAND_TOKENS] and [parseViewerSlashCommand].
 */
val CHAT_SLASH_COMMAND_CATALOG: List<ChatSlashCommandSpec> = listOf(
    ChatSlashCommandSpec(
        token = "tp",
        argsSyntax = "<x> <y> [z]",
        description = "Teleport to coords",
        takesArguments = true,
        supportsBareToken = false,
    ),
    ChatSlashCommandSpec(
        token = "tp2",
        argsSyntax = "<resident>",
        description = "Teleport to user",
        takesArguments = true,
        supportsBareToken = true,
    ),
    ChatSlashCommandSpec(
        token = "tp2cam",
        argsSyntax = "",
        description = "Teleport to camera",
        takesArguments = false,
        supportsBareToken = true,
    ),
    ChatSlashCommandSpec(
        token = "tph",
        argsSyntax = "",
        description = "Teleport home",
        takesArguments = false,
        supportsBareToken = true,
    ),
    ChatSlashCommandSpec(
        token = "gtp",
        argsSyntax = "<x> <y> [z]",
        description = "Teleport to coords",
        takesArguments = true,
        supportsBareToken = true,
    ),
    ChatSlashCommandSpec(
        token = "gth",
        argsSyntax = "<altitude>",
        description = "Teleport to altitude",
        takesArguments = true,
        supportsBareToken = true,
    ),
    ChatSlashCommandSpec(
        token = "flr",
        argsSyntax = "",
        description = "Teleport to ground",
        takesArguments = false,
        supportsBareToken = true,
    ),
    ChatSlashCommandSpec(
        token = "mapto",
        argsSyntax = "<region> [x y z]",
        description = "Teleport to region",
        takesArguments = true,
        supportsBareToken = true,
    ),
    ChatSlashCommandSpec(
        token = "lookat",
        argsSyntax = "<resident>",
        description = "Look at resident",
        takesArguments = true,
        supportsBareToken = false,
    ),
    ChatSlashCommandSpec(
        token = "follow",
        argsSyntax = "<resident>",
        description = "Follow resident",
        takesArguments = true,
        supportsBareToken = false,
    ),
    ChatSlashCommandSpec(
        token = "home",
        argsSyntax = "",
        description = "Teleport home",
        takesArguments = false,
        supportsBareToken = false,
    ),
    ChatSlashCommandSpec(
        token = "sethome",
        argsSyntax = "",
        description = "Set home here",
        takesArguments = false,
        supportsBareToken = false,
    ),
    ChatSlashCommandSpec(
        token = "landmark",
        argsSyntax = "[name]",
        description = "Create landmark here",
        takesArguments = true,
        supportsBareToken = false,
    ),
    ChatSlashCommandSpec(
        token = "lm",
        argsSyntax = "[name]",
        description = "Create landmark here",
        takesArguments = true,
        supportsBareToken = false,
    ),
    ChatSlashCommandSpec(
        token = "dd",
        argsSyntax = "<meters>",
        description = "Set draw distance",
        takesArguments = true,
        supportsBareToken = true,
    ),
    ChatSlashCommandSpec(
        token = "cao",
        argsSyntax = "<on|off|toggle>",
        description = "Client AO mode",
        takesArguments = true,
        supportsBareToken = true,
    ),
    ChatSlashCommandSpec(
        token = "calc",
        argsSyntax = "<expression>",
        description = "Evaluate math",
        takesArguments = true,
        supportsBareToken = true,
    ),
    ChatSlashCommandSpec(
        token = "roll",
        argsSyntax = "[private] <NdS[+/-M]>",
        description = "Roll dice",
        takesArguments = true,
        supportsBareToken = false,
    ),
    ChatSlashCommandSpec(
        token = "rezplat",
        argsSyntax = "[0.01-64]",
        description = "Rez platform",
        takesArguments = true,
        supportsBareToken = true,
    ),
    ChatSlashCommandSpec(
        token = "clrchat",
        argsSyntax = "",
        description = "Clear local chat",
        takesArguments = false,
        supportsBareToken = true,
    ),
    ChatSlashCommandSpec(
        token = "stop",
        argsSyntax = "",
        description = "Stop autopilot",
        takesArguments = false,
        supportsBareToken = false,
    ),
    ChatSlashCommandSpec(
        token = "me",
        argsSyntax = "<action>",
        description = "Emote action",
        takesArguments = true,
        supportsBareToken = false,
    ),
    ChatSlashCommandSpec(
        token = "shout",
        argsSyntax = "<message>",
        description = "Shout in local chat",
        takesArguments = true,
        supportsBareToken = false,
    ),
    ChatSlashCommandSpec(
        token = "whisper",
        argsSyntax = "<message>",
        description = "Whisper in local chat",
        takesArguments = true,
        supportsBareToken = false,
    ),
    ChatSlashCommandSpec(
        token = "say",
        argsSyntax = "<message>",
        description = "Say in local chat",
        takesArguments = true,
        supportsBareToken = false,
    ),
    ChatSlashCommandSpec(
        token = "teleport",
        argsSyntax = "<region/x/y/z>",
        description = "Teleport to destination",
        takesArguments = true,
        supportsBareToken = false,
    ),
)

private val CHAT_SLASH_COMMAND_BY_TOKEN: Map<String, ChatSlashCommandSpec> =
    CHAT_SLASH_COMMAND_CATALOG.associateBy { it.token }

/**
 * Extracts an active slash command or bare Firestorm command query from local chat [text].
 *
 * Returns `null` when:
 * - Selection is not collapsed (`selectionStart != cursorPosition`),
 * - The input is blank or the cursor precedes the command token,
 * - The input starts with `//` or a numeric channel prefix such as `/1` or `/-42`,
 * - The input has no leading `/` and either [commandLineEnabled] is `false`, the token does not
 *   start at index `0`, or it does not match a bare Firestorm command prefix.
 */
fun extractChatSlashCommandQuery(
    text: String,
    cursorPosition: Int,
    selectionStart: Int = cursorPosition,
    commandLineEnabled: Boolean = true,
): ChatSlashCommandQuery? {
    if (selectionStart != cursorPosition) return null
    val cursor = cursorPosition.coerceIn(0, text.length)
    if (cursor == 0) return null

    val firstNonWhitespace = text.indexOfFirst { !it.isWhitespace() }
    if (firstNonWhitespace < 0 || cursor <= firstNonWhitespace) return null

    val tokenEnd = text.indexOfFirstFrom(firstNonWhitespace) { it.isWhitespace() }
        .let { if (it < 0) text.length else it }

    if (text[firstNonWhitespace] == '/') {
        val body = text.substring(firstNonWhitespace + 1, tokenEnd)
        if (body.startsWith('/')) return null
        if (body.isNotEmpty() && (body[0].isDigit() || body[0] == '-')) return null

        if (cursor <= tokenEnd) {
            val rawToken = text.substring(firstNonWhitespace + 1, cursor)
            if (rawToken.contains('/')) return null
            return ChatSlashCommandQuery(
                startIndex = firstNonWhitespace,
                endIndex = cursor,
                rawToken = rawToken,
                hasLeadingSlash = true,
                isTypingArguments = false,
            )
        }

        val spec = CHAT_SLASH_COMMAND_BY_TOKEN[body.lowercase(Locale.ROOT)] ?: return null
        if (spec.argsSyntax.isEmpty()) return null
        return ChatSlashCommandQuery(
            startIndex = firstNonWhitespace,
            endIndex = tokenEnd,
            rawToken = body,
            hasLeadingSlash = true,
            isTypingArguments = true,
        )
    }

    if (!commandLineEnabled || firstNonWhitespace != 0) return null

    if (cursor <= tokenEnd) {
        val rawToken = text.substring(0, cursor)
        if (rawToken.length < MIN_BARE_COMMAND_PREFIX_LENGTH) return null
        val lower = rawToken.lowercase(Locale.ROOT)
        val hasBareMatch = CHAT_SLASH_COMMAND_CATALOG.any { spec ->
            spec.supportsBareToken && spec.token.startsWith(lower)
        }
        if (!hasBareMatch) return null
        return ChatSlashCommandQuery(
            startIndex = 0,
            endIndex = cursor,
            rawToken = rawToken,
            hasLeadingSlash = false,
            isTypingArguments = false,
        )
    }

    val body = text.substring(0, tokenEnd)
    val spec = CHAT_SLASH_COMMAND_BY_TOKEN[body.lowercase(Locale.ROOT)] ?: return null
    if (!spec.supportsBareToken || spec.argsSyntax.isEmpty()) return null
    return ChatSlashCommandQuery(
        startIndex = 0,
        endIndex = tokenEnd,
        rawToken = body,
        hasLeadingSlash = false,
        isTypingArguments = true,
    )
}

/**
 * Matches and ranks slash or Firestorm command suggestions for [query].
 */
fun matchChatSlashCommandSuggestions(
    query: ChatSlashCommandQuery,
    commandLineEnabled: Boolean = true,
    maxResults: Int = DEFAULT_SLASH_COMMAND_MAX_RESULTS,
): List<ChatSlashCommandSuggestion> {
    if (maxResults <= 0) return emptyList()
    val lower = query.rawToken.lowercase(Locale.ROOT)

    if (query.isTypingArguments) {
        val spec = CHAT_SLASH_COMMAND_BY_TOKEN[lower] ?: return emptyList()
        if (!query.hasLeadingSlash && (!commandLineEnabled || !spec.supportsBareToken)) return emptyList()
        if (spec.argsSyntax.isEmpty()) return emptyList()
        return listOf(
            ChatSlashCommandSuggestion(
                spec = spec,
                hasLeadingSlash = query.hasLeadingSlash,
                isArgumentHint = true,
            ),
        )
    }

    if (!query.hasLeadingSlash && !commandLineEnabled) return emptyList()

    val candidates = CHAT_SLASH_COMMAND_CATALOG.filter { spec ->
        (query.hasLeadingSlash || spec.supportsBareToken) &&
            (lower.isEmpty() || spec.token.startsWith(lower))
    }
    if (candidates.isEmpty()) return emptyList()

    val ranked = if (lower.isEmpty()) {
        candidates
    } else {
        candidates.sortedWith(
            compareByDescending<ChatSlashCommandSpec> { it.token == lower }
                .thenBy { it.token.length }
                .thenBy { it.token },
        )
    }

    return ranked.take(maxResults).map { spec ->
        ChatSlashCommandSuggestion(
            spec = spec,
            hasLeadingSlash = query.hasLeadingSlash,
            isArgumentHint = false,
        )
    }
}

/**
 * Replaces the active command token span in [text] with [suggestion]'s command token and appends
 * a trailing space when the command expects arguments.
 */
fun applyChatSlashCommand(
    text: String,
    query: ChatSlashCommandQuery,
    suggestion: ChatSlashCommandSuggestion,
): ChatSlashCommandReplacement {
    if (query.isTypingArguments || suggestion.isArgumentHint) {
        return ChatSlashCommandReplacement(
            text = text,
            cursorPosition = text.length,
            suggestion = suggestion,
        )
    }
    val safeStart = query.startIndex.coerceIn(0, text.length)
    val safeEnd = query.endIndex.coerceIn(safeStart, text.length)
    val prefix = text.substring(0, safeStart)
    val suffix = text.substring(safeEnd)
    val token = suggestion.displayToken
    val needsSpace = suggestion.takesArguments && (suffix.isEmpty() || !suffix[0].isWhitespace())
    val insertion = if (needsSpace) "$token " else token
    val updated = prefix + insertion + suffix
    val newCursor = (prefix.length + insertion.length).coerceIn(0, updated.length)
    return ChatSlashCommandReplacement(
        text = updated,
        cursorPosition = newCursor,
        suggestion = suggestion,
    )
}

private inline fun String.indexOfFirstFrom(startIndex: Int, predicate: (Char) -> Boolean): Int {
    for (index in startIndex until length) {
        if (predicate(this[index])) return index
    }
    return -1
}

/**
 * Returns `true` when [raw] starts with a viewer slash command (`/…`) or—while
 * [commandLineEnabled] is `true`—a recognized bare Firestorm chat bar command token.
 * Used to suppress outgoing translation previews, outbound chat queuing, and typing indicators.
 */
fun isViewerChatBarCommandInput(
    raw: String,
    commandLineEnabled: Boolean = true,
): Boolean {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return false
    if (trimmed.startsWith("/")) return true
    if (!commandLineEnabled) return false
    val spaceIdx = trimmed.indexOfFirst { it.isWhitespace() }
    val token = (if (spaceIdx < 0) trimmed else trimmed.substring(0, spaceIdx)).lowercase(Locale.ROOT)
    return token in FIRESTORM_COMMAND_TOKENS
}

enum class MathEvalErrorKind(
    @param:StringRes val messageRes: Int,
) {
    DIVISION_BY_ZERO(ViewerResourceBridge.stringResByName("world_chat_error_calc_division_by_zero")),
    EXPECTED_NUMBER(UiComponentsR.string.world_chat_error_calc_expected_number),
    EXPRESSION_TOO_DEEPLY_NESTED(UiComponentsR.string.world_chat_error_calc_expression_too_deeply_nested),
    INVALID_NUMBER(UiComponentsR.string.world_chat_error_calc_invalid_number),
    MISSING_CLOSING_PARENTHESIS(UiComponentsR.string.world_chat_error_calc_missing_closing_parenthesis),
    RESULT_NOT_FINITE(UiComponentsR.string.world_chat_error_calc_result_not_finite),
    UNEXPECTED_CHARACTER(UiComponentsR.string.world_chat_error_calc_unexpected_character),
    UNEXPECTED_END(UiComponentsR.string.world_chat_error_calc_unexpected_end),
}

sealed class MathEvalResult {
    data class Success(val value: Double, val formatted: String) : MathEvalResult()
    data class Error(
        val message: String,
        val kind: MathEvalErrorKind? = null,
        val detail: String? = null,
    ) : MathEvalResult()
}

/**
 * Strict recursive-descent arithmetic evaluator for `calc <expression>`.
 * Supports numbers, parentheses, unary `+`/`-`, and binary `+`, `-`, `*`, `/`, `%`, `^`
 * without any dynamic code execution.
 */
object SafeMathExpressionEvaluator {
    private const val MAX_DEPTH = 64

    fun evaluate(
        expression: String,
        locale: Locale = LocaleFormatters.defaultLocale(),
    ): MathEvalResult {
        val parser = Parser(expression, locale)
        val value = try {
            val result = parser.parseExpression(depth = 0)
            parser.skipWhitespace()
            if (!parser.isAtEnd()) {
                return MathEvalResult.Error(
                    "Unexpected character '${parser.peek()}'",
                    MathEvalErrorKind.UNEXPECTED_CHARACTER,
                    parser.peek().toString(),
                )
            }
            result
        } catch (e: EvalException) {
            return MathEvalResult.Error(e.reason, e.kind)
        }
        if (!value.isFinite()) {
            return MathEvalResult.Error("Result is not finite", MathEvalErrorKind.RESULT_NOT_FINITE)
        }
        val normalized = if (value == 0.0) 0.0 else value
        return MathEvalResult.Success(normalized, formatNumber(normalized, locale))
    }

    internal fun formatNumber(
        value: Double,
        locale: Locale = LocaleFormatters.defaultLocale(),
    ): String {
        val normalized = if (value == 0.0) 0.0 else value
        if (abs(normalized) <= 9_000_000_000_000_000.0 && normalized == normalized.roundToLong().toDouble()) {
            return normalized.roundToLong().toString()
        }
        if (abs(normalized) >= 1e15 || (normalized != 0.0 && abs(normalized) < 1e-9)) {
            return LocaleFormatters.format("%.8g", normalized, locale = locale)
        }
        return LocaleFormatters.formatTrimmedDecimal(normalized, maxDecimals = 10, locale = locale)
    }

    private class EvalException(
        val reason: String,
        val kind: MathEvalErrorKind,
    ) : RuntimeException(reason)

    private class Parser(
        private val input: String,
        private val locale: Locale,
    ) {
        private val localeDecimalSeparator: Char = DecimalFormatSymbols.getInstance(locale).decimalSeparator
        private var pos = 0

        fun isAtEnd(): Boolean = pos >= input.length

        fun peek(): Char = input[pos]

        fun skipWhitespace() {
            while (pos < input.length && input[pos].isWhitespace()) {
                pos++
            }
        }

        fun parseExpression(depth: Int): Double {
            if (depth > MAX_DEPTH) throw EvalException("Expression is too deeply nested", MathEvalErrorKind.EXPRESSION_TOO_DEEPLY_NESTED)
            var left = parseTerm(depth)
            while (true) {
                skipWhitespace()
                if (isAtEnd()) break
                when (peek()) {
                    '+' -> {
                        pos++
                        left += parseTerm(depth)
                    }

                    '-' -> {
                        pos++
                        left -= parseTerm(depth)
                    }

                    else -> break
                }
            }
            return left
        }

        private fun parseTerm(depth: Int): Double {
            var left = parseUnary(depth)
            while (true) {
                skipWhitespace()
                if (isAtEnd()) break
                when (peek()) {
                    '*' -> {
                        pos++
                        left *= parseUnary(depth)
                    }

                    '/' -> {
                        pos++
                        val right = parseUnary(depth)
                        if (right == 0.0) throw EvalException("Division by zero", MathEvalErrorKind.DIVISION_BY_ZERO)
                        left /= right
                    }

                    '%' -> {
                        pos++
                        val right = parseUnary(depth)
                        if (right == 0.0) throw EvalException("Division by zero", MathEvalErrorKind.DIVISION_BY_ZERO)
                        left %= right
                    }

                    else -> break
                }
            }
            return left
        }

        private fun parseUnary(depth: Int): Double {
            if (depth > MAX_DEPTH) throw EvalException("Expression is too deeply nested", MathEvalErrorKind.EXPRESSION_TOO_DEEPLY_NESTED)
            skipWhitespace()
            if (isAtEnd()) throw EvalException("Unexpected end of expression", MathEvalErrorKind.UNEXPECTED_END)
            return when (peek()) {
                '+' -> {
                    pos++
                    parseUnary(depth + 1)
                }

                '-' -> {
                    pos++
                    -parseUnary(depth + 1)
                }

                else -> parsePower(depth)
            }
        }

        private fun parsePower(depth: Int): Double {
            val base = parsePrimary(depth)
            skipWhitespace()
            if (!isAtEnd() && peek() == '^') {
                pos++
                val exponent = parseUnary(depth + 1)
                val result = base.pow(exponent)
                if (!result.isFinite()) throw EvalException("Result is not finite", MathEvalErrorKind.RESULT_NOT_FINITE)
                return result
            }
            return base
        }

        private fun parsePrimary(depth: Int): Double {
            skipWhitespace()
            if (isAtEnd()) throw EvalException("Unexpected end of expression", MathEvalErrorKind.UNEXPECTED_END)
            if (peek() == '(') {
                pos++
                val inner = parseExpression(depth + 1)
                skipWhitespace()
                if (isAtEnd() || peek() != ')') {
                    throw EvalException("Missing closing parenthesis", MathEvalErrorKind.MISSING_CLOSING_PARENTHESIS)
                }
                pos++
                return inner
            }
            return parseNumber()
        }

        private fun parseNumber(): Double {
            val start = pos
            var hasDigit = false
            var hasDecimalSeparator = false
            while (pos < input.length) {
                val ch = input[pos]
                when {
                    Character.digit(ch, 10) >= 0 -> {
                        hasDigit = true
                        pos++
                    }

                    (ch == '.' || ch == ',' || ch == '\u066B' || ch == localeDecimalSeparator) && !hasDecimalSeparator -> {
                        hasDecimalSeparator = true
                        pos++
                    }

                    else -> break
                }
            }
            if (!hasDigit) {
                throw EvalException("Expected a number", MathEvalErrorKind.EXPECTED_NUMBER)
            }
            return LocaleFormatters.parseDecimalDouble(input.substring(start, pos), locale)
                ?: throw EvalException("Invalid number", MathEvalErrorKind.INVALID_NUMBER)
        }
    }
}

private val COORD_WHITESPACE_OR_SLASH_REGEX = Regex("[\\s/]+")
private val COORD_COMMA_REGEX = Regex(",")

private fun splitCoordinateTokens(argText: String): List<String> {
    val trimmed = argText.trim()
    if (trimmed.isEmpty()) return emptyList()
    val hasWhitespaceOrSlash = trimmed.any { it.isWhitespace() || it == '/' }
    val delimiterRegex = if (hasWhitespaceOrSlash) COORD_WHITESPACE_OR_SLASH_REGEX else COORD_COMMA_REGEX
    return trimmed.split(delimiterRegex).filter { it.isNotEmpty() }
}

private fun parseFirestormCommand(
    cmdToken: String,
    argText: String,
    hasSlash: Boolean,
    locale: Locale = LocaleFormatters.defaultLocale(),
): SlashCommandAction? = when (cmdToken) {
    "gth" -> {
        if (argText.isEmpty()) {
            // Preserve Lumiya backward compatibility: bare `/gth` with no args teleports home.
            if (hasSlash) SlashCommandAction.TeleportHome else null
        } else {
            val altitude = LocaleFormatters.parseDecimalFloat(argText, locale)?.takeIf { it >= 0f }
            altitude?.let { SlashCommandAction.TeleportToAltitude(it) }
        }
    }

    "gtp" -> {
        if (argText.isEmpty()) {
            null
        } else {
            val tokens = splitCoordinateTokens(argText)
            val values = tokens.mapNotNull { LocaleFormatters.parseDecimalFloat(it, locale) }
            if (tokens.size in 2..3 && values.size == tokens.size) {
                SlashCommandAction.TeleportLocalCoords(
                    x = values[0],
                    y = values[1],
                    z = values.getOrNull(2),
                )
            } else {
                null
            }
        }
    }

    "flr" -> if (argText.isEmpty()) SlashCommandAction.TeleportToFloor else null

    "tp2cam" -> if (argText.isEmpty()) SlashCommandAction.TeleportToCamera else null

    "tp2" -> if (argText.isEmpty()) null else SlashCommandAction.TeleportToResident(argText)

    "tph" -> if (argText.isEmpty()) SlashCommandAction.TeleportHome else null

    "mapto" -> if (argText.isEmpty()) null else parseMapToCommandArg(argText)

    "dd" -> {
        val meters = LocaleFormatters.parseDecimalFloat(argText, locale)?.takeIf { it > 0f }
        meters?.let { SlashCommandAction.SetDrawDistance(it) }
    }

    "cao" -> when (argText.lowercase(Locale.ROOT)) {
        "on" -> SlashCommandAction.SetClientAo(AoCommandMode.ON)
        "off" -> SlashCommandAction.SetClientAo(AoCommandMode.OFF)
        "toggle" -> SlashCommandAction.SetClientAo(AoCommandMode.TOGGLE)
        else -> null
    }

    "clrchat" -> if (argText.isEmpty()) SlashCommandAction.ClearChat else null

    "calc" -> {
        if (argText.isEmpty()) {
            null
        } else {
            when (val evaluated = SafeMathExpressionEvaluator.evaluate(argText, locale)) {
                is MathEvalResult.Success -> SlashCommandAction.EvaluateMath(
                    expression = argText,
                    result = evaluated.value,
                    formattedResult = evaluated.formatted,
                )

                is MathEvalResult.Error -> null
            }
        }
    }

    "rezplat" -> {
        if (argText.isEmpty()) {
            SlashCommandAction.RezPlatform(widthMeters = null)
        } else {
            val width = LocaleFormatters.parseDecimalFloat(argText, locale)?.takeIf {
                it in REZ_PLATFORM_MIN_WIDTH_METERS..REZ_PLATFORM_MAX_WIDTH_METERS
            }
            width?.let { SlashCommandAction.RezPlatform(widthMeters = it) }
        }
    }

    else -> null
}

/**
 * Parses Lumiya & Second Life viewer slash commands (`/tp`, `/home`, `/gth`, `/sethome`,
 * `/landmark`, `/follow`, `/stop`, `/lookat`, `/shout`, `/whisper`, `/say`, `/me`, and `/<channel>`)
 * as well as standard Firestorm chat bar commands (`gth`, `gtp`, `flr`, `tp2cam`, `tp2`, `tph`,
 * `mapto`, `dd`, `cao`, `clrchat`, `calc`, `rezplat`, with or without a leading `/` when
 * [commandLineEnabled] is `true`) into a [SlashCommandAction].
 */
fun parseViewerSlashCommand(
    raw: String,
    range: LocalChatRange = LocalChatRange.SAY,
    commandLineEnabled: Boolean = true,
    locale: Locale = LocaleFormatters.defaultLocale(),
): SlashCommandAction? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val hasSlash = trimmed.startsWith("/")
    val body = if (hasSlash) trimmed.substring(1) else trimmed
    val spaceIdx = body.indexOfFirst { it.isWhitespace() }
    val cmdToken = (if (spaceIdx < 0) body else body.substring(0, spaceIdx)).lowercase(Locale.ROOT)
    val argText = if (spaceIdx < 0) "" else body.substring(spaceIdx + 1).trim()

    if (!hasSlash) {
        if (!commandLineEnabled || cmdToken !in FIRESTORM_COMMAND_TOKENS) {
            return SlashCommandAction.SendChat(
                message = trimmed,
                chatType = range.chatType,
                channel = 0,
            )
        }
        return parseFirestormCommand(cmdToken, argText, hasSlash = false, locale = locale)
    }

    if (cmdToken in FIRESTORM_COMMAND_TOKENS) {
        return parseFirestormCommand(cmdToken, argText, hasSlash = true, locale = locale)
    }

    when (cmdToken) {
        "home" -> if (argText.isEmpty()) return SlashCommandAction.TeleportHome

        "sethome" -> if (argText.isEmpty()) return SlashCommandAction.SetHomeHere

        "stop" -> if (argText.isEmpty()) return SlashCommandAction.StopAutoPilot

        "landmark", "lm" -> {
            return SlashCommandAction.CreateLandmarkHere(argText.takeIf { it.isNotEmpty() })
        }

        "follow" -> {
            if (argText.isEmpty()) return null
            return SlashCommandAction.FollowResident(argText)
        }

        "lookat" -> {
            if (argText.isEmpty()) return SlashCommandAction.LookAtLastChatter
            return SlashCommandAction.LookAtResident(argText)
        }

        "shout", "whisper", "say" -> {
            val parsed = LocalChatCommandParser.parse(trimmed, defaultChatType = range.chatType) ?: return null
            return SlashCommandAction.SendChat(
                message = parsed.message,
                chatType = parsed.chatType,
                channel = parsed.channel,
            )
        }

        "tp", "teleport" -> {
            if (argText.isEmpty()) return null
            return parseTeleportCommandArg(argText, locale = locale)
        }

        "roll" -> {
            if (argText.isEmpty()) return null
            return parseRollCommandArg(argText)
        }
    }

    val fallback = parseLocalChatCommand(trimmed, range) ?: return null
    return SlashCommandAction.SendChat(
        message = fallback.message,
        chatType = fallback.chatType,
        channel = fallback.channel,
    )
}

/**
 * Merges [dictatedText] onto [baseText] while keeping any existing text or optional
 * `/channel` (e.g. `/1`, `/-42`) or `/me` prefix intact.
 */
fun mergeDictatedText(
    baseText: String,
    dictatedText: String,
): String {
    val spoken = dictatedText.trim()
    if (spoken.isEmpty()) return baseText
    if (baseText.isBlank()) return spoken
    return "${baseText.trimEnd()} $spoken"
}

/**
 * Resolves the active chat channel number targeted by [raw] (e.g. `/1 dance` -> `1`,
 * `/-42 reset` -> `-42`, default local chat -> `0`).
 */
fun resolveActiveChatChannel(raw: String): Int {
    val trimmed = raw.trimStart()
    if (!trimmed.startsWith("/")) return 0
    val spaceIdx = trimmed.indexOf(' ')
    val token = if (spaceIdx < 0) trimmed.substring(1) else trimmed.substring(1, spaceIdx)
    return token.toIntOrNull() ?: 0
}

/**
 * Compact persistent channel label displayed beside [WorldChatBar]'s text input so sighted users
 * always see the active channel both before and during text entry (WCAG 2.2 SC 3.3.2).
 */
fun resolveWorldChatChannelLabel(
    raw: String,
    range: LocalChatRange = LocalChatRange.SAY,
    context: Context? = null,
): String {
    val channel = resolveActiveChatChannel(raw)
    if (channel != 0) return context?.getString(ViewerResourceBridge.stringResByName("world_chat_channel_label"), channel) ?: "Ch $channel"
    val trimmed = raw.trimStart()
    if (trimmed.startsWith("/")) {
        val spaceIdx = trimmed.indexOf(' ')
        val cmd = (if (spaceIdx < 0) trimmed.substring(1) else trimmed.substring(1, spaceIdx)).lowercase()
        when (cmd) {
            "shout" -> return context?.getString(ViewerResourceBridge.stringResByName("world_chat_channel_label"), 0) ?: "Ch 0"
            "whisper" -> return context?.getString(ViewerResourceBridge.stringResByName("world_chat_channel_label"), 0) ?: "Ch 0"
            "say" -> return context?.getString(ViewerResourceBridge.stringResByName("world_chat_channel_label"), 0) ?: "Ch 0"
        }
    }
    return context?.getString(ViewerResourceBridge.stringResByName("world_chat_channel_label"), 0) ?: "Ch 0"
}

/**
 * Persistent TalkBack `contentDescription` naming the active chat channel and transmission range
 * for [WorldChatBar]'s text input both before and during text entry (WCAG 2.2 SC 3.3.2 & 4.1.2).
 */
fun resolveWorldChatInputDescription(
    raw: String,
    range: LocalChatRange = LocalChatRange.SAY,
    context: Context? = null,
): String {
    val channel = resolveActiveChatChannel(raw)
    val trimmed = raw.trimStart()
    val effectiveRange = if (channel == 0 && trimmed.startsWith("/")) {
        val spaceIdx = trimmed.indexOf(' ')
        val cmd = (if (spaceIdx < 0) trimmed.substring(1) else trimmed.substring(1, spaceIdx)).lowercase()
        when (cmd) {
            "shout" -> LocalChatRange.SHOUT
            "whisper" -> LocalChatRange.WHISPER
            "say" -> LocalChatRange.SAY
            else -> range
        }
    } else {
        range
    }
    return context?.let {
        it.getString(UiComponentsR.string.world_chat_input_description_cd, channel, it.getString(effectiveRange.shortLabelRes))
    } ?: "Local chat message on channel $channel (${effectiveRange.shortLabel})"
}

/**
 * Returns a typed, re-localizable [UiText] validation error when [raw] is a malformed slash or
 * chat bar command rejected by [parseViewerSlashCommand], or `null` when [raw] is blank or valid
 * (WCAG 2.2 SC 3.3.1).
 */
fun validateSlashCommandErrorUiText(
    raw: String,
    range: LocalChatRange = LocalChatRange.SAY,
    commandLineEnabled: Boolean = true,
): UiText? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val hasSlash = trimmed.startsWith("/")
    if (!hasSlash && !commandLineEnabled) return null
    if (parseViewerSlashCommand(trimmed, range, commandLineEnabled) != null) return null

    val body = if (hasSlash) trimmed.substring(1) else trimmed
    val spaceIdx = body.indexOfFirst { it.isWhitespace() }
    val cmdToken = (if (spaceIdx < 0) body else body.substring(0, spaceIdx)).lowercase(Locale.ROOT)
    val argText = if (spaceIdx < 0) "" else body.substring(spaceIdx + 1).trim()
    if (!hasSlash && cmdToken !in FIRESTORM_COMMAND_TOKENS) return null

    val prefix = if (hasSlash) "/" else ""
    return when {
        cmdToken == "gth" ->
            UiText.StringResource(UiComponentsR.string.world_chat_error_usage_gth, prefix)

        cmdToken == "gtp" ->
            UiText.StringResource(UiComponentsR.string.world_chat_error_usage_gtp, prefix)

        cmdToken == "flr" ->
            UiText.StringResource(UiComponentsR.string.world_chat_error_usage_flr, prefix)

        cmdToken == "tp2cam" ->
            UiText.StringResource(UiComponentsR.string.world_chat_error_usage_tp2cam, prefix)

        cmdToken == "tp2" ->
            UiText.StringResource(UiComponentsR.string.world_chat_error_usage_tp2, prefix)

        cmdToken == "tph" ->
            UiText.StringResource(UiComponentsR.string.world_chat_error_usage_tph, prefix)

        cmdToken == "mapto" ->
            UiText.StringResource(UiComponentsR.string.world_chat_error_usage_mapto, prefix)

        cmdToken == "dd" ->
            UiText.StringResource(UiComponentsR.string.world_chat_error_usage_dd, prefix)

        cmdToken == "cao" ->
            UiText.StringResource(UiComponentsR.string.world_chat_error_usage_cao, prefix)

        cmdToken == "clrchat" ->
            UiText.StringResource(UiComponentsR.string.world_chat_error_usage_clrchat, prefix)

        cmdToken == "rezplat" ->
            UiText.StringResource(
                ViewerResourceBridge.stringResByName("world_chat_error_usage_rezplat", "Usage: %1\$srezplat [0.01-64]"),
                prefix,
            )

        cmdToken == "calc" -> {
            if (argText.isEmpty()) {
                UiText.StringResource(UiComponentsR.string.world_chat_error_usage_calc, prefix)
            } else {
                val evalError = SafeMathExpressionEvaluator.evaluate(argText) as? MathEvalResult.Error
                val errUiText: UiText? = evalError?.let { error ->
                    val kind = error.kind
                    if (kind != null) {
                        if (error.detail != null) {
                            UiText.StringResource(kind.messageRes, error.detail)
                        } else {
                            UiText.StringResource(kind.messageRes)
                        }
                    } else {
                        UiText.DynamicString(error.message)
                    }
                }
                if (errUiText != null) {
                    UiText.StringResource(
                        ViewerResourceBridge.stringResByName("world_chat_error_invalid_expression", "Invalid expression: %1\$s"),
                        errUiText,
                    )
                } else {
                    UiText.StringResource(UiComponentsR.string.world_chat_error_usage_calc, prefix)
                }
            }
        }

        cmdToken == "tp" || cmdToken == "teleport" ->
            UiText.StringResource(UiComponentsR.string.world_chat_error_usage_tp)

        cmdToken == "follow" ->
            UiText.StringResource(UiComponentsR.string.world_chat_error_usage_follow)

        cmdToken == "lookat" ->
            UiText.StringResource(UiComponentsR.string.world_chat_error_usage_lookat)

        cmdToken == "shout" || cmdToken == "whisper" || cmdToken == "say" ->
            UiText.StringResource(UiComponentsR.string.world_chat_error_usage_message_command, cmdToken)

        cmdToken == "roll" ->
            UiText.StringResource(
                ViewerResourceBridge.stringResByName(
                    "world_chat_error_usage_roll",
                    "Usage: /roll [private] <NdS[+/-M]> (e.g. /roll 1d20+4)",
                ),
            )

        cmdToken.toIntOrNull() != null ->
            UiText.StringResource(UiComponentsR.string.world_chat_error_usage_message_after_channel, cmdToken)

        else ->
            UiText.StringResource(UiComponentsR.string.world_chat_error_invalid_slash_command, trimmed)
    }
}

/**
 * Returns a human-readable validation error when [raw] is a malformed slash or chat bar command
 * rejected by [parseViewerSlashCommand], or `null` when [raw] is blank or valid (WCAG 2.2 SC 3.3.1).
 */
fun validateSlashCommandError(
    raw: String,
    range: LocalChatRange = LocalChatRange.SAY,
    commandLineEnabled: Boolean = true,
    context: Context? = null,
): String? {
    if (context != null) {
        return validateSlashCommandErrorUiText(raw, range, commandLineEnabled)?.asString(context)
    }
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val hasSlash = trimmed.startsWith("/")
    if (!hasSlash && !commandLineEnabled) return null
    if (parseViewerSlashCommand(trimmed, range, commandLineEnabled) != null) return null

    val body = if (hasSlash) trimmed.substring(1) else trimmed
    val spaceIdx = body.indexOfFirst { it.isWhitespace() }
    val cmdToken = (if (spaceIdx < 0) body else body.substring(0, spaceIdx)).lowercase(Locale.ROOT)
    val argText = if (spaceIdx < 0) "" else body.substring(spaceIdx + 1).trim()
    if (!hasSlash && cmdToken !in FIRESTORM_COMMAND_TOKENS) return null

    val prefix = if (hasSlash) "/" else ""
    return when {
        cmdToken == "gth" -> "Usage: ${prefix}gth <altitude>"

        cmdToken == "gtp" -> "Usage: ${prefix}gtp <x> <y> [z]"

        cmdToken == "flr" -> "Usage: ${prefix}flr"

        cmdToken == "tp2cam" -> "Usage: ${prefix}tp2cam"

        cmdToken == "tp2" -> "Usage: ${prefix}tp2 <resident name>"

        cmdToken == "tph" -> "Usage: ${prefix}tph"

        cmdToken == "mapto" -> "Usage: ${prefix}mapto <region> [x y z]"

        cmdToken == "dd" -> "Usage: ${prefix}dd <meters>"

        cmdToken == "cao" -> "Usage: ${prefix}cao <on|off|toggle>"

        cmdToken == "clrchat" -> "Usage: ${prefix}clrchat"

        cmdToken == "rezplat" -> "Usage: ${prefix}rezplat [0.01-64]"

        cmdToken == "calc" -> {
            if (argText.isEmpty()) {
                "Usage: ${prefix}calc <expression>"
            } else {
                val evalError = SafeMathExpressionEvaluator.evaluate(argText) as? MathEvalResult.Error
                val err = evalError?.message
                if (err != null) "Invalid expression: $err" else "Usage: ${prefix}calc <expression>"
            }
        }

        cmdToken == "tp" || cmdToken == "teleport" -> "Usage: /tp x y [z] or /tp Region/x/y/z"

        cmdToken == "follow" -> "Usage: /follow <resident name>"

        cmdToken == "lookat" -> "Usage: /lookat <resident name>"

        cmdToken == "shout" || cmdToken == "whisper" || cmdToken == "say" -> "Usage: /$cmdToken <message>"

        cmdToken == "roll" -> "Usage: /roll [private] <NdS[+/-M]> (e.g. /roll 1d20+4)"

        cmdToken.toIntOrNull() != null -> "Enter a message after /$cmdToken"

        else -> "Invalid slash command: $trimmed"
    }
}

private fun parseRollCommandArg(argText: String): SlashCommandAction.RollDice? {
    val trimmed = argText.trim()
    if (trimmed.isEmpty()) return null
    val tokens = trimmed.split(Regex("\\s+"), limit = 2)
    val firstLower = tokens[0].lowercase(Locale.ROOT)
    val isPrivate = tokens.size == 2 && (firstLower == "private" || firstLower == "whisper" || firstLower == "secret" || firstLower == "-p")
    val expr = if (isPrivate) tokens[1] else trimmed
    val spec = DiceRoller.parse(expr) ?: return null
    return SlashCommandAction.RollDice(spec = spec, isPrivate = isPrivate)
}

private fun parseMapToCommandArg(argText: String): SlashCommandAction.TeleportDestination? {
    val parsed = parseTeleportCommandArg(argText) ?: return null
    return parsed as? SlashCommandAction.TeleportDestination
}

private fun parseTeleportCommandArg(
    argText: String,
    locale: Locale = LocaleFormatters.defaultLocale(),
): SlashCommandAction? {
    // 1. Check full SLurl or hop:// URI first.
    if (argText.contains("://", ignoreCase = true)) {
        SlurlParser.parse(argText)?.let { dest ->
            return SlashCommandAction.TeleportDestination(
                regionName = dest.region,
                x = dest.x.toFloat(),
                y = dest.y.toFloat(),
                z = dest.z.toFloat(),
            )
        }
    }

    // 2. Check numeric local coordinates: "/tp 128 128 30", "/tp 128,128,30", "/tp 128/128/30", or "/tp 128 128"
    val numericTokens = splitCoordinateTokens(argText)
    val parsedNumeric = numericTokens.mapNotNull { LocaleFormatters.parseDecimalFloat(it, locale) }
    if (numericTokens.size in 2..3 && parsedNumeric.size == numericTokens.size) {
        return SlashCommandAction.TeleportLocalCoords(
            x = parsedNumeric[0],
            y = parsedNumeric[1],
            z = parsedNumeric.getOrNull(2),
        )
    }

    // 3. Check "RegionName/x/y/z" or "RegionName/x/y"
    if ('/' in argText) {
        val slashParts = argText.split('/').map { it.trim() }.filter { it.isNotEmpty() }
        if (slashParts.size >= 3) {
            val maybeX = slashParts.getOrNull(1)?.let { LocaleFormatters.parseDecimalFloat(it, locale) }
            val maybeY = slashParts.getOrNull(2)?.let { LocaleFormatters.parseDecimalFloat(it, locale) }
            val maybeZ = slashParts.getOrNull(3)?.let { LocaleFormatters.parseDecimalFloat(it, locale) } ?: 25f
            if (maybeX != null && maybeY != null) {
                return SlashCommandAction.TeleportDestination(
                    regionName = slashParts[0],
                    x = maybeX,
                    y = maybeY,
                    z = maybeZ,
                )
            }
        }
    }

    // 4. Check "RegionName x y [z]" where trailing 2 or 3 tokens are numeric
    val spaceTokens = argText.split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (spaceTokens.size >= 3) {
        val last = LocaleFormatters.parseDecimalFloat(spaceTokens.last(), locale)
        val prev = LocaleFormatters.parseDecimalFloat(spaceTokens[spaceTokens.size - 2], locale)
        val prev2 = if (spaceTokens.size >= 4) {
            LocaleFormatters.parseDecimalFloat(spaceTokens[spaceTokens.size - 3], locale)
        } else {
            null
        }
        if (last != null && prev != null && prev2 != null) {
            val regionName = spaceTokens.subList(0, spaceTokens.size - 3).joinToString(" ")
            if (regionName.isNotBlank()) {
                return SlashCommandAction.TeleportDestination(
                    regionName = regionName,
                    x = prev2,
                    y = prev,
                    z = last,
                )
            }
        } else if (last != null && prev != null) {
            val regionName = spaceTokens.subList(0, spaceTokens.size - 2).joinToString(" ")
            if (regionName.isNotBlank()) {
                return SlashCommandAction.TeleportDestination(
                    regionName = regionName,
                    x = prev,
                    y = last,
                    z = 25f,
                )
            }
        }
    }

    // 5. Otherwise treat as a region name at default center (128, 128, 25)
    return SlashCommandAction.TeleportDestination(regionName = argText)
}

/**
 * Executes a parsed [SlashCommandAction] against [host] and returns a structured
 * [SlashCommandDispatchResult] for polite/assertive TalkBack announcements and input clearing.
 */
fun dispatchChatOrSlashCommand(
    host: ViewerHost,
    raw: String,
    range: LocalChatRange = LocalChatRange.SAY,
    scope: CoroutineScope? = null,
    context: Context? = null,
): SlashCommandDispatchResult = dispatchChatOrSlashCommandResult(
    session = host.session,
    raw = raw,
    range = range,
    scope = scope,
    context = context,
    commandLineEnabled = host.chatBarCommandLineEnabled.value,
    defaultRezPlatformSizeMeters = host.rezPlatformSizeMeters.value,
    rlvaEnabled = host.rlvaEnabled.value,
    onSendChat = { text, chatType, channel ->
        host.session.sendChat(text = text, chatType = chatType, channel = channel)
    },
    onFocusCameraTarget = { host.focusCameraTarget.value = it },
    onStopAutoPilot = { reason -> host.stopWalkToWaypoint(reason) },
    cameraEyeProvider = { host.currentCameraEyePosition() },
    onSetDrawDistance = { requested ->
        val clamped = WorldRenderOptimization.clampDrawDistance(requested)
        host.setDrawDistanceMeters(clamped)
        clamped
    },
    onSetAoEnabled = { mode ->
        val next = when (mode) {
            AoCommandMode.ON -> true
            AoCommandMode.OFF -> false
            AoCommandMode.TOGGLE -> !host.aoProfile.value.enabled
        }
        host.setAoEnabled(next)
        next
    },
    onClearChat = {
        if (scope != null) {
            scope.launch {
                runCatching { host.clearChatLogs() }
                    .onFailure { err -> if (err is CancellationException) throw err }
            }
        } else {
            host.session.clearHistoricalChat()
        }
    },
)

fun dispatchChatOrSlashCommand(
    session: ViewerSession,
    raw: String,
    range: LocalChatRange = LocalChatRange.SAY,
    scope: CoroutineScope? = null,
    commandLineEnabled: Boolean = true,
    defaultRezPlatformSizeMeters: Float = REZ_PLATFORM_DEFAULT_WIDTH_METERS,
    onSendChat: (text: String, chatType: Int, channel: Int) -> Unit = { text, chatType, channel ->
        session.sendChat(text = text, chatType = chatType, channel = channel)
    },
    onFocusCameraTarget: (CameraFocusTarget) -> Unit = {},
    onStopAutoPilot: (reason: String) -> Unit = { reason -> session.stopAutoPilot(reason) },
    cameraEyeProvider: () -> Vec3? = { null },
    onSetDrawDistance: (Float) -> Float = { WorldRenderOptimization.clampDrawDistance(it) },
    onSetAoEnabled: (AoCommandMode) -> Boolean = { it == AoCommandMode.ON },
    onClearChat: () -> Unit = { session.clearHistoricalChat() },
): Boolean = dispatchChatOrSlashCommandResult(
    session = session,
    raw = raw,
    range = range,
    scope = scope,
    commandLineEnabled = commandLineEnabled,
    defaultRezPlatformSizeMeters = defaultRezPlatformSizeMeters,
    onSendChat = onSendChat,
    onFocusCameraTarget = onFocusCameraTarget,
    onStopAutoPilot = onStopAutoPilot,
    cameraEyeProvider = cameraEyeProvider,
    onSetDrawDistance = onSetDrawDistance,
    onSetAoEnabled = onSetAoEnabled,
    onClearChat = onClearChat,
).clearInput

fun dispatchChatOrSlashCommandResult(
    session: ViewerSession,
    raw: String,
    range: LocalChatRange = LocalChatRange.SAY,
    scope: CoroutineScope? = null,
    context: Context? = null,
    commandLineEnabled: Boolean = true,
    defaultRezPlatformSizeMeters: Float = REZ_PLATFORM_DEFAULT_WIDTH_METERS,
    rlvaEnabled: Boolean = session.rlva.enabled,
    onSendChat: (text: String, chatType: Int, channel: Int) -> Unit = { text, chatType, channel ->
        session.sendChat(text = text, chatType = chatType, channel = channel)
    },
    onFocusCameraTarget: (CameraFocusTarget) -> Unit = {},
    onStopAutoPilot: (reason: String) -> Unit = { reason -> session.stopAutoPilot(reason) },
    cameraEyeProvider: () -> Vec3? = { null },
    onSetDrawDistance: (Float) -> Float = { WorldRenderOptimization.clampDrawDistance(it) },
    onSetAoEnabled: (AoCommandMode) -> Boolean = { it == AoCommandMode.ON },
    onClearChat: () -> Unit = { session.clearHistoricalChat() },
): SlashCommandDispatchResult {
    val action = parseViewerSlashCommand(raw, range, commandLineEnabled = commandLineEnabled)
        ?: return SlashCommandDispatchResult.Ignored
    if (session.state.value != ConnectionState.CONNECTED) return SlashCommandDispatchResult.Ignored
    return runCatching {
        when (action) {
            is SlashCommandAction.SendChat -> {
                onSendChat(
                    action.message,
                    action.chatType,
                    action.channel,
                )
                SlashCommandDispatchResult.ChatSent
            }

            is SlashCommandAction.TeleportLocalCoords -> {
                val clampedX = action.x.coerceIn(0f, 256f)
                val clampedY = action.y.coerceIn(0f, 256f)
                val targetZ = (action.z ?: session.agentPosition.value?.z ?: 30f).coerceIn(0f, 4096f)
                val ok = session.teleportLocal(clampedX, clampedY, targetZ)
                if (ok) {
                    SlashCommandDispatchResult.Status(
                        context?.getString(UiComponentsR.string.world_chat_status_teleport_coords, clampedX.toInt(), clampedY.toInt(), targetZ.toInt())
                            ?: "Teleporting to ${clampedX.toInt()}, ${clampedY.toInt()}, ${targetZ.toInt()}",
                    )
                } else {
                    val msg = if (!session.rlva.canTeleportLocation()) {
                        context?.getString(UiComponentsR.string.world_chat_error_teleport_location_rlva) ?: "Teleporting by location is restricted by RLVa"
                    } else {
                        context?.getString(UiComponentsR.string.world_chat_error_teleport_local_not_started) ?: "Local teleport could not be started"
                    }
                    SlashCommandDispatchResult.Error(msg, clearInput = true)
                }
            }

            is SlashCommandAction.TeleportToAltitude -> {
                val cur = session.agentPosition.value
                val x = (cur?.x ?: 128f).coerceIn(0f, 256f)
                val y = (cur?.y ?: 128f).coerceIn(0f, 256f)
                val clampedZ = action.z.coerceIn(0f, 4096f)
                val ok = session.teleportLocal(x, y, clampedZ)
                if (ok) {
                    SlashCommandDispatchResult.Status(
                        context?.getString(UiComponentsR.string.world_chat_status_teleport_altitude, clampedZ.toInt())
                            ?: "Teleporting to altitude ${clampedZ.toInt()} m",
                    )
                } else {
                    val msg = if (!session.rlva.canTeleportLocation()) {
                        context?.getString(UiComponentsR.string.world_chat_error_teleport_location_rlva) ?: "Teleporting by location is restricted by RLVa"
                    } else {
                        context?.getString(UiComponentsR.string.world_chat_error_teleport_altitude_not_started) ?: "Altitude teleport could not be started"
                    }
                    SlashCommandDispatchResult.Error(msg, clearInput = true)
                }
            }

            SlashCommandAction.TeleportToFloor -> {
                val cur = session.agentPosition.value
                val x = (cur?.x ?: 128f).coerceIn(0f, 256f)
                val y = (cur?.y ?: 128f).coerceIn(0f, 256f)
                val groundZ = session.heightmap.at(x, y)
                if (groundZ == null) {
                    SlashCommandDispatchResult.Error(
                        message = context?.getString(UiComponentsR.string.world_chat_error_terrain_height_unloaded) ?: "Terrain height is not loaded yet",
                        clearInput = false,
                    )
                } else {
                    val clampedZ = groundZ.coerceIn(0f, 4096f)
                    val ok = session.teleportLocal(x, y, clampedZ)
                    if (ok) {
                        val status = if (session.rlva.canShowLocation()) {
                            context?.getString(UiComponentsR.string.world_chat_status_teleport_ground, clampedZ.toInt())
                                ?: "Teleporting to ground (${clampedZ.toInt()} m)"
                        } else {
                            context?.getString(UiComponentsR.string.world_chat_status_teleport_ground_redacted)
                                ?: "Teleporting to ground"
                        }
                        SlashCommandDispatchResult.Status(status)
                    } else {
                        val msg = if (!session.rlva.canTeleportLocation()) {
                            context?.getString(UiComponentsR.string.world_chat_error_teleport_location_rlva) ?: "Teleporting by location is restricted by RLVa"
                        } else {
                            context?.getString(UiComponentsR.string.world_chat_error_teleport_ground_not_started) ?: "Ground teleport could not be started"
                        }
                        SlashCommandDispatchResult.Error(msg, clearInput = true)
                    }
                }
            }

            SlashCommandAction.TeleportToCamera -> {
                val eye = cameraEyeProvider()
                if (eye == null || !eye.x.isFinite() || !eye.y.isFinite() || !eye.z.isFinite()) {
                    SlashCommandDispatchResult.Error(
                        message = context?.getString(UiComponentsR.string.world_chat_error_camera_position_unavailable) ?: "3D camera position is unavailable",
                        clearInput = false,
                    )
                } else {
                    val clampedX = eye.x.coerceIn(0f, 256f)
                    val clampedY = eye.y.coerceIn(0f, 256f)
                    val clampedZ = eye.z.coerceIn(0f, 4096f)
                    val ok = session.teleportLocal(clampedX, clampedY, clampedZ)
                    if (ok) {
                        val status = if (session.rlva.canShowLocation()) {
                            context?.getString(UiComponentsR.string.world_chat_status_teleport_camera, clampedX.toInt(), clampedY.toInt(), clampedZ.toInt())
                                ?: "Teleporting to camera (${clampedX.toInt()}, ${clampedY.toInt()}, ${clampedZ.toInt()})"
                        } else {
                            context?.getString(UiComponentsR.string.world_chat_status_teleport_camera_redacted)
                                ?: "Teleporting to camera"
                        }
                        SlashCommandDispatchResult.Status(status)
                    } else {
                        val msg = if (!session.rlva.canTeleportLocation()) {
                            context?.getString(UiComponentsR.string.world_chat_error_teleport_location_rlva) ?: "Teleporting by location is restricted by RLVa"
                        } else {
                            context?.getString(UiComponentsR.string.world_chat_error_teleport_camera_not_started) ?: "Camera teleport could not be started"
                        }
                        SlashCommandDispatchResult.Error(msg, clearInput = true)
                    }
                }
            }

            is SlashCommandAction.TeleportToResident -> {
                val privacy = RlvaPrivacyRedactor.resolve(rlvaEnabled, session.rlva)
                val canShowNearby = RlvaNearbyFilter.canShowNearby(rlvaEnabled, session.rlva)
                if (privacy.hideNames || !canShowNearby) {
                    return@runCatching SlashCommandDispatchResult.Error(
                        message = context?.getString(UiComponentsR.string.world_chat_error_resident_lookup_rlva)
                            ?: "Resident lookup is restricted by RLVa",
                        clearInput = true,
                    )
                }
                val match = session.nearby.value.firstOrNull {
                    it.id != session.selfId &&
                        it.name?.contains(action.query, ignoreCase = true) == true
                }
                if (match != null) {
                    val ok = session.teleportToAvatar(match.id)
                    if (ok) {
                        SlashCommandDispatchResult.Status(
                            context?.getString(UiComponentsR.string.world_chat_status_teleport_target, match.name ?: action.query)
                                ?: "Teleporting to ${match.name ?: action.query}",
                        )
                    } else {
                        val msg = if (!session.rlva.canTeleportLocation()) {
                            context?.getString(UiComponentsR.string.world_chat_error_teleport_location_rlva) ?: "Teleporting by location is restricted by RLVa"
                        } else {
                            context?.getString(UiComponentsR.string.world_chat_error_teleport_target_failed, match.name ?: action.query)
                                ?: "Could not teleport to ${match.name ?: action.query}"
                        }
                        SlashCommandDispatchResult.Error(msg, clearInput = false)
                    }
                } else {
                    SlashCommandDispatchResult.Error(
                        message = context?.getString(UiComponentsR.string.world_chat_error_no_nearby_resident, action.query) ?: "No nearby resident matching \"${action.query}\"",
                        clearInput = false,
                    )
                }
            }

            is SlashCommandAction.TeleportDestination -> {
                val clampedX = action.x.coerceIn(0f, 256f)
                val clampedY = action.y.coerceIn(0f, 256f)
                val clampedZ = action.z.coerceIn(0f, 4096f)
                if (scope != null) {
                    scope.launch {
                        runCatching {
                            session.teleport(
                                regionName = action.regionName,
                                x = clampedX,
                                y = clampedY,
                                z = clampedZ,
                            )
                        }.onFailure { err ->
                            if (err is CancellationException) throw err
                            val reason = context?.let { err.toUserFacingError(it, fallbackResId = UiComponentsR.string.world_chat_error_region_lookup_failed) } ?: "Region lookup failed"
                            session.appendSystemMessage(
                                context?.getString(UiComponentsR.string.world_chat_error_teleport_region_failed, action.regionName, reason)
                                    ?: "Teleport to \"${action.regionName}\" failed: $reason",
                            )
                        }
                    }
                    SlashCommandDispatchResult.Status(
                        context?.getString(UiComponentsR.string.world_chat_status_teleport_target, action.regionName)
                            ?: "Teleporting to ${action.regionName}",
                    )
                } else {
                    val curRegion = session.region.value?.name
                    if (curRegion != null && curRegion.equals(action.regionName, ignoreCase = true)) {
                        val _ = session.teleportLocal(clampedX, clampedY, clampedZ)
                        SlashCommandDispatchResult.Status(
                            context?.getString(UiComponentsR.string.world_chat_status_teleport_target, action.regionName)
                                ?: "Teleporting to ${action.regionName}",
                        )
                    } else {
                        val msg = context?.getString(UiComponentsR.string.world_chat_error_teleport_region_not_started, action.regionName)
                            ?: "Teleport to \"${action.regionName}\" could not be started"
                        session.appendSystemMessage(msg)
                        SlashCommandDispatchResult.Error(msg, clearInput = true)
                    }
                }
            }

            SlashCommandAction.TeleportHome -> {
                session.teleportHome()
                SlashCommandDispatchResult.Status(context?.getString(UiComponentsR.string.world_chat_status_teleport_home) ?: "Teleporting home")
            }

            SlashCommandAction.SetHomeHere -> {
                session.setHomeHere()
                SlashCommandDispatchResult.Status(context?.getString(UiComponentsR.string.world_chat_status_home_set) ?: "Home location set")
            }

            is SlashCommandAction.CreateLandmarkHere -> {
                session.createLandmarkHere(action.name)
                val label = action.name?.takeIf { it.isNotBlank() }
                SlashCommandDispatchResult.Status(
                    if (label != null) {
                        context?.getString(UiComponentsR.string.world_chat_status_landmark_created_named, label) ?: "Landmark \"$label\" created"
                    } else {
                        context?.getString(UiComponentsR.string.world_chat_status_landmark_created) ?: "Landmark created"
                    },
                )
            }

            SlashCommandAction.StopAutoPilot -> onStopAutoPilot(
                context?.getString(ViewerResourceBridge.stringResByName("world_chat_status_autopilot_stopped"))
                    ?: "Auto-Pilot stopped",
            ).let {
                SlashCommandDispatchResult.Status(context?.getString(ViewerResourceBridge.stringResByName("world_chat_status_autopilot_stopped")) ?: "Auto-Pilot stopped")
            }

            is SlashCommandAction.FollowResident -> {
                val privacy = RlvaPrivacyRedactor.resolve(rlvaEnabled, session.rlva)
                val canShowNearby = RlvaNearbyFilter.canShowNearby(rlvaEnabled, session.rlva)
                if (privacy.hideNames || !canShowNearby) {
                    return@runCatching SlashCommandDispatchResult.Error(
                        message = context?.getString(UiComponentsR.string.world_chat_error_resident_lookup_rlva)
                            ?: "Resident lookup is restricted by RLVa",
                        clearInput = true,
                    )
                }
                val match = session.nearby.value.firstOrNull {
                    it.name?.contains(action.query, ignoreCase = true) == true
                }
                if (match != null) {
                    val ok = session.startFollowAvatar(match.id, match.name)
                    if (ok) {
                        SlashCommandDispatchResult.Status(
                            context?.getString(UiComponentsR.string.world_chat_status_following, match.name ?: action.query)
                                ?: "Following ${match.name ?: action.query}",
                        )
                    } else {
                        val msg = if (session.isSeated.value) {
                            context?.getString(UiComponentsR.string.core_notice_stand_up_before_moving) ?: "Stand up before moving"
                        } else {
                            context?.getString(UiComponentsR.string.core_notice_resident_not_nearby) ?: "Resident is not nearby to follow"
                        }
                        SlashCommandDispatchResult.Error(msg, clearInput = false)
                    }
                } else {
                    SlashCommandDispatchResult.Error(
                        message = context?.getString(UiComponentsR.string.world_chat_error_no_nearby_resident, action.query) ?: "No nearby resident matching \"${action.query}\"",
                        clearInput = false,
                    )
                }
            }

            SlashCommandAction.LookAtLastChatter -> {
                when (
                    val result = focusCameraOnLastLocalChatter(
                        session = session,
                        rlvaEnabled = rlvaEnabled,
                        context = context,
                        onFocusCameraTarget = onFocusCameraTarget,
                    )
                ) {
                    is LookAtLastChatterResult.RlvaRestricted -> SlashCommandDispatchResult.Error(
                        message = result.message,
                        clearInput = true,
                    )

                    is LookAtLastChatterResult.Focused,
                    is LookAtLastChatterResult.NoRecentChatter,
                    is LookAtLastChatterResult.SpeakerNotNearby,
                    -> SlashCommandDispatchResult.Status(result.message)
                }
            }

            is SlashCommandAction.LookAtResident -> {
                val privacy = RlvaPrivacyRedactor.resolve(rlvaEnabled, session.rlva)
                val canShowNearby = RlvaNearbyFilter.canShowNearby(rlvaEnabled, session.rlva)
                if (privacy.hideNames || !canShowNearby) {
                    return@runCatching SlashCommandDispatchResult.Error(
                        message = context?.getString(UiComponentsR.string.world_chat_error_resident_lookup_rlva)
                            ?: "Resident lookup is restricted by RLVa",
                        clearInput = true,
                    )
                }
                val match = session.nearby.value.firstOrNull {
                    it.name?.contains(action.query, ignoreCase = true) == true
                }
                if (match != null) {
                    onFocusCameraTarget(
                        buildResidentCameraFocusTarget(
                            scene = session.scene,
                            residentId = match.id,
                            fallbackX = match.x.toFloat(),
                            fallbackY = match.y.toFloat(),
                            fallbackZ = match.z.toFloat(),
                            displayName = match.name,
                        ),
                    )
                    SlashCommandDispatchResult.Status(
                        context?.getString(UiComponentsR.string.world_chat_status_looking_at, match.name ?: action.query)
                            ?: "Looking at ${match.name ?: action.query}",
                    )
                } else {
                    SlashCommandDispatchResult.Error(
                        message = context?.getString(UiComponentsR.string.world_chat_error_no_nearby_resident, action.query) ?: "No nearby resident matching \"${action.query}\"",
                        clearInput = false,
                    )
                }
            }

            is SlashCommandAction.SetDrawDistance -> {
                val clamped = onSetDrawDistance(WorldRenderOptimization.clampDrawDistance(action.meters))
                val msg = context?.getString(UiComponentsR.string.world_chat_status_draw_distance_set, clamped.toInt())
                    ?: "Draw distance set to ${clamped.toInt()} m"
                session.appendSystemMessage(msg)
                SlashCommandDispatchResult.Status(msg)
            }

            is SlashCommandAction.SetClientAo -> {
                val enabled = onSetAoEnabled(action.mode)
                val msg = if (enabled) {
                    context?.getString(UiComponentsR.string.world_chat_status_client_ao_enabled) ?: "Client AO enabled"
                } else {
                    context?.getString(UiComponentsR.string.world_chat_status_client_ao_disabled) ?: "Client AO disabled"
                }
                session.appendSystemMessage(msg)
                SlashCommandDispatchResult.Status(msg)
            }

            SlashCommandAction.ClearChat -> {
                onClearChat()
                SlashCommandDispatchResult.Status(context?.getString(UiComponentsR.string.world_chat_status_chat_cleared) ?: "Chat history cleared")
            }

            is SlashCommandAction.EvaluateMath -> {
                val msg = "${action.expression} = ${action.formattedResult}"
                session.appendSystemMessage(msg)
                SlashCommandDispatchResult.Status(msg)
            }

            is SlashCommandAction.RollDice -> {
                val rolled = DiceRoller.roll(action.spec)
                val formatted = rolled.formatForChat()
                if (action.isPrivate) {
                    val privateMsg = context?.getString(UiComponentsR.string.roleplay_dice_private_result, formatted) ?: "(Private) $formatted"
                    session.appendSystemMessage(privateMsg)
                    SlashCommandDispatchResult.Status(privateMsg)
                } else {
                    onSendChat(formatted, range.chatType, 0)
                    SlashCommandDispatchResult.Status(formatted)
                }
            }

            is SlashCommandAction.RezPlatform -> {
                val rawWidth = action.widthMeters ?: defaultRezPlatformSizeMeters
                val clampedWidth = (if (rawWidth.isFinite()) rawWidth else REZ_PLATFORM_DEFAULT_WIDTH_METERS)
                    .coerceIn(REZ_PLATFORM_MIN_WIDTH_METERS, REZ_PLATFORM_MAX_WIDTH_METERS)
                val target = session.rezPlatform(clampedWidth)
                if (target != null) {
                    val widthLabel = LocaleFormatters.formatTrimmedDecimal(
                        value = clampedWidth.toDouble(),
                        maxDecimals = 2,
                    )
                    SlashCommandDispatchResult.Status(
                        context?.getString(ViewerResourceBridge.stringResByName("world_chat_status_rez_platform"), widthLabel)
                            ?: "Rezzed ${widthLabel}m platform beneath avatar",
                    )
                } else {
                    val msg = if (!session.rlva.canRez()) {
                        context?.getString(ViewerResourceBridge.stringResByName("core_notice_rlva_rez_restricted"))
                            ?: "Rezzing objects is blocked by RLVa restrictions."
                    } else {
                        context?.getString(ViewerResourceBridge.stringResByName("world_chat_error_rez_platform_failed"))
                            ?: "Could not rez platform"
                    }
                    SlashCommandDispatchResult.Error(msg, clearInput = true)
                }
            }
        }
    }.getOrElse { err ->
        if (err is CancellationException) throw err
        SlashCommandDispatchResult.Error(
            message = context?.let { err.toUserFacingError(it, fallbackResId = UiComponentsR.string.world_chat_error_command_failed) } ?: "Command failed",
            clearInput = false,
        )
    }
}
