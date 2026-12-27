package app.linkpoint.viewer.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.chat.DiceRoller
import app.linkpoint.core.chat.LocalChatCommandParser
import app.linkpoint.core.chat.SupportedTranslationLanguages
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.ChatDraftKey
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.chat.ChatTranslationController
import app.linkpoint.viewer.chat.MessageTranslationState
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.NearbyChatToastChromeStyle
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.WorldChatBarChromeStyle
import app.linkpoint.viewer.theme.WorldChatBarShadowPolicy
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.hudRecessedOverlaySurface
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.ChatAnnouncementCoalescer
import app.linkpoint.viewer.ui.components.ChatAnnouncementLabels
import app.linkpoint.viewer.ui.components.FrostedBackdropScope
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkifiedMessageText
import app.linkpoint.viewer.ui.components.PipBoyTerminalPromptPrefix
import app.linkpoint.viewer.ui.components.StargateChevronTelemetryAccent
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.TranscriptJumpToBottomPill
import app.linkpoint.viewer.ui.components.TranscriptScrollItem
import app.linkpoint.viewer.ui.components.artDecoSteppedFrame
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.audioCombinedClickable
import app.linkpoint.viewer.ui.components.chatAnnouncementLabels
import app.linkpoint.viewer.ui.components.cyberpunkCornerTicks
import app.linkpoint.viewer.ui.components.cyberpunkTacticalFrameForSurface
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointFocusRing
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.macAquaGel
import app.linkpoint.viewer.ui.components.pipBoyCornerBrackets
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.rememberHighContrastEnabled
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import app.linkpoint.viewer.ui.components.rememberTranscriptAutoScrollState
import app.linkpoint.viewer.ui.components.resolveAccessibleTimeoutMs
import app.linkpoint.viewer.ui.components.resolvePipBoyTacticalAccentColor
import app.linkpoint.viewer.ui.components.retroInputWell
import app.linkpoint.viewer.ui.components.roundedTactileBevel
import app.linkpoint.viewer.ui.components.shouldDismissOverlayOnKeyEvent
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.ui.components.stargateTacticalFrame
import app.linkpoint.viewer.ui.components.themedLiquidGlass
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.voice.AndroidSpeechRecognizerClient
import app.linkpoint.viewer.voice.ChatVoiceDictationController
import app.linkpoint.viewer.voice.DictationState
import app.linkpoint.viewer.world.WorldRenderOptimization
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong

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
)

/**
 * Returns `true` when [raw] starts with a viewer slash command (`/…`) or—while
 * [commandLineEnabled] is `true`—a recognized bare Firestorm chat bar command token.
 * Used to suppress outgoing translation previews, outbound chat queuing, and typing indicators.
 */
internal fun isViewerChatBarCommandInput(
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

internal enum class MathEvalErrorKind(
    @param:StringRes val messageRes: Int,
) {
    DIVISION_BY_ZERO(R.string.world_chat_error_calc_division_by_zero),
    EXPECTED_NUMBER(R.string.world_chat_error_calc_expected_number),
    EXPRESSION_TOO_DEEPLY_NESTED(R.string.world_chat_error_calc_expression_too_deeply_nested),
    INVALID_NUMBER(R.string.world_chat_error_calc_invalid_number),
    MISSING_CLOSING_PARENTHESIS(R.string.world_chat_error_calc_missing_closing_parenthesis),
    RESULT_NOT_FINITE(R.string.world_chat_error_calc_result_not_finite),
    UNEXPECTED_CHARACTER(R.string.world_chat_error_calc_unexpected_character),
    UNEXPECTED_END(R.string.world_chat_error_calc_unexpected_end),
}

internal sealed class MathEvalResult {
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
internal object SafeMathExpressionEvaluator {
    private const val MAX_DEPTH = 64

    fun evaluate(
        expression: String,
    ): MathEvalResult {
        val parser = Parser(expression)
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
        return MathEvalResult.Success(normalized, formatNumber(normalized))
    }

    internal fun formatNumber(value: Double): String {
        val normalized = if (value == 0.0) 0.0 else value
        if (abs(normalized) <= 9_000_000_000_000_000.0 && normalized == normalized.roundToLong().toDouble()) {
            return normalized.roundToLong().toString()
        }
        if (abs(normalized) >= 1e15 || (normalized != 0.0 && abs(normalized) < 1e-9)) {
            return String.format(Locale.ROOT, "%.8g", normalized)
        }
        return String.format(Locale.ROOT, "%.10f", normalized)
            .trimEnd('0')
            .trimEnd('.')
    }

    private class EvalException(
        val reason: String,
        val kind: MathEvalErrorKind,
    ) : RuntimeException(reason)

    private class Parser(private val input: String) {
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
            var hasDot = false
            while (pos < input.length) {
                val ch = input[pos]
                when {
                    ch in '0'..'9' -> {
                        hasDigit = true
                        pos++
                    }

                    ch == '.' && !hasDot -> {
                        hasDot = true
                        pos++
                    }

                    else -> break
                }
            }
            if (!hasDigit) {
                throw EvalException("Expected a number", MathEvalErrorKind.EXPECTED_NUMBER)
            }
            return input.substring(start, pos).toDoubleOrNull()
                ?: throw EvalException("Invalid number", MathEvalErrorKind.INVALID_NUMBER)
        }
    }
}

private fun parseFirestormCommand(
    cmdToken: String,
    argText: String,
    hasSlash: Boolean,
): SlashCommandAction? = when (cmdToken) {
    "gth" -> {
        if (argText.isEmpty()) {
            // Preserve Lumiya backward compatibility: bare `/gth` with no args teleports home.
            if (hasSlash) SlashCommandAction.TeleportHome else null
        } else {
            val altitude = argText.toFloatOrNull()?.takeIf { it.isFinite() && it >= 0f }
            altitude?.let { SlashCommandAction.TeleportToAltitude(it) }
        }
    }

    "gtp" -> {
        if (argText.isEmpty()) {
            null
        } else {
            val tokens = argText.split(Regex("[\\s,/]+")).filter { it.isNotEmpty() }
            val values = tokens.mapNotNull { it.toFloatOrNull()?.takeIf(Float::isFinite) }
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
        val meters = argText.toFloatOrNull()?.takeIf { it.isFinite() && it > 0f }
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
            when (val evaluated = SafeMathExpressionEvaluator.evaluate(argText)) {
                is MathEvalResult.Success -> SlashCommandAction.EvaluateMath(
                    expression = argText,
                    result = evaluated.value,
                    formattedResult = evaluated.formatted,
                )

                is MathEvalResult.Error -> null
            }
        }
    }

    else -> null
}

/**
 * Parses Lumiya & Second Life viewer slash commands (`/tp`, `/home`, `/gth`, `/sethome`,
 * `/landmark`, `/follow`, `/stop`, `/lookat`, `/shout`, `/whisper`, `/say`, `/me`, and `/<channel>`)
 * as well as standard Firestorm chat bar commands (`gth`, `gtp`, `flr`, `tp2cam`, `tp2`, `tph`,
 * `mapto`, `dd`, `cao`, `clrchat`, `calc`, with or without a leading `/` when [commandLineEnabled]
 * is `true`) into a [SlashCommandAction].
 */
fun parseViewerSlashCommand(
    raw: String,
    range: LocalChatRange = LocalChatRange.SAY,
    commandLineEnabled: Boolean = true,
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
        return parseFirestormCommand(cmdToken, argText, hasSlash = false)
    }

    if (cmdToken in FIRESTORM_COMMAND_TOKENS) {
        return parseFirestormCommand(cmdToken, argText, hasSlash = true)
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
            if (argText.isEmpty()) return null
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
            return parseTeleportCommandArg(argText)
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
internal fun mergeDictatedText(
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
internal fun resolveActiveChatChannel(raw: String): Int {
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
internal fun resolveWorldChatChannelLabel(
    raw: String,
    range: LocalChatRange = LocalChatRange.SAY,
    context: Context? = null,
): String {
    val channel = resolveActiveChatChannel(raw)
    if (channel != 0) return context?.getString(R.string.world_chat_channel_label, channel) ?: "Ch $channel"
    val trimmed = raw.trimStart()
    if (trimmed.startsWith("/")) {
        val spaceIdx = trimmed.indexOf(' ')
        val cmd = (if (spaceIdx < 0) trimmed.substring(1) else trimmed.substring(1, spaceIdx)).lowercase()
        when (cmd) {
            "shout" -> return context?.getString(R.string.world_chat_channel_label, 0) ?: "Ch 0"
            "whisper" -> return context?.getString(R.string.world_chat_channel_label, 0) ?: "Ch 0"
            "say" -> return context?.getString(R.string.world_chat_channel_label, 0) ?: "Ch 0"
        }
    }
    return context?.getString(R.string.world_chat_channel_label, 0) ?: "Ch 0"
}

/**
 * Persistent TalkBack `contentDescription` naming the active chat channel and transmission range
 * for [WorldChatBar]'s text input both before and during text entry (WCAG 2.2 SC 3.3.2 & 4.1.2).
 */
internal fun resolveWorldChatInputDescription(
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
        it.getString(R.string.world_chat_input_description_cd, channel, it.getString(effectiveRange.shortLabelRes))
    } ?: "Local chat message on channel $channel (${effectiveRange.shortLabel})"
}

/**
 * Returns a human-readable validation error when [raw] is a malformed slash or chat bar command
 * rejected by [parseViewerSlashCommand], or `null` when [raw] is blank or valid (WCAG 2.2 SC 3.3.1).
 */
internal fun validateSlashCommandError(
    raw: String,
    range: LocalChatRange = LocalChatRange.SAY,
    commandLineEnabled: Boolean = true,
    context: Context? = null,
): String? {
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
            context?.getString(R.string.world_chat_error_usage_gth, prefix) ?: "Usage: ${prefix}gth <altitude>"

        cmdToken == "gtp" ->
            context?.getString(R.string.world_chat_error_usage_gtp, prefix) ?: "Usage: ${prefix}gtp <x> <y> [z]"

        cmdToken == "flr" ->
            context?.getString(R.string.world_chat_error_usage_flr, prefix) ?: "Usage: ${prefix}flr"

        cmdToken == "tp2cam" ->
            context?.getString(R.string.world_chat_error_usage_tp2cam, prefix) ?: "Usage: ${prefix}tp2cam"

        cmdToken == "tp2" ->
            context?.getString(R.string.world_chat_error_usage_tp2, prefix) ?: "Usage: ${prefix}tp2 <resident name>"

        cmdToken == "tph" ->
            context?.getString(R.string.world_chat_error_usage_tph, prefix) ?: "Usage: ${prefix}tph"

        cmdToken == "mapto" ->
            context?.getString(R.string.world_chat_error_usage_mapto, prefix) ?: "Usage: ${prefix}mapto <region> [x y z]"

        cmdToken == "dd" ->
            context?.getString(R.string.world_chat_error_usage_dd, prefix) ?: "Usage: ${prefix}dd <meters>"

        cmdToken == "cao" ->
            context?.getString(R.string.world_chat_error_usage_cao, prefix) ?: "Usage: ${prefix}cao <on|off|toggle>"

        cmdToken == "clrchat" ->
            context?.getString(R.string.world_chat_error_usage_clrchat, prefix) ?: "Usage: ${prefix}clrchat"

        cmdToken == "calc" -> {
            if (argText.isEmpty()) {
                context?.getString(R.string.world_chat_error_usage_calc, prefix) ?: "Usage: ${prefix}calc <expression>"
            } else {
                val evalError = SafeMathExpressionEvaluator.evaluate(argText) as? MathEvalResult.Error
                val err = evalError?.let { error ->
                    val kind = error.kind
                    if (context != null && kind != null) {
                        if (error.detail != null) {
                            context.getString(kind.messageRes, error.detail)
                        } else {
                            context.getString(kind.messageRes)
                        }
                    } else {
                        error.message
                    }
                }
                if (err != null) context?.getString(R.string.world_chat_error_invalid_expression, err) ?: "Invalid expression: $err" else context?.getString(R.string.world_chat_error_usage_calc, prefix) ?: "Usage: ${prefix}calc <expression>"
            }
        }

        cmdToken == "tp" || cmdToken == "teleport" ->
            context?.getString(R.string.world_chat_error_usage_tp) ?: "Usage: /tp x y [z] or /tp Region/x/y/z"

        cmdToken == "follow" ->
            context?.getString(R.string.world_chat_error_usage_follow) ?: "Usage: /follow <resident name>"

        cmdToken == "lookat" ->
            context?.getString(R.string.world_chat_error_usage_lookat) ?: "Usage: /lookat <resident name>"

        cmdToken == "shout" || cmdToken == "whisper" || cmdToken == "say" ->
            context?.getString(R.string.world_chat_error_usage_message_command, cmdToken) ?: "Usage: /$cmdToken <message>"

        cmdToken == "roll" ->
            context?.getString(R.string.world_chat_error_usage_roll) ?: "Usage: /roll [private] <NdS[+/-M]> (e.g. /roll 1d20+4)"

        cmdToken.toIntOrNull() != null ->
            context?.getString(R.string.world_chat_error_usage_message_after_channel, cmdToken) ?: "Enter a message after /$cmdToken"

        else ->
            context?.getString(R.string.world_chat_error_invalid_slash_command, trimmed) ?: "Invalid slash command: $trimmed"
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

private fun parseTeleportCommandArg(argText: String): SlashCommandAction? {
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
    val numericTokens = argText
        .split(Regex("[\\s,/]+"))
        .filter { it.isNotEmpty() }
    if (numericTokens.size in 2..3 && numericTokens.all { it.toFloatOrNull() != null }) {
        val x = numericTokens[0].toFloat()
        val y = numericTokens[1].toFloat()
        val z = numericTokens.getOrNull(2)?.toFloat()
        return SlashCommandAction.TeleportLocalCoords(x = x, y = y, z = z)
    }

    // 3. Check "RegionName/x/y/z" or "RegionName/x/y"
    if ('/' in argText) {
        val slashParts = argText.split('/').map { it.trim() }.filter { it.isNotEmpty() }
        if (slashParts.size >= 3) {
            val maybeX = slashParts.getOrNull(1)?.toFloatOrNull()
            val maybeY = slashParts.getOrNull(2)?.toFloatOrNull()
            val maybeZ = slashParts.getOrNull(3)?.toFloatOrNull() ?: 25f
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
        val last = spaceTokens.last().toFloatOrNull()
        val prev = spaceTokens[spaceTokens.size - 2].toFloatOrNull()
        val prev2 = if (spaceTokens.size >= 4) spaceTokens[spaceTokens.size - 3].toFloatOrNull() else null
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
 * Structured outcome returned by [dispatchChatOrSlashCommand] so callers can announce valid
 * slash-command confirmations politely (`LiveRegionMode.Polite`), announce unmatched resident
 * queries or errors assertively (`LiveRegionMode.Assertive`), and preserve input text on error.
 */
sealed class SlashCommandDispatchResult {
    abstract val clearInput: Boolean

    data object Ignored : SlashCommandDispatchResult() {
        override val clearInput: Boolean = false
    }

    data object ChatSent : SlashCommandDispatchResult() {
        override val clearInput: Boolean = true
    }

    data class Status(val message: String) : SlashCommandDispatchResult() {
        override val clearInput: Boolean = true
    }

    data class Error(
        val message: String,
        override val clearInput: Boolean = false,
    ) : SlashCommandDispatchResult()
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

internal fun dispatchChatOrSlashCommand(
    session: ViewerSession,
    raw: String,
    range: LocalChatRange = LocalChatRange.SAY,
    scope: CoroutineScope? = null,
    commandLineEnabled: Boolean = true,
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
    onSendChat = onSendChat,
    onFocusCameraTarget = onFocusCameraTarget,
    onStopAutoPilot = onStopAutoPilot,
    cameraEyeProvider = cameraEyeProvider,
    onSetDrawDistance = onSetDrawDistance,
    onSetAoEnabled = onSetAoEnabled,
    onClearChat = onClearChat,
).clearInput

internal fun dispatchChatOrSlashCommandResult(
    session: ViewerSession,
    raw: String,
    range: LocalChatRange = LocalChatRange.SAY,
    scope: CoroutineScope? = null,
    context: Context? = null,
    commandLineEnabled: Boolean = true,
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
                        context?.getString(R.string.world_chat_status_teleport_coords, clampedX.toInt(), clampedY.toInt(), targetZ.toInt())
                            ?: "Teleporting to ${clampedX.toInt()}, ${clampedY.toInt()}, ${targetZ.toInt()}",
                    )
                } else {
                    val msg = if (!session.rlva.canTeleportLocation()) {
                        context?.getString(R.string.world_chat_error_teleport_location_rlva) ?: "Teleporting by location is restricted by RLVa"
                    } else {
                        context?.getString(R.string.world_chat_error_teleport_local_not_started) ?: "Local teleport could not be started"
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
                        context?.getString(R.string.world_chat_status_teleport_altitude, clampedZ.toInt())
                            ?: "Teleporting to altitude ${clampedZ.toInt()} m",
                    )
                } else {
                    val msg = if (!session.rlva.canTeleportLocation()) {
                        context?.getString(R.string.world_chat_error_teleport_location_rlva) ?: "Teleporting by location is restricted by RLVa"
                    } else {
                        context?.getString(R.string.world_chat_error_teleport_altitude_not_started) ?: "Altitude teleport could not be started"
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
                        message = context?.getString(R.string.world_chat_error_terrain_height_unloaded) ?: "Terrain height is not loaded yet",
                        clearInput = false,
                    )
                } else {
                    val clampedZ = groundZ.coerceIn(0f, 4096f)
                    val ok = session.teleportLocal(x, y, clampedZ)
                    if (ok) {
                        SlashCommandDispatchResult.Status(
                            context?.getString(R.string.world_chat_status_teleport_ground, clampedZ.toInt())
                                ?: "Teleporting to ground (${clampedZ.toInt()} m)",
                        )
                    } else {
                        val msg = if (!session.rlva.canTeleportLocation()) {
                            context?.getString(R.string.world_chat_error_teleport_location_rlva) ?: "Teleporting by location is restricted by RLVa"
                        } else {
                            context?.getString(R.string.world_chat_error_teleport_ground_not_started) ?: "Ground teleport could not be started"
                        }
                        SlashCommandDispatchResult.Error(msg, clearInput = true)
                    }
                }
            }

            SlashCommandAction.TeleportToCamera -> {
                val eye = cameraEyeProvider()
                if (eye == null || !eye.x.isFinite() || !eye.y.isFinite() || !eye.z.isFinite()) {
                    SlashCommandDispatchResult.Error(
                        message = context?.getString(R.string.world_chat_error_camera_position_unavailable) ?: "3D camera position is unavailable",
                        clearInput = false,
                    )
                } else {
                    val clampedX = eye.x.coerceIn(0f, 256f)
                    val clampedY = eye.y.coerceIn(0f, 256f)
                    val clampedZ = eye.z.coerceIn(0f, 4096f)
                    val ok = session.teleportLocal(clampedX, clampedY, clampedZ)
                    if (ok) {
                        SlashCommandDispatchResult.Status(
                            context?.getString(R.string.world_chat_status_teleport_camera, clampedX.toInt(), clampedY.toInt(), clampedZ.toInt())
                                ?: "Teleporting to camera (${clampedX.toInt()}, ${clampedY.toInt()}, ${clampedZ.toInt()})",
                        )
                    } else {
                        val msg = if (!session.rlva.canTeleportLocation()) {
                            context?.getString(R.string.world_chat_error_teleport_location_rlva) ?: "Teleporting by location is restricted by RLVa"
                        } else {
                            context?.getString(R.string.world_chat_error_teleport_camera_not_started) ?: "Camera teleport could not be started"
                        }
                        SlashCommandDispatchResult.Error(msg, clearInput = true)
                    }
                }
            }

            is SlashCommandAction.TeleportToResident -> {
                val match = session.nearby.value.firstOrNull {
                    it.id != session.selfId &&
                        it.name?.contains(action.query, ignoreCase = true) == true
                }
                if (match != null) {
                    val ok = session.teleportToAvatar(match.id)
                    if (ok) {
                        SlashCommandDispatchResult.Status(
                            context?.getString(R.string.world_chat_status_teleport_target, match.name ?: action.query)
                                ?: "Teleporting to ${match.name ?: action.query}",
                        )
                    } else {
                        val msg = if (!session.rlva.canTeleportLocation()) {
                            context?.getString(R.string.world_chat_error_teleport_location_rlva) ?: "Teleporting by location is restricted by RLVa"
                        } else {
                            context?.getString(R.string.world_chat_error_teleport_target_failed, match.name ?: action.query)
                                ?: "Could not teleport to ${match.name ?: action.query}"
                        }
                        SlashCommandDispatchResult.Error(msg, clearInput = false)
                    }
                } else {
                    SlashCommandDispatchResult.Error(
                        message = context?.getString(R.string.world_chat_error_no_nearby_resident, action.query) ?: "No nearby resident matching \"${action.query}\"",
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
                            val reason = context?.let { err.toUserFacingError(it, fallbackResId = R.string.world_chat_error_region_lookup_failed) } ?: "Region lookup failed"
                            session.appendSystemMessage(
                                context?.getString(R.string.world_chat_error_teleport_region_failed, action.regionName, reason)
                                    ?: "Teleport to \"${action.regionName}\" failed: $reason",
                            )
                        }
                    }
                    SlashCommandDispatchResult.Status(
                        context?.getString(R.string.world_chat_status_teleport_target, action.regionName)
                            ?: "Teleporting to ${action.regionName}",
                    )
                } else {
                    val curRegion = session.region.value?.name
                    if (curRegion != null && curRegion.equals(action.regionName, ignoreCase = true)) {
                        val _ = session.teleportLocal(clampedX, clampedY, clampedZ)
                        SlashCommandDispatchResult.Status(
                            context?.getString(R.string.world_chat_status_teleport_target, action.regionName)
                                ?: "Teleporting to ${action.regionName}",
                        )
                    } else {
                        val msg = context?.getString(R.string.world_chat_error_teleport_region_not_started, action.regionName)
                            ?: "Teleport to \"${action.regionName}\" could not be started"
                        session.appendSystemMessage(msg)
                        SlashCommandDispatchResult.Error(msg, clearInput = true)
                    }
                }
            }

            SlashCommandAction.TeleportHome -> {
                session.teleportHome()
                SlashCommandDispatchResult.Status(context?.getString(R.string.world_chat_status_teleport_home) ?: "Teleporting home")
            }

            SlashCommandAction.SetHomeHere -> {
                session.setHomeHere()
                SlashCommandDispatchResult.Status(context?.getString(R.string.world_chat_status_home_set) ?: "Home location set")
            }

            is SlashCommandAction.CreateLandmarkHere -> {
                session.createLandmarkHere(action.name)
                val label = action.name?.takeIf { it.isNotBlank() }
                SlashCommandDispatchResult.Status(
                    if (label != null) {
                        context?.getString(R.string.world_chat_status_landmark_created_named, label) ?: "Landmark \"$label\" created"
                    } else {
                        context?.getString(R.string.world_chat_status_landmark_created) ?: "Landmark created"
                    },
                )
            }

            SlashCommandAction.StopAutoPilot -> onStopAutoPilot(
                context?.getString(R.string.world_chat_status_autopilot_stopped)
                    ?: "Auto-Pilot stopped",
            ).let {
                SlashCommandDispatchResult.Status(context?.getString(R.string.world_chat_status_autopilot_stopped) ?: "Auto-Pilot stopped")
            }

            is SlashCommandAction.FollowResident -> {
                val match = session.nearby.value.firstOrNull {
                    it.name?.contains(action.query, ignoreCase = true) == true
                }
                if (match != null) {
                    val ok = session.startFollowAvatar(match.id, match.name)
                    if (ok) {
                        SlashCommandDispatchResult.Status(
                            context?.getString(R.string.world_chat_status_following, match.name ?: action.query)
                                ?: "Following ${match.name ?: action.query}",
                        )
                    } else {
                        val msg = if (session.isSeated.value) {
                            context?.getString(R.string.core_notice_stand_up_before_moving) ?: "Stand up before moving"
                        } else {
                            context?.getString(R.string.core_notice_resident_not_nearby) ?: "Resident is not nearby to follow"
                        }
                        SlashCommandDispatchResult.Error(msg, clearInput = false)
                    }
                } else {
                    SlashCommandDispatchResult.Error(
                        message = context?.getString(R.string.world_chat_error_no_nearby_resident, action.query) ?: "No nearby resident matching \"${action.query}\"",
                        clearInput = false,
                    )
                }
            }

            is SlashCommandAction.LookAtResident -> {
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
                        context?.getString(R.string.world_chat_status_looking_at, match.name ?: action.query)
                            ?: "Looking at ${match.name ?: action.query}",
                    )
                } else {
                    SlashCommandDispatchResult.Error(
                        message = context?.getString(R.string.world_chat_error_no_nearby_resident, action.query) ?: "No nearby resident matching \"${action.query}\"",
                        clearInput = false,
                    )
                }
            }

            is SlashCommandAction.SetDrawDistance -> {
                val clamped = onSetDrawDistance(WorldRenderOptimization.clampDrawDistance(action.meters))
                val msg = context?.getString(R.string.world_chat_status_draw_distance_set, clamped.toInt())
                    ?: "Draw distance set to ${clamped.toInt()} m"
                session.appendSystemMessage(msg)
                SlashCommandDispatchResult.Status(msg)
            }

            is SlashCommandAction.SetClientAo -> {
                val enabled = onSetAoEnabled(action.mode)
                val msg = if (enabled) {
                    context?.getString(R.string.world_chat_status_client_ao_enabled) ?: "Client AO enabled"
                } else {
                    context?.getString(R.string.world_chat_status_client_ao_disabled) ?: "Client AO disabled"
                }
                session.appendSystemMessage(msg)
                SlashCommandDispatchResult.Status(msg)
            }

            SlashCommandAction.ClearChat -> {
                onClearChat()
                SlashCommandDispatchResult.Status(context?.getString(R.string.world_chat_status_chat_cleared) ?: "Chat history cleared")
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
                    val privateMsg = context?.getString(R.string.roleplay_dice_private_result, formatted) ?: "(Private) $formatted"
                    session.appendSystemMessage(privateMsg)
                    SlashCommandDispatchResult.Status(privateMsg)
                } else {
                    onSendChat(formatted, range.chatType, 0)
                    SlashCommandDispatchResult.Status(formatted)
                }
            }
        }
    }.getOrElse { err ->
        if (err is CancellationException) throw err
        SlashCommandDispatchResult.Error(
            message = context?.let { err.toUserFacingError(it, fallbackResId = R.string.world_chat_error_command_failed) } ?: "Command failed",
            clearInput = false,
        )
    }
}

/**
 * Pure, JVM-testable queue for transient nearby local chat overlay pills above the collapsed
 * [WorldChatBar]. Suppresses pre-existing scrollback loaded before mount, filters outgoing
 * and muted lines, caps visible items to [maxVisible] (default 3), and auto-expires each line
 * after [timeoutMs] (default 8 seconds).
 */
internal class NearbyChatToastQueue(
    val maxVisible: Int = DEFAULT_MAX_VISIBLE,
    timeoutMs: Long = DEFAULT_TIMEOUT_MS,
) {
    var timeoutMs: Long = timeoutMs.coerceAtLeast(0L)
        private set

    private var initialized = false
    private var lastSeenId: Long = Long.MIN_VALUE
    private val active = ArrayList<NearbyChatToastItem>()

    /** Updates the timeout applied to newly ingested toasts without resetting [lastSeenId]. */
    fun updateTimeoutMs(newTimeoutMs: Long) {
        timeoutMs = newTimeoutMs.coerceAtLeast(0L)
    }

    private fun computeExpiresAtMs(nowMs: Long): Long = if (timeoutMs == Long.MAX_VALUE || nowMs > Long.MAX_VALUE - timeoutMs) {
        Long.MAX_VALUE
    } else {
        nowMs + timeoutMs
    }

    /** Returns a snapshot of currently active toast items from oldest to newest. */
    fun activeItems(): List<NearbyChatToastItem> = active.toList()

    /** Clears active toast items without resetting the high-water mark. */
    fun clear(): List<NearbyChatToastItem> {
        active.clear()
        return emptyList()
    }

    /**
     * Ingests a snapshot of chat entries at [nowMs]. On the first call, records the high-water
     * mark so pre-existing scrollback never triggers fading toasts. When [suppress] is `true`,
     * advances the high-water mark and clears any active toasts so messages read while the
     * mini-feed or full Chat tab is open never replay later.
     */
    fun ingest(
        entries: List<ChatEntry>,
        mutedIds: Set<UUID> = emptySet(),
        nowMs: Long,
        suppress: Boolean = false,
    ): List<NearbyChatToastItem> {
        if (!initialized) {
            initialized = true
            lastSeenId = entries.maxOfOrNull { it.id } ?: Long.MIN_VALUE
            active.clear()
            return emptyList()
        }

        active.removeAll { item ->
            (item.expiresAtMs < Long.MAX_VALUE && item.expiresAtMs <= nowMs) ||
                (item.entry.fromId != null && item.entry.fromId in mutedIds)
        }

        var firstNewIndex = entries.size
        for (idx in entries.lastIndex downTo 0) {
            if (entries[idx].id <= lastSeenId) break
            firstNewIndex = idx
        }

        for (idx in firstNewIndex until entries.size) {
            val entry = entries[idx]
            if (entry.id <= lastSeenId) continue
            lastSeenId = entry.id
            if (suppress) continue
            if (!isWorldChatLocalKind(entry.kind)) {
                continue
            }
            if (entry.outgoing) continue
            if (entry.fromId != null && entry.fromId in mutedIds) continue
            if (entry.text.isBlank()) continue
            active += NearbyChatToastItem(entry = entry, expiresAtMs = computeExpiresAtMs(nowMs))
        }

        if (suppress) {
            active.clear()
            return emptyList()
        }

        while (active.size > maxVisible) {
            active.removeAt(0)
        }
        return active.toList()
    }

    /** Removes all toast items whose expiry timestamp is `<= nowMs` and returns remaining items. */
    fun pruneExpired(nowMs: Long): List<NearbyChatToastItem> {
        active.removeAll { it.expiresAtMs < Long.MAX_VALUE && it.expiresAtMs <= nowMs }
        return active.toList()
    }

    /** Returns milliseconds until the earliest expiring active toast, or `null` when none expire. */
    fun nextExpiryDelayMs(nowMs: Long): Long? {
        val earliest = active.asSequence()
            .map { it.expiresAtMs }
            .filter { it < Long.MAX_VALUE }
            .minOrNull() ?: return null
        return (earliest - nowMs).coerceAtLeast(0L)
    }

    companion object {
        const val DEFAULT_MAX_VISIBLE = 3
        const val DEFAULT_TIMEOUT_MS = 8_000L
    }
}

internal const val WORLD_CHAT_MINI_FEED_LIMIT = 12

internal fun isWorldChatLocalKind(kind: ChatKind): Boolean = kind == ChatKind.LOCAL || kind == ChatKind.OBJECT_IM || kind == ChatKind.SYSTEM

/**
 * Collects up to [limit] most recent unmuted local/object/system chat entries in chronological
 * order by scanning backward from the tail of [allChat], avoiding a full-history filtered copy.
 */
internal fun collectRecentLocalLines(
    allChat: List<ChatEntry>,
    mutedIds: Set<UUID>,
    limit: Int = WORLD_CHAT_MINI_FEED_LIMIT,
): List<ChatEntry> {
    if (limit <= 0 || allChat.isEmpty()) return emptyList()
    val recent = ArrayList<ChatEntry>(minOf(limit, allChat.size))
    var idx = allChat.lastIndex
    while (idx >= 0 && recent.size < limit) {
        val entry = allChat[idx]
        if (isWorldChatLocalKind(entry.kind) && (entry.fromId == null || entry.fromId !in mutedIds)) {
            recent += entry
        }
        idx--
    }
    if (recent.size > 1) {
        recent.reverse()
    }
    return recent
}

/**
 * Formats the unread badge label for `world_chat_history_toggle` (`"1"`..`"99"`, `"99+"`),
 * returning `null` when [showFeed] is `true` or [localUnreadCount] is `<= 0`.
 */
internal fun worldChatUnreadBadgeLabel(
    localUnreadCount: Int,
    showFeed: Boolean,
): String? = if (showFeed) null else formatShellBadgeCount(localUnreadCount)

@Composable
internal fun WorldChatDictationStatusBanner(
    listeningState: DictationState.Listening,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val listeningLabel = if (listeningState.voiceMicTemporarilyMuted) {
        stringResource(R.string.world_world_chat_bar_dictate_listening_voice_muted)
    } else {
        stringResource(R.string.world_world_chat_bar_dictate_listening)
    }
    ThemedSurface(
        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
        shape = MaterialTheme.shapes.small,
        containerColor = cs.primaryContainer,
        contentColor = cs.onPrimaryContainer,
        modifier = modifier
            .fillMaxWidth()
            .testTag("world_chat_dictate_status")
            .linkpointPoliteStatus(listeningLabel),
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = LocalLinkpointDensity.current.listSpacing,
                vertical = LocalLinkpointDensity.current.microSpacing,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            Icon(
                imageVector = LinkpointIcons.Media.VoiceMic,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = listeningLabel,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun rememberWorldChatDictationController(host: ViewerHost): ChatVoiceDictationController {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val controller = remember(
        context,
        host.session.voice,
        host.spokenReadout,
        host.audioFocusCoordinator,
        host.systemAudioPolicyGate,
    ) {
        ChatVoiceDictationController(
            context = context,
            voiceController = host.session.voice,
            onListeningStateChanged = host.spokenReadout::onDictationStateChanged,
            audioFocusCoordinator = host.audioFocusCoordinator,
            systemAudioPolicyGate = host.systemAudioPolicyGate,
        )
    }
    DisposableEffect(lifecycleOwner, controller) {
        lifecycleOwner.lifecycle.addObserver(controller)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(controller)
            controller.release()
        }
    }
    return controller
}

/**
 * Persistent bottom local-chat dock for the 3D `WorldScreen`.
 * Lets residents speak in local chat (`Say`, `Shout`, `Whisper`, or `/channel`), view recent
 * nearby lines in a compact collapsible feed, and always stays flush above the soft keyboard
 * via the host shell's edge-to-edge IME insets.
 */
@Composable
fun WorldChatBar(
    host: ViewerHost,
    focusRequester: FocusRequester,
    onOpenFullChat: () -> Unit,
    modifier: Modifier = Modifier,
    onMessageSent: () -> Unit = {},
    onDismissed: () -> Unit = {},
    compactLayout: Boolean = false,
    barMinHeight: Dp = HUD_MIN_TOUCH_TARGET,
    feedExpanded: Boolean? = null,
    onFeedExpandedChange: ((Boolean) -> Unit)? = null,
    onInputBarHeightChanged: ((Int) -> Unit)? = null,
    onOpenCommandPaletteVoice: (() -> Unit)? = null,
    recessed: Boolean = false,
    suppressAccessoryStrips: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val pack = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val context = LocalContext.current
    val performHaptic = rememberHapticPerformer()
    val focusManager = LocalFocusManager.current
    val reducedMotion = rememberReducedMotionEnabled()
    val highContrast = rememberHighContrastEnabled()

    val allChat by host.session.chat.collectAsStateWithLifecycle()
    val mutedIds by host.session.mutedIds.collectAsStateWithLifecycle()
    val connState by host.session.state.collectAsStateWithLifecycle()
    val chatScreenVisible by host.chatScreenVisible.collectAsStateWithLifecycle()
    val unreadLocalCount by host.session.unreadLocalChat.collectAsStateWithLifecycle()
    val autoSendDictatedChat by host.autoSendDictatedChat.collectAsStateWithLifecycle()
    val chatBarCommandLineEnabled by host.chatBarCommandLineEnabled.collectAsStateWithLifecycle()
    val localAutoTranslate by host.chatTranslationLocalAuto.collectAsStateWithLifecycle()
    val targetLanguage by host.chatTranslationTargetLanguage.collectAsStateWithLifecycle()
    val detectedLanguages = host.chatTranslationController.conversationDetectedLanguages.collectAsStateWithLifecycle()
    val detectedLocalLanguage by remember(detectedLanguages) {
        derivedStateOf { detectedLanguages.value[ChatTranslationController.LOCAL_CONVERSATION_ID] }
    }
    val pendingDownloadPrompt by host.chatTranslationController.pendingDownloadPrompt.collectAsStateWithLifecycle()

    val speechRecognitionAvailable = remember(context) {
        AndroidSpeechRecognizerClient.isRecognitionAvailable(context)
    }
    val dictationController = rememberWorldChatDictationController(host)
    val dictationState by dictationController.state.collectAsStateWithLifecycle()

    val recentLocalLines = remember(allChat, mutedIds) {
        collectRecentLocalLines(allChat, mutedIds)
    }

    LaunchedEffect(localAutoTranslate, targetLanguage, recentLocalLines) {
        if (localAutoTranslate) {
            recentLocalLines.forEach { entry ->
                if (!entry.outgoing && entry.kind != ChatKind.SYSTEM) {
                    host.chatTranslationController.autoTranslateIncoming(
                        conversationId = ChatTranslationController.LOCAL_CONVERSATION_ID,
                        messageId = entry.id,
                        rawText = entry.text,
                        isOutgoing = false,
                        isSystemMessage = false,
                    )
                }
            }
        }
    }

    var text by rememberSaveable { mutableStateOf("") }
    val range by host.localChatRange.collectAsStateWithLifecycle()
    val oocMode by host.roleplayOocMode.collectAsStateWithLifecycle()
    val oocStyle by host.roleplayOocStyle.collectAsStateWithLifecycle()
    var roleplayStripExpanded by rememberSaveable { mutableStateOf(false) }
    var showPersonaStudio by remember { mutableStateOf(false) }
    var showIcLogExport by remember { mutableStateOf(false) }
    var replyTranslateEnabled by rememberSaveable { mutableStateOf(false) }
    var selectedReplyLanguage by rememberSaveable { mutableStateOf<String?>(null) }
    var showReplyLanguagePicker by remember { mutableStateOf(false) }
    val effectiveReplyLanguage = selectedReplyLanguage
        ?: detectedLocalLanguage?.takeIf { it != targetLanguage }
        ?: if (targetLanguage == "en") "es" else "en"
    val outgoingPreview = rememberOutgoingTranslationPreview(
        host = host,
        enabled = replyTranslateEnabled,
        draftText = text,
        replyLanguageCode = effectiveReplyLanguage,
        isLocalChat = true,
    )
    var internalShowFeed by rememberSaveable { mutableStateOf(false) }
    val showFeed = feedExpanded ?: internalShowFeed
    fun setShowFeed(expanded: Boolean) {
        internalShowFeed = expanded
        onFeedExpandedChange?.invoke(expanded)
    }
    var inputFocused by remember { mutableStateOf(false) }
    var commandError by rememberSaveable { mutableStateOf<String?>(null) }
    var dictationBaseText by rememberSaveable { mutableStateOf("") }
    var lastHandledDictationSeq by remember(dictationController) { mutableLongStateOf(0L) }

    LaunchedEffect(text, inputFocused, connState, chatBarCommandLineEnabled) {
        val shouldType = connState == ConnectionState.CONNECTED &&
            inputFocused &&
            text.isNotBlank() &&
            !text.trimStart().startsWith("/") &&
            !isViewerChatBarCommandInput(text, chatBarCommandLineEnabled)
        if (shouldType) {
            host.session.setLocalChatTyping(true)
            delay(TYPING_IDLE_TIMEOUT_MS)
            host.session.setLocalChatTyping(false)
        } else {
            host.session.setLocalChatTyping(false)
        }
    }
    DisposableEffect(host) {
        onDispose {
            host.session.setLocalChatTyping(false)
        }
    }

    val chatAnnounceLabels = chatAnnouncementLabels()
    val coalescer = remember(chatAnnounceLabels) { ChatAnnouncementCoalescer(labels = chatAnnounceLabels) }
    var liveChatAnnouncement by remember { mutableStateOf("") }
    var pendingVersion by remember { mutableIntStateOf(0) }
    var slashStatusAnnouncement by remember { mutableStateOf("") }
    var slashErrorAnnouncement by remember { mutableStateOf("") }
    val suppressChatSpeech = inputFocused || chatScreenVisible

    val accessibilityManager = LocalAccessibilityManager.current
    val toastTimeoutMs = resolveAccessibleTimeoutMs(
        baseTimeoutMs = NearbyChatToastQueue.DEFAULT_TIMEOUT_MS,
        accessibilityManager = accessibilityManager,
        containsText = true,
        containsControls = true,
    )
    val toastQueue = remember(host.session) { NearbyChatToastQueue(timeoutMs = toastTimeoutMs) }
    SideEffect {
        toastQueue.updateTimeoutMs(toastTimeoutMs)
    }
    var activeToasts by remember(host.session) { mutableStateOf<List<NearbyChatToastItem>>(emptyList()) }
    val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val localTypingPeers by host.session.localTypingPeers.collectAsStateWithLifecycle()
    val hideNearbyNames = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canShowNames()
    }

    fun openMiniFeed() {
        setShowFeed(true)
        activeToasts = toastQueue.clear()
        host.session.markLocalChatRead()
    }

    LaunchedEffect(allChat, mutedIds, showFeed, chatScreenVisible) {
        activeToasts = toastQueue.ingest(
            entries = allChat,
            mutedIds = mutedIds,
            nowMs = System.currentTimeMillis(),
            suppress = showFeed || chatScreenVisible,
        )
    }

    LaunchedEffect(activeToasts) {
        while (true) {
            val waitMs = toastQueue.nextExpiryDelayMs(System.currentTimeMillis()) ?: break
            if (waitMs > 0L) {
                delay(waitMs)
            }
            val pruned = toastQueue.pruneExpired(System.currentTimeMillis())
            if (pruned != activeToasts) {
                activeToasts = pruned
                break
            }
            delay(16L)
        }
    }

    LaunchedEffect(showFeed, unreadLocalCount) {
        if (showFeed && unreadLocalCount > 0) {
            host.session.markLocalChatRead()
        }
    }

    LaunchedEffect(allChat, mutedIds, suppressChatSpeech) {
        if (
            coalescer.ingest(
                entries = allChat,
                mutedIds = mutedIds,
                suppress = suppressChatSpeech,
                entryFilter = { isWorldChatLocalKind(it.kind) },
            )
        ) {
            val now = System.currentTimeMillis()
            val immediate = coalescer.flush(now)
            if (immediate != null) {
                liveChatAnnouncement = immediate
            } else {
                pendingVersion++
            }
        }
    }

    LaunchedEffect(pendingVersion, suppressChatSpeech) {
        if (suppressChatSpeech) {
            coalescer.discardPending()
        } else if (coalescer.hasPending) {
            val waitMs = coalescer.remainingDelayMs(System.currentTimeMillis())
            if (waitMs > 0L) delay(waitMs)
            if (!inputFocused && !chatScreenVisible) {
                coalescer.flush(System.currentTimeMillis(), force = true)?.let {
                    liveChatAnnouncement = it
                }
            }
        }
    }

    val isTopPivot = worldChatBarUsesTopPivotChrome(pack.navChrome)
    val feedShape: Shape = if (isTopPivot) RectangleShape else look.feedShape
    val containerColor = when {
        recessed -> cs.hudRecessedOverlaySurface(look)
        pack.navChrome == NavChrome.M3_EXPRESSIVE -> look.panelSurface.copy(alpha = 1f)
        else -> look.panelSurface
    }
    val border: BorderStroke? = resolveWorldChatBarBorder(
        pack = pack,
        look = look,
        inputFocused = inputFocused,
    )
    val chatBarSurfaceConfig = resolveWorldChatBarSurfaceConfig(
        navChrome = pack.navChrome,
        look = look,
        inputFocused = inputFocused,
        glassEnabled = glassEnabled,
        colorScheme = cs,
        recessed = recessed,
        extra = lp,
        highContrast = highContrast,
    )
    val chatBarContentColors = resolveWorldChatBarContentColors(
        colorScheme = cs,
        look = look,
        extra = lp,
        glassEnabled = glassEnabled,
        recessed = recessed,
        highContrast = highContrast,
    )

    val scope = rememberCoroutineScope()
    val canSend = connState == ConnectionState.CONNECTED && text.isNotBlank()
    val autoReplace = rememberChatAutoReplaceController(
        host = host,
        text = text,
        onTextChange = {
            text = it
            commandError = null
        },
        isLocalChat = true,
    )
    val composerAssist = rememberChatComposerAssistController(host, ChatDraftKey.Local, autoReplace)
    val recentEmojiShortcodes by host.recentEmojiShortcodes.collectAsStateWithLifecycle()
    var emojiPickerOpen by rememberSaveable { mutableStateOf(false) }

    fun sendCurrentMessage(overrideText: String = text) {
        if (dictationState is DictationState.Listening) {
            dictationController.cancel()
        }
        if (connState != ConnectionState.CONNECTED) return
        host.session.setLocalChatTyping(false)
        val expandedText = autoReplace.expandForSend(overrideText)
        val payloadText = if (
            replyTranslateEnabled &&
            overrideText == text &&
            !isViewerChatBarCommandInput(expandedText, chatBarCommandLineEnabled) &&
            !outgoingPreview.isExcluded &&
            !outgoingPreview.translatedText.isNullOrBlank()
        ) {
            outgoingPreview.translatedText
        } else {
            expandedText
        }
        fun finishSentInput() {
            composerAssist.recordSent(expandedText)
            text = ""
            autoReplace.resetTransientState()
            focusManager.clearFocus()
            onMessageSent()
        }
        when (val result = dispatchChatOrSlashCommand(host, payloadText, range, scope, context = context)) {
            SlashCommandDispatchResult.Ignored -> {
                commandError = validateSlashCommandError(
                    raw = payloadText,
                    range = range,
                    commandLineEnabled = chatBarCommandLineEnabled,
                    context = context,
                )
            }

            SlashCommandDispatchResult.ChatSent -> {
                slashErrorAnnouncement = ""
                commandError = null
                performHaptic(HapticEffect.CONFIRM)
                finishSentInput()
            }

            is SlashCommandDispatchResult.Status -> {
                slashErrorAnnouncement = ""
                slashStatusAnnouncement = result.message
                commandError = null
                performHaptic(HapticEffect.CONFIRM)
                finishSentInput()
            }

            is SlashCommandDispatchResult.Error -> {
                slashErrorAnnouncement = result.message
                commandError = result.message
                if (result.clearInput) finishSentInput()
            }
        }
    }

    val micPermissionDeniedMsg = stringResource(R.string.world_world_chat_bar_dictate_permission_denied)
    fun startDictation() {
        dictationBaseText = text
        commandError = null
        slashErrorAnnouncement = ""
        performHaptic(HapticEffect.TOGGLE_ON)
        dictationController.startListening()
    }

    val dictateMicRequester = rememberMicrophonePermissionRequester(
        host = host,
        reason = MicrophonePermissionReason.DICTATION,
    )

    LaunchedEffect(dictationState) {
        when (val ds = dictationState) {
            is DictationState.Listening -> {
                if (ds.partialText.isNotEmpty()) {
                    text = mergeDictatedText(dictationBaseText, ds.partialText)
                    commandError = null
                }
            }

            is DictationState.Result -> {
                if (ds.sequence != lastHandledDictationSeq) {
                    lastHandledDictationSeq = ds.sequence
                    val merged = mergeDictatedText(dictationBaseText, ds.finalText)
                    text = merged
                    commandError = null
                    dictationController.acknowledgeOutcome()
                    if (autoSendDictatedChat && connState == ConnectionState.CONNECTED && merged.isNotBlank()) {
                        sendCurrentMessage(overrideText = merged)
                    } else {
                        performHaptic(HapticEffect.CONFIRM)
                    }
                }
            }

            is DictationState.Error -> {
                if (ds.sequence != lastHandledDictationSeq) {
                    lastHandledDictationSeq = ds.sequence
                    performHaptic(HapticEffect.REJECT)
                    val dictationError = ds.message.asString(context)
                    commandError = dictationError
                    slashErrorAnnouncement = dictationError
                    dictationController.acknowledgeOutcome()
                }
            }

            DictationState.Idle -> Unit
        }
    }

    if (!chatScreenVisible) {
        pendingDownloadPrompt?.let { prompt ->
            ModelDownloadConfirmationDialog(
                prompt = prompt,
                onConfirm = { host.chatTranslationController.confirmPendingModelDownload(allowMetered = true) },
                onDismiss = { host.chatTranslationController.dismissPendingModelDownload() },
            )
        }
    }

    if (showReplyLanguagePicker) {
        TranslationTargetLanguageSheet(
            selectedCode = effectiveReplyLanguage,
            onSelect = { code ->
                selectedReplyLanguage = code
                showReplyLanguagePicker = false
            },
            onDismiss = { showReplyLanguagePicker = false },
        )
    }

    if (showPersonaStudio) {
        PersonaStudioSheet(
            host = host,
            onDismiss = { showPersonaStudio = false },
            onOpenIcLogExport = {
                showPersonaStudio = false
                showIcLogExport = true
            },
        )
    }

    if (showIcLogExport) {
        ChatLogHistorySheet(
            host = host,
            onDismiss = { showIcLogExport = false },
            initialChannelKey = app.linkpoint.viewer.data.ChatLogStore.CHANNEL_LOCAL,
            initialIcOnly = true,
        )
    }

    val compactSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("world_chat_bar"),
        verticalArrangement = Arrangement.spacedBy(compactSpacing),
    ) {
        if (liveChatAnnouncement.isNotBlank()) {
            Box(
                modifier = Modifier
                    .size(1.dp)
                    .linkpointPoliteStatus(liveChatAnnouncement)
                    .testTag("world_chat_live_region"),
            )
        }
        if (slashStatusAnnouncement.isNotBlank()) {
            Box(
                modifier = Modifier
                    .size(1.dp)
                    .linkpointPoliteStatus(slashStatusAnnouncement)
                    .testTag("world_chat_slash_status"),
            )
        }
        if (slashErrorAnnouncement.isNotBlank()) {
            Box(
                modifier = Modifier
                    .size(1.dp)
                    .linkpointAssertiveAlert(slashErrorAnnouncement)
                    .testTag("world_chat_slash_error"),
            )
        }
        // Auto-fading nearby local chat overlay strip above the collapsed 3D chat bar.
        // Never attaches a live region; TalkBack relies exclusively on world_chat_live_region.
        val overlayEnter = resolveNearbyChatOverlayEnterTransition(reducedMotion)
        val overlayExit = resolveNearbyChatOverlayExitTransition(reducedMotion)
        AnimatedVisibility(
            visible = shouldShowNearbyChatOverlay(
                showFeed = showFeed,
                commandError = commandError,
                activeToasts = activeToasts,
            ),
            enter = overlayEnter,
            exit = overlayExit,
        ) {
            val translationStates by host.chatTranslationController.messageStates.collectAsStateWithLifecycle()
            NearbyChatOverlayStrip(
                toasts = activeToasts,
                translationStates = translationStates,
                privacyShieldActive = privacyShield.isActive,
                shape = feedShape,
                onTapToast = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    openMiniFeed()
                },
            )
        }

        // Collapsible compact recent local chat overlay directly above the 3D chat bar.
        AnimatedVisibility(
            visible = showFeed,
            enter = overlayEnter,
            exit = overlayExit,
        ) {
            val translationStates by host.chatTranslationController.messageStates.collectAsStateWithLifecycle()
            WorldChatMiniFeed(
                lines = recentLocalLines,
                translationStates = translationStates,
                containerColor = containerColor,
                border = border,
                shape = feedShape,
                onOpenFullChat = {
                    focusManager.clearFocus()
                    onOpenFullChat()
                },
                onLinkClick = { uri, sender ->
                    focusManager.clearFocus()
                    host.handleViewerUri(uri, sourceLabel = sender)
                },
            )
        }

        val listeningState = dictationState as? DictationState.Listening
        if (listeningState != null) {
            WorldChatDictationStatusBanner(listeningState = listeningState)
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("world_chat_persistent_chrome")
                .then(if (onInputBarHeightChanged != null) Modifier.onSizeChanged { onInputBarHeightChanged(it.height) } else Modifier),
            verticalArrangement = Arrangement.spacedBy(compactSpacing),
        ) {
            WorldQuickSoundboardStripHost(host, barMinHeight, recessed, suppressed = suppressAccessoryStrips)

            WorldChatBarBanners(
                commandError = commandError,
                autoReplace = autoReplace,
                composerAssist = composerAssist,
                replyTranslateEnabled = replyTranslateEnabled,
                effectiveReplyLanguage = effectiveReplyLanguage,
                outgoingPreview = outgoingPreview,
                onPickLanguage = { showReplyLanguagePicker = true },
                onCloseReplyTranslate = { replyTranslateEnabled = false },
            )

            val localTypingText = rememberLocalTypingText(
                typingPeers = localTypingPeers,
                redactNames = hideNearbyNames || privacyShield.isActive,
            )
            if (localTypingText != null) {
                LocalTypingIndicatorRow(
                    text = localTypingText,
                    modifier = Modifier
                        .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = 2.dp)
                        .testTag("local_typing_indicator"),
                )
            }

            AnimatedVisibility(visible = roleplayStripExpanded) {
                RoleplayChatStrip(
                    host = host,
                    onOpenPersonaStudio = {
                        focusManager.clearFocus()
                        showPersonaStudio = true
                    },
                    onRollDice = { spec, isPrivate ->
                        val prefix = if (isPrivate) "/roll private " else "/roll "
                        sendCurrentMessage(overrideText = "$prefix${spec.toNotation()}")
                    },
                )
            }

            val topPivotAccentBarHeight = worldChatBarTopPivotAccentHeight(pack.navChrome)
            val topPivotAccentColor = if (inputFocused) cs.primary else look.inputFocusedBorder.copy(alpha = 0.72f)

            if (pack.navChrome == NavChrome.STARGATE_COMMAND) {
                StargateChevronTelemetryAccent(
                    activeIndex = if (inputFocused) 6 else 0,
                    accentColor = if (inputFocused) cs.primary else cs.secondary,
                    surfaceBackground = containerColor,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding)
                        .testTag("world_chat_stargate_chevron_accent"),
                )
            }
            val chatBarModifier = if (recessed || worldChatBarChromeDelegatesToSurfaceTreatment(look.worldChatChrome.barChromeStyle)) {
                Modifier.fillMaxWidth()
            } else {
                when (look.worldChatChrome.barChromeStyle) {
                    WorldChatBarChromeStyle.FROSTED_GLASS -> if (glassEnabled) {
                        Modifier.fillMaxWidth().themedLiquidGlass(
                            cornerRadius = 999.dp,
                            alpha = 0.80f,
                            refractionStrength = 0.9f,
                            borderColor = chatBarSurfaceConfig.liquidGlassBorderColor,
                        )
                    } else {
                        Modifier.fillMaxWidth()
                    }

                    // ThemedSurface(applySurfaceTreatment = true) renders the canonical Frutiger Aero gloss pass.
                    WorldChatBarChromeStyle.FRUTIGER_AERO_GLOSS -> Modifier.fillMaxWidth()

                    WorldChatBarChromeStyle.PSP_XMB_FROSTED -> if (glassEnabled) {
                        Modifier.fillMaxWidth().themedLiquidGlass(
                            cornerRadius = pack.cornerMedium.coerceAtLeast(10.dp),
                            alpha = 0.72f,
                            refractionStrength = 0.85f,
                            borderColor = chatBarSurfaceConfig.liquidGlassBorderColor,
                        )
                    } else {
                        Modifier.fillMaxWidth()
                    }

                    WorldChatBarChromeStyle.TOP_PIVOT_ACCENT ->
                        Modifier
                            .fillMaxWidth()
                            .worldChatBarTopPivotAccentBar(topPivotAccentBarHeight, topPivotAccentColor)

                    // ThemedSurface(applySurfaceTreatment = true) renders the canonical retro bevel frame.
                    WorldChatBarChromeStyle.BEVEL_3D -> Modifier.fillMaxWidth()

                    WorldChatBarChromeStyle.SKEUOMORPH_BEVEL ->
                        Modifier
                            .fillMaxWidth()
                            .roundedTactileBevel(
                                cornerRadius = pack.cornerSmall,
                                raised = true,
                                drawRim = false,
                            )

                    WorldChatBarChromeStyle.PIP_BOY_BRACKETS ->
                        Modifier
                            .fillMaxWidth()
                            .pipBoyCornerBrackets(
                                color = resolvePipBoyTacticalAccentColor(
                                    accentColor = cs.primary,
                                    surfaceBackground = chatBarSurfaceConfig.containerColor,
                                    highContrast = highContrast,
                                ),
                            )

                    WorldChatBarChromeStyle.STARGATE_FRAME -> {
                        val tactical = stargateTacticalColors(
                            colorScheme = cs,
                            accentColor = if (inputFocused) cs.primary else cs.secondary,
                            surfaceBackground = chatBarSurfaceConfig.containerColor,
                        )
                        Modifier
                            .fillMaxWidth()
                            .stargateTacticalFrame(
                                borderColor = tactical.border,
                                chevronColor = tactical.chevronActive,
                                chamferSize = pack.cornerSmall.coerceAtLeast(4.dp),
                            )
                    }

                    WorldChatBarChromeStyle.CYBERPUNK_TICKS ->
                        Modifier
                            .fillMaxWidth()
                            .cyberpunkCornerTicks(
                                color = resolveWorldChatBarCyberpunkTickColor(
                                    colorScheme = cs,
                                    surfaceBackground = chatBarSurfaceConfig.containerColor,
                                    inputFocused = inputFocused,
                                    highContrast = look.highContrast,
                                ),
                                cutSize = pack.cornerSmall.coerceAtLeast(4.dp),
                            )

                    WorldChatBarChromeStyle.ART_DECO_STEPPED ->
                        Modifier
                            .fillMaxWidth()
                            .artDecoSteppedFrame(
                                fallbackAccent = if (inputFocused) look.inputFocusedBorder else look.inputUnfocusedBorder,
                                isFocused = inputFocused,
                                surfaceBackground = chatBarSurfaceConfig.containerColor,
                            )

                    WorldChatBarChromeStyle.STANDARD -> Modifier.fillMaxWidth()
                }
            }

            val worldChatFrostedParams = if (
                !worldChatBarChromeDelegatesToSurfaceTreatment(look.worldChatChrome.barChromeStyle) &&
                glassEnabled
            ) {
                when (look.worldChatChrome.barChromeStyle) {
                    WorldChatBarChromeStyle.FROSTED_GLASS -> 0.80f to 0.90f
                    WorldChatBarChromeStyle.PSP_XMB_FROSTED -> 0.72f to 0.85f
                    else -> null
                }
            } else {
                null
            }
            val resolvedTargetSize = barMinHeight.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
            val surfaceModifier = chatBarModifier.defaultMinSize(minHeight = resolvedTargetSize)
            ThemedSurface(
                role = ThemedSurfaceRole.PANEL,
                shape = chatBarSurfaceConfig.shape,
                containerColor = chatBarSurfaceConfig.containerColor,
                contentColor = chatBarSurfaceConfig.contentColor,
                border = chatBarSurfaceConfig.border,
                useDefaultBorder = false,
                tonalElevation = resolveWorldChatBarTonalElevation(pack = pack, look = look),
                shadowElevation = when (look.worldChatChrome.barShadowPolicy) {
                    WorldChatBarShadowPolicy.CARD_ELEVATION -> look.cardElevation
                    WorldChatBarShadowPolicy.DEFAULT -> null
                },
                applySurfaceTreatment = chatBarSurfaceConfig.applySurfaceTreatment,
                modifier = surfaceModifier,
            ) {
                FrostedBackdropScope(
                    active = worldChatFrostedParams != null,
                    containerTint = cs.surfaceContainerHigh,
                    rawContentColor = chatBarSurfaceConfig.contentColor ?: cs.onSurface,
                    glassAlpha = worldChatFrostedParams?.first ?: 0.80f,
                    refractionStrength = worldChatFrostedParams?.second ?: 0.90f,
                ) {
                    val unreadBadgeLabel = worldChatUnreadBadgeLabel(
                        localUnreadCount = unreadLocalCount,
                        showFeed = showFeed,
                    )
                    val historyToggleDescription = when {
                        showFeed -> stringResource(R.string.world_chat_history_hide_cd)

                        unreadLocalCount > 0 -> pluralStringResource(
                            R.plurals.world_chat_history_show_unread_cd,
                            unreadLocalCount,
                            unreadLocalCount,
                        )

                        else -> stringResource(R.string.world_chat_history_show_cd)
                    }
                    val activeChannelLabel = resolveWorldChatChannelLabel(text, range, context)
                    val activeInputDescription = resolveWorldChatInputDescription(text, range, context)

                    // Cycle Say / Shout / Whisper local range (stacked with active channel on narrow phones < 420dp)
                    val rangeAccent = when (range) {
                        LocalChatRange.SAY -> cs.primaryContainer
                        LocalChatRange.SHOUT -> cs.tertiaryContainer
                        LocalChatRange.WHISPER -> cs.secondaryContainer
                    }
                    val rangeOnAccent = when (range) {
                        LocalChatRange.SAY -> cs.onPrimaryContainer
                        LocalChatRange.SHOUT -> cs.onTertiaryContainer
                        LocalChatRange.WHISPER -> cs.onSecondaryContainer
                    }
                    val rangeShortLabel = stringResource(range.shortLabelRes)
                    val rangeLabel = if (pack.uppercaseHeaders) rangeShortLabel.uppercase() else rangeShortLabel

                    val isListening = dictationState is DictationState.Listening
                    val dictateStateLabel = if (isListening) {
                        stringResource(R.string.world_world_chat_bar_dictate_state_listening)
                    } else {
                        stringResource(R.string.world_world_chat_bar_dictate_state_idle)
                    }
                    val dictateActionLabel = if (isListening) {
                        stringResource(R.string.world_world_chat_bar_dictate_stop)
                    } else {
                        stringResource(R.string.world_world_chat_bar_dictate_start)
                    }
                    val translateActionLabel = stringResource(R.string.social_chat_reply_translate_toggle_cd)
                    val emojiActionLabel = stringResource(R.string.social_chat_emoji_picker_cd)
                    val onEmojiToggleClick: () -> Unit = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        emojiPickerOpen = !emojiPickerOpen
                    }
                    val onDictateClick: () -> Unit = {
                        if (isListening) {
                            performHaptic(HapticEffect.TOGGLE_OFF)
                            dictationController.stopListening()
                        } else {
                            dictateMicRequester.request(
                                onGranted = { startDictation() },
                                onDenied = {
                                    performHaptic(HapticEffect.REJECT)
                                    commandError = micPermissionDeniedMsg
                                    slashErrorAnnouncement = micPermissionDeniedMsg
                                },
                            )
                        }
                    }
                    val onTranslateToggleClick: () -> Unit = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        replyTranslateEnabled = !replyTranslateEnabled
                    }
                    val onRoleplayToggleClick: () -> Unit = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        roleplayStripExpanded = !roleplayStripExpanded
                    }
                    val showHistoryRecallTrigger = composerAssist.hasHistory && !composerAssist.isRecalling

                    val historyToggleButton: @Composable () -> Unit = {
                        ThemedIconButton(
                            onClick = {
                                performHaptic(HapticEffect.CHIP_TAP)
                                if (showFeed) {
                                    setShowFeed(false)
                                } else {
                                    openMiniFeed()
                                }
                            },
                            minSize = resolvedTargetSize,
                            modifier = Modifier
                                .defaultMinSize(minWidth = resolvedTargetSize, minHeight = resolvedTargetSize)
                                .testTag("world_chat_history_toggle"),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = LinkpointIcons.Comms.ChatThread,
                                    contentDescription = historyToggleDescription,
                                    tint = if (showFeed) chatBarContentColors.activeIcon else chatBarContentColors.inactiveIcon,
                                    modifier = Modifier.size(20.dp),
                                )
                                if (unreadBadgeLabel != null) {
                                    ThemedSurface(
                                        role = ThemedSurfaceRole.BADGE,
                                        shape = look.badgeShape,
                                        containerColor = cs.primaryContainer,
                                        contentColor = cs.onPrimaryContainer,
                                        applySurfaceTreatment = WORLD_CHAT_NESTED_BADGE_APPLY_SURFACE_TREATMENT,
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .offset(x = 8.dp, y = (-6).dp)
                                            .defaultMinSize(minWidth = 16.dp, minHeight = 16.dp)
                                            .clearAndSetSemantics {}
                                            .testTag("world_chat_history_unread_badge"),
                                    ) {
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                        ) {
                                            Text(
                                                text = unreadBadgeLabel,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    var lastChatBarLayoutMode by remember { mutableIntStateOf(-1) }
                    var restoreFocusAfterLayoutChange by remember { mutableStateOf(false) }

                    val chatInputRow: @Composable (Modifier, Boolean, Boolean) -> Unit = { rowModifier, isCompact, showChannelBadge ->
                        Row(
                            modifier = rowModifier
                                .defaultMinSize(minHeight = resolvedTargetSize)
                                .padding(
                                    horizontal = if (isCompact) 0.dp else 4.dp,
                                    vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                        ) {
                            if (!isCompact && showChannelBadge) {
                                ThemedSurface(
                                    role = ThemedSurfaceRole.BADGE,
                                    shape = MaterialTheme.shapes.extraSmall,
                                    containerColor = resolveWorldChatChannelBadgeContainerColor(cs),
                                    contentColor = cs.onSurfaceVariant,
                                    applySurfaceTreatment = WORLD_CHAT_NESTED_BADGE_APPLY_SURFACE_TREATMENT,
                                    modifier = Modifier.testTag("world_chat_channel_label"),
                                ) {
                                    Text(
                                        text = activeChannelLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                    )
                                }
                            }
                            if (look.isCommandPromptChrome) {
                                PipBoyTerminalPromptPrefix(testTagValue = "world_chat_pipboy_prompt")
                            }
                            val inputFontFamily = if (look.isCommandPromptChrome) look.monoFontFamily else null
                            val chatInputInteractionSource = remember { MutableInteractionSource() }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET)
                                    .retroInputWell(LocalLinkpointLook.current, testTag = "world_chat_input_well")
                                    .linkpointFocusRing(interactionSource = chatInputInteractionSource),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                BasicTextField(
                                    value = autoReplace.fieldValue,
                                    onValueChange = {
                                        if (dictationState is DictationState.Listening) {
                                            dictationController.cancel()
                                        }
                                        composerAssist.onFieldValueChange(it)
                                    },
                                    singleLine = true,
                                    interactionSource = chatInputInteractionSource,
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                                        color = chatBarContentColors.inputText,
                                        fontFamily = inputFontFamily,
                                    ),
                                    cursorBrush = SolidColor(chatBarContentColors.cursor),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                    keyboardActions = KeyboardActions(
                                        onSend = {
                                            if (canSend) sendCurrentMessage()
                                        },
                                    ),
                                    decorationBox = { innerTextField ->
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .defaultMinSize(minHeight = resolvedTargetSize),
                                            contentAlignment = Alignment.CenterStart,
                                        ) {
                                            if (text.isEmpty()) {
                                                val placeholderText = if (oocMode) {
                                                    "${oocStyle.open} ${stringResource(R.string.roleplay_ooc_placeholder)} ${oocStyle.close}"
                                                } else {
                                                    stringResource(range.placeholderRes)
                                                }
                                                Text(
                                                    text = placeholderText,
                                                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = inputFontFamily),
                                                    color = chatBarContentColors.placeholder,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            innerTextField()
                                        }
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = resolvedTargetSize)
                                        .focusRequester(focusRequester)
                                        .worldTextInputFocus(host.worldInput)
                                        .onPreviewKeyEvent { keyEvent ->
                                            if (shouldDismissOverlayOnKeyEvent(keyEvent.key, keyEvent.type, canDismiss = true)) {
                                                focusManager.clearFocus()
                                                onDismissed()
                                                true
                                            } else {
                                                composerAssist.handlePreviewKeyEvent(keyEvent)
                                            }
                                        }
                                        .onFocusChanged { focusState ->
                                            val wasFocused = inputFocused
                                            inputFocused = focusState.isFocused
                                            if (focusState.isFocused) {
                                                restoreFocusAfterLayoutChange = false
                                            } else if (wasFocused && !restoreFocusAfterLayoutChange) {
                                                onDismissed()
                                            }
                                        }
                                        .semantics {
                                            contentDescription = activeInputDescription
                                            commandError?.let { error(it) }
                                        }
                                        .testTag("world_chat_input"),
                                )
                            }
                        }
                    }

                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val barMaxWidth = maxWidth
                        val density = LocalDensity.current
                        val textMeasurer = rememberTextMeasurer()
                        val baseTextStyle = LocalTextStyle.current
                        val rangeTextStyle = baseTextStyle.merge(
                            MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        )
                        val channelTextStyle = baseTextStyle.merge(
                            MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        )
                        val rangeTextWidthDp = remember(rangeLabel, rangeTextStyle, density) {
                            with(density) {
                                textMeasurer.measure(
                                    text = rangeLabel,
                                    style = rangeTextStyle,
                                    maxLines = 1,
                                    softWrap = false,
                                ).size.width.toDp()
                            }
                        }
                        val channelTextWidthDp = remember(activeChannelLabel, channelTextStyle, density) {
                            with(density) {
                                textMeasurer.measure(
                                    text = activeChannelLabel,
                                    style = channelTextStyle,
                                    maxLines = 1,
                                    softWrap = false,
                                ).size.width.toDp()
                            }
                        }
                        val promptPrefixStyle = baseTextStyle.merge(
                            MaterialTheme.typography.bodyMedium.copy(
                                fontFamily = look.monoFontFamily,
                                fontWeight = FontWeight.Bold,
                            ),
                        )
                        val promptChromeWidth = if (look.isCommandPromptChrome) {
                            val promptGlyphWidthDp = remember(promptPrefixStyle, density) {
                                with(density) {
                                    textMeasurer.measure(
                                        text = ">",
                                        style = promptPrefixStyle,
                                        maxLines = 1,
                                        softWrap = false,
                                    ).size.width.toDp()
                                }
                            }
                            with(density) { (promptGlyphWidthDp.roundToPx() + look.densityTokens.compactSpacing.roundToPx()).toDp() }
                        } else {
                            0.dp
                        }
                        val retroInputWellChromeWidth = if (look.retroControlBevel.enabled) {
                            with(density) { ((WORLD_CHAT_BAR_RETRO_INPUT_WELL_CHROME_WIDTH / 2).roundToPx() * 2).toDp() }
                        } else {
                            0.dp
                        }
                        val extraInputChromeWidth = promptChromeWidth + retroInputWellChromeWidth
                        val nonCompactButtonCount = computeNonCompactChatBarButtonCount(speechRecognitionAvailable, showHistoryRecallTrigger)
                        val rangeHorizontalPadding = LocalLinkpointDensity.current.textButtonHorizontalPadding
                        val nonCompactRangeButtonWidth = with(density) {
                            maxOf(resolvedTargetSize.roundToPx(), rangeTextWidthDp.roundToPx() + rangeHorizontalPadding.roundToPx() * 2 + 2.dp.roundToPx() * 2).toDp()
                        }
                        val nonCompactInlineChromeWidth = with(density) {
                            (channelTextWidthDp.roundToPx() + 5.dp.roundToPx() * 2 + look.densityTokens.compactSpacing.roundToPx() + extraInputChromeWidth.roundToPx()).toDp()
                        }
                        val effectiveCompactLayout = compactLayout || shouldUseCompactChatBarForWidthBudget(
                            availableWidth = maxWidth,
                            targetSize = resolvedTargetSize,
                            buttonCount = nonCompactButtonCount,
                            rangeButtonWidth = nonCompactRangeButtonWidth,
                            outerHorizontalPadding = WORLD_CHAT_BAR_OUTER_HORIZONTAL_PADDING,
                            itemSpacing = look.densityTokens.microSpacing,
                            inputRowHorizontalPadding = WORLD_CHAT_BAR_INPUT_ROW_HORIZONTAL_PADDING,
                            inlineChromeWidth = nonCompactInlineChromeWidth,
                            layoutDensity = density.density,
                        )
                        if (effectiveCompactLayout) {
                            val rangeChannelCd = stringResource(R.string.social_world_chat_range_channel_cd, rangeShortLabel, activeChannelLabel)
                            val compactChipHorizontalPadding = 4.dp
                            val stackedChipWidth = maxOf(
                                resolvedTargetSize,
                                maxOf(rangeTextWidthDp, channelTextWidthDp) + (compactChipHorizontalPadding * 2) + 4.dp,
                            )
                            val compactItemSpacing = look.densityTokens.microSpacing.coerceAtMost(2.dp)
                            val compactHorizontalPadding = 2.dp

                            val useTwoRowCompact = shouldUseTwoRowCompactChatBarLayout(
                                availableWidth = maxWidth,
                                targetSize = resolvedTargetSize,
                                stackedChipWidth = stackedChipWidth,
                                horizontalPadding = compactHorizontalPadding,
                                itemSpacing = compactItemSpacing,
                                extraInputChromeWidth = extraInputChromeWidth,
                                layoutDensity = density.density,
                            )
                            val layoutMode = if (useTwoRowCompact) 2 else 1
                            if (lastChatBarLayoutMode != -1 && lastChatBarLayoutMode != layoutMode && inputFocused) {
                                restoreFocusAfterLayoutChange = true
                            }
                            lastChatBarLayoutMode = layoutMode
                            LaunchedEffect(layoutMode, restoreFocusAfterLayoutChange) {
                                if (restoreFocusAfterLayoutChange) {
                                    focusRequester.requestFocus()
                                    restoreFocusAfterLayoutChange = false
                                }
                            }
                            if (useTwoRowCompact) {
                                val rowSpacing = look.densityTokens.compactSpacing
                                val rowHorizontalPadding = 4.dp
                                val pillHorizontalPadding = 10.dp
                                val pillInnerGap = 8.dp
                                val pillDividerWidth = 1.dp
                                val horizontalPillWidth = rangeTextWidthDp +
                                    channelTextWidthDp +
                                    (pillHorizontalPadding * 2) +
                                    (pillInnerGap * 2) +
                                    pillDividerWidth +
                                    12.dp

                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = rowHorizontalPadding, vertical = 4.dp),
                                    verticalArrangement = Arrangement.spacedBy(rowSpacing),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(rowSpacing),
                                    ) {
                                        historyToggleButton()
                                        BoxWithConstraints(
                                            modifier = Modifier.weight(1f),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            val useHorizontalPillInTopRow = horizontalPillWidth <= maxWidth
                                            Box(
                                                modifier = Modifier
                                                    .defaultMinSize(minWidth = resolvedTargetSize, minHeight = resolvedTargetSize)
                                                    .clip(MaterialTheme.shapes.small)
                                                    .audioClickable(role = Role.Button) {
                                                        performHaptic(HapticEffect.CHIP_TAP)
                                                        host.setLocalChatRange(range.next())
                                                    }
                                                    .semantics { contentDescription = rangeChannelCd }
                                                    .testTag("world_chat_range_toggle"),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                ThemedSurface(
                                                    role = ThemedSurfaceRole.BADGE,
                                                    shape = look.badgeShape,
                                                    containerColor = rangeAccent,
                                                    contentColor = rangeOnAccent,
                                                    applySurfaceTreatment = WORLD_CHAT_NESTED_BADGE_APPLY_SURFACE_TREATMENT,
                                                    modifier = Modifier.defaultMinSize(minWidth = resolvedTargetSize),
                                                ) {
                                                    if (useHorizontalPillInTopRow) {
                                                        Row(
                                                            modifier = Modifier.padding(horizontal = pillHorizontalPadding, vertical = 6.dp),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(pillInnerGap),
                                                        ) {
                                                            Text(
                                                                text = rangeLabel,
                                                                style = rangeTextStyle,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis,
                                                            )
                                                            Box(
                                                                modifier = Modifier
                                                                    .width(pillDividerWidth)
                                                                    .height(14.dp)
                                                                    .background(rangeOnAccent.copy(alpha = 0.35f)),
                                                            )
                                                            Text(
                                                                text = activeChannelLabel,
                                                                style = channelTextStyle,
                                                                color = rangeOnAccent,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis,
                                                                modifier = Modifier.testTag("world_chat_channel_label"),
                                                            )
                                                        }
                                                    } else {
                                                        Column(
                                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                                                            horizontalAlignment = Alignment.CenterHorizontally,
                                                            verticalArrangement = Arrangement.Center,
                                                        ) {
                                                            Text(
                                                                text = rangeLabel,
                                                                style = rangeTextStyle,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis,
                                                            )
                                                            Text(
                                                                text = activeChannelLabel,
                                                                style = channelTextStyle,
                                                                color = rangeOnAccent,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis,
                                                                modifier = Modifier.testTag("world_chat_channel_label"),
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        WorldChatCompactOverflowAction(
                                            targetSize = resolvedTargetSize,
                                            isListening = isListening,
                                            speechRecognitionAvailable = speechRecognitionAvailable,
                                            emojiPickerOpen = emojiPickerOpen,
                                            replyTranslateEnabled = replyTranslateEnabled,
                                            roleplayStripExpanded = roleplayStripExpanded,
                                            roleplayOocActive = oocMode,
                                            dictateStateLabel = dictateStateLabel,
                                            dictateActionLabel = dictateActionLabel,
                                            emojiActionLabel = emojiActionLabel,
                                            translateActionLabel = translateActionLabel,
                                            showHistoryRecallTrigger = showHistoryRecallTrigger,
                                            contentColors = chatBarContentColors,
                                            onRecallPrevious = composerAssist.onRecallPrevious,
                                            onEmojiToggleClick = onEmojiToggleClick,
                                            onDictateClick = onDictateClick,
                                            onTranslateToggleClick = onTranslateToggleClick,
                                            onRoleplayToggleClick = onRoleplayToggleClick,
                                            onOverflowOpenHaptic = { performHaptic(HapticEffect.CHIP_TAP) },
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(rowSpacing),
                                    ) {
                                        chatInputRow(Modifier.weight(1f), true, true)
                                        WorldChatSendButton(
                                            targetSize = resolvedTargetSize,
                                            canSend = canSend,
                                            contentColors = chatBarContentColors,
                                            onSendClick = { sendCurrentMessage() },
                                        )
                                    }
                                }
                            } else {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = compactHorizontalPadding, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(compactItemSpacing),
                                ) {
                                    historyToggleButton()
                                    Box(
                                        modifier = Modifier
                                            .defaultMinSize(minWidth = resolvedTargetSize, minHeight = resolvedTargetSize)
                                            .clip(MaterialTheme.shapes.small)
                                            .audioClickable(role = Role.Button) {
                                                performHaptic(HapticEffect.CHIP_TAP)
                                                host.setLocalChatRange(range.next())
                                            }
                                            .semantics { contentDescription = rangeChannelCd }
                                            .padding(vertical = LocalLinkpointDensity.current.microSpacing)
                                            .testTag("world_chat_range_toggle"),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        ThemedSurface(
                                            role = ThemedSurfaceRole.BADGE,
                                            shape = MaterialTheme.shapes.small,
                                            containerColor = rangeAccent,
                                            contentColor = rangeOnAccent,
                                            applySurfaceTreatment = WORLD_CHAT_NESTED_BADGE_APPLY_SURFACE_TREATMENT,
                                            modifier = Modifier.defaultMinSize(minWidth = resolvedTargetSize),
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(horizontal = compactChipHorizontalPadding, vertical = 2.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.Center,
                                            ) {
                                                Text(
                                                    text = rangeLabel,
                                                    style = rangeTextStyle,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Text(
                                                    text = activeChannelLabel,
                                                    style = channelTextStyle,
                                                    color = rangeOnAccent,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.testTag("world_chat_channel_label"),
                                                )
                                            }
                                        }
                                    }
                                    chatInputRow(Modifier.weight(1f), true, true)
                                    WorldChatTrailingActions(
                                        compactLayout = true,
                                        targetSize = resolvedTargetSize,
                                        text = text,
                                        canSend = canSend,
                                        isListening = isListening,
                                        speechRecognitionAvailable = speechRecognitionAvailable,
                                        emojiPickerOpen = emojiPickerOpen,
                                        replyTranslateEnabled = replyTranslateEnabled,
                                        roleplayStripExpanded = roleplayStripExpanded,
                                        roleplayOocActive = oocMode,
                                        dictateStateLabel = dictateStateLabel,
                                        dictateActionLabel = dictateActionLabel,
                                        emojiActionLabel = emojiActionLabel,
                                        translateActionLabel = translateActionLabel,
                                        showHistoryRecallTrigger = showHistoryRecallTrigger,
                                        contentColors = chatBarContentColors,
                                        onRecallPrevious = composerAssist.onRecallPrevious,
                                        onEmojiToggleClick = onEmojiToggleClick,
                                        onDictateClick = onDictateClick,
                                        onDictateLongClick = onOpenCommandPaletteVoice,
                                        onTranslateToggleClick = onTranslateToggleClick,
                                        onRoleplayToggleClick = onRoleplayToggleClick,
                                        onSendClick = { sendCurrentMessage() },
                                        onOverflowOpenHaptic = { performHaptic(HapticEffect.CHIP_TAP) },
                                    )
                                }
                            }
                        } else {
                            val layoutMode = 0
                            if (lastChatBarLayoutMode != -1 && lastChatBarLayoutMode != layoutMode && inputFocused) {
                                restoreFocusAfterLayoutChange = true
                            }
                            lastChatBarLayoutMode = layoutMode
                            LaunchedEffect(layoutMode, restoreFocusAfterLayoutChange) {
                                if (restoreFocusAfterLayoutChange) {
                                    focusRequester.requestFocus()
                                    restoreFocusAfterLayoutChange = false
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
                            ) {
                                historyToggleButton()

                                val rangeOnlyCd = stringResource(R.string.social_world_chat_range_cd, rangeShortLabel)
                                Box(
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = resolvedTargetSize, minHeight = resolvedTargetSize)
                                        .clip(MaterialTheme.shapes.small)
                                        .audioClickable(role = Role.Button) {
                                            performHaptic(HapticEffect.CHIP_TAP)
                                            host.setLocalChatRange(range.next())
                                        }
                                        .semantics {
                                            contentDescription = rangeOnlyCd
                                        }
                                        .padding(horizontal = 2.dp, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                                        .testTag("world_chat_range_toggle"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    ThemedSurface(
                                        role = ThemedSurfaceRole.BADGE,
                                        shape = MaterialTheme.shapes.extraSmall,
                                        containerColor = rangeAccent,
                                        contentColor = rangeOnAccent,
                                        applySurfaceTreatment = WORLD_CHAT_NESTED_BADGE_APPLY_SURFACE_TREATMENT,
                                    ) {
                                        Text(
                                            text = rangeLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(
                                                horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                                vertical = 5.dp,
                                            ),
                                        )
                                    }
                                }

                                // Below 680dp the channel badge yields so the input keeps >=160dp;
                                // channel stays in placeholder/content description/range semantics.
                                chatInputRow(Modifier.weight(1f), false, barMaxWidth >= 680.dp)

                                WorldChatTrailingActions(
                                    compactLayout = false,
                                    targetSize = resolvedTargetSize,
                                    text = text,
                                    canSend = canSend,
                                    isListening = isListening,
                                    speechRecognitionAvailable = speechRecognitionAvailable,
                                    emojiPickerOpen = emojiPickerOpen,
                                    replyTranslateEnabled = replyTranslateEnabled,
                                    roleplayStripExpanded = roleplayStripExpanded,
                                    roleplayOocActive = oocMode,
                                    dictateStateLabel = dictateStateLabel,
                                    dictateActionLabel = dictateActionLabel,
                                    emojiActionLabel = emojiActionLabel,
                                    translateActionLabel = translateActionLabel,
                                    showHistoryRecallTrigger = showHistoryRecallTrigger,
                                    contentColors = chatBarContentColors,
                                    onRecallPrevious = composerAssist.onRecallPrevious,
                                    onEmojiToggleClick = onEmojiToggleClick,
                                    onDictateClick = onDictateClick,
                                    onDictateLongClick = onOpenCommandPaletteVoice,
                                    onTranslateToggleClick = onTranslateToggleClick,
                                    onRoleplayToggleClick = onRoleplayToggleClick,
                                    onSendClick = { sendCurrentMessage() },
                                    onOverflowOpenHaptic = { performHaptic(HapticEffect.CHIP_TAP) },
                                )
                            }
                        }
                    }
                }
            }
        }
        if (emojiPickerOpen) {
            ChatEmojiPickerSheet(
                recentShortcodes = recentEmojiShortcodes,
                onSelectEmoji = composerAssist.onInsertEmoji,
                onDismiss = { emojiPickerOpen = false },
            )
        }
    }
}

internal val COMPACT_CHAT_BAR_MIN_INPUT_WIDTH: Dp = 160.dp

/**
 * Returns `true` when compact [WorldChatBar] controls would squeeze the text input below
 * [minInputWidth] in a single horizontal row and must reflow into the two-row compact layout.
 */
internal fun shouldUseTwoRowCompactChatBarLayout(
    availableWidth: Dp,
    targetSize: Dp,
    stackedChipWidth: Dp,
    horizontalPadding: Dp = 2.dp,
    itemSpacing: Dp = 2.dp,
    minInputWidth: Dp = COMPACT_CHAT_BAR_MIN_INPUT_WIDTH,
    extraInputChromeWidth: Dp = 0.dp,
    layoutDensity: Float? = null,
): Boolean {
    if (!availableWidth.isSpecified || availableWidth <= 0.dp) return false
    val requiredWidth = computeNonCompactChatBarMinWidthDp(
        targetSize = targetSize,
        buttonCount = 3,
        rangeButtonWidth = stackedChipWidth,
        outerHorizontalPadding = horizontalPadding,
        itemSpacing = itemSpacing,
        inputRowHorizontalPadding = 0.dp,
        inlineChromeWidth = extraInputChromeWidth,
        minInputWidth = minInputWidth,
        layoutDensity = layoutDensity,
    )
    return availableWidth < requiredWidth
}

@Composable
private fun WorldChatSendButton(
    targetSize: Dp,
    canSend: Boolean,
    contentColors: WorldChatBarContentColors,
    onSendClick: () -> Unit,
) {
    val resolvedTargetSize = targetSize.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    ThemedIconButton(
        onClick = onSendClick,
        enabled = canSend,
        minSize = resolvedTargetSize,
        modifier = Modifier
            .defaultMinSize(minWidth = resolvedTargetSize, minHeight = resolvedTargetSize)
            .testTag("world_chat_send"),
    ) {
        Icon(
            imageVector = LinkpointIcons.Comms.Send,
            contentDescription = stringResource(R.string.social_world_chat_send_local_cd),
            tint = if (canSend) contentColors.activeIcon else contentColors.disabledSendIcon,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun WorldChatCompactOverflowAction(
    targetSize: Dp,
    isListening: Boolean,
    speechRecognitionAvailable: Boolean,
    emojiPickerOpen: Boolean,
    replyTranslateEnabled: Boolean,
    roleplayStripExpanded: Boolean,
    roleplayOocActive: Boolean,
    dictateStateLabel: String,
    dictateActionLabel: String,
    emojiActionLabel: String,
    translateActionLabel: String,
    showHistoryRecallTrigger: Boolean,
    contentColors: WorldChatBarContentColors,
    onRecallPrevious: () -> Unit,
    onEmojiToggleClick: () -> Unit,
    onDictateClick: () -> Unit,
    onTranslateToggleClick: () -> Unit,
    onRoleplayToggleClick: () -> Unit,
    onOverflowOpenHaptic: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val resolvedTargetSize = targetSize.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    val historyPrevLabel = stringResource(R.string.social_chat_history_prev_cd)
    val roleplayToggleLabel = stringResource(R.string.roleplay_strip_toggle_cd)
    var compactOverflowExpanded by remember { mutableStateOf(false) }

    Box {
        ThemedIconButton(
            onClick = {
                onOverflowOpenHaptic()
                compactOverflowExpanded = true
            },
            minSize = resolvedTargetSize,
            modifier = Modifier
                .defaultMinSize(minWidth = resolvedTargetSize, minHeight = resolvedTargetSize)
                .testTag("world_chat_overflow_toggle"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.MoreVertical,
                contentDescription = stringResource(R.string.inventory_preview_more_actions),
                tint = when {
                    isListening -> contentColors.listeningIcon
                    replyTranslateEnabled -> contentColors.activeIcon
                    else -> contentColors.inactiveIcon
                },
                modifier = Modifier.size(20.dp),
            )
        }
        ThemedDropdownMenu(
            expanded = compactOverflowExpanded,
            onDismissRequest = { compactOverflowExpanded = false },
            modifier = Modifier.testTag("world_chat_overflow_menu"),
        ) {
            if (showHistoryRecallTrigger) {
                ThemedDropdownMenuItem(
                    text = { Text(historyPrevLabel) },
                    leadingIcon = {
                        Icon(
                            imageVector = LinkpointIcons.Nav.ChevronUp,
                            contentDescription = null,
                            tint = cs.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    onClick = {
                        compactOverflowExpanded = false
                        onRecallPrevious()
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = resolvedTargetSize)
                        .testTag("world_chat_history_recall"),
                )
            }
            ThemedDropdownMenuItem(
                text = { Text(emojiActionLabel) },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.Comms.EmojiGesture,
                        contentDescription = null,
                        tint = if (emojiPickerOpen) cs.primary else cs.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                },
                selected = emojiPickerOpen,
                onClick = {
                    compactOverflowExpanded = false
                    onEmojiToggleClick()
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = resolvedTargetSize)
                    .testTag("world_chat_emoji_toggle"),
            )
            if (speechRecognitionAvailable) {
                ThemedDropdownMenuItem(
                    text = { Text(dictateActionLabel) },
                    leadingIcon = {
                        Icon(
                            imageVector = if (isListening) LinkpointIcons.Media.Stop else LinkpointIcons.Media.VoiceMic,
                            contentDescription = null,
                            tint = if (isListening) cs.error else cs.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    onClick = {
                        compactOverflowExpanded = false
                        onDictateClick()
                    },
                    playInteractionSound = false,
                    modifier = Modifier
                        .defaultMinSize(minHeight = resolvedTargetSize)
                        .semantics { stateDescription = dictateStateLabel }
                        .testTag("world_chat_dictate"),
                )
            }
            ThemedDropdownMenuItem(
                text = { Text(translateActionLabel) },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.System.Locale,
                        contentDescription = null,
                        tint = if (replyTranslateEnabled) cs.primary else cs.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                },
                selected = replyTranslateEnabled,
                onClick = {
                    compactOverflowExpanded = false
                    onTranslateToggleClick()
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = resolvedTargetSize)
                    .testTag("world_chat_translate_toggle"),
            )
            ThemedDropdownMenuItem(
                text = { Text(roleplayToggleLabel) },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.System.EffectsSparkle,
                        contentDescription = null,
                        tint = if (roleplayStripExpanded || roleplayOocActive) cs.primary else cs.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                },
                selected = roleplayStripExpanded,
                onClick = {
                    compactOverflowExpanded = false
                    onRoleplayToggleClick()
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = resolvedTargetSize)
                    .testTag("world_chat_roleplay_toggle"),
            )
        }
    }
}

@Composable
private fun WorldChatTrailingActions(
    compactLayout: Boolean,
    targetSize: Dp = HUD_MIN_TOUCH_TARGET,
    text: String,
    canSend: Boolean,
    isListening: Boolean,
    speechRecognitionAvailable: Boolean,
    emojiPickerOpen: Boolean,
    replyTranslateEnabled: Boolean,
    roleplayStripExpanded: Boolean,
    roleplayOocActive: Boolean,
    dictateStateLabel: String,
    dictateActionLabel: String,
    emojiActionLabel: String,
    translateActionLabel: String,
    showHistoryRecallTrigger: Boolean,
    contentColors: WorldChatBarContentColors,
    onRecallPrevious: () -> Unit,
    onEmojiToggleClick: () -> Unit,
    onDictateClick: () -> Unit,
    onDictateLongClick: (() -> Unit)? = null,
    onTranslateToggleClick: () -> Unit,
    onRoleplayToggleClick: () -> Unit,
    onSendClick: () -> Unit,
    onOverflowOpenHaptic: () -> Unit,
) {
    val look = LocalLinkpointLook.current
    val resolvedTargetSize = targetSize.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    val historyPrevLabel = stringResource(R.string.social_chat_history_prev_cd)
    val roleplayToggleLabel = stringResource(R.string.roleplay_strip_toggle_cd)

    if (compactLayout) {
        // Single-row compact phones (< 420dp): keep primary row at 3 scaled buttons (history,
        // content-sized stacked range+channel, and a single trailing send/overflow slot) so the
        // text field retains >= 160dp (and >= 180dp at default 1.0x scale on 360dp phones).
        if (text.isNotBlank() && !isListening) {
            WorldChatSendButton(
                targetSize = resolvedTargetSize,
                canSend = canSend,
                contentColors = contentColors,
                onSendClick = onSendClick,
            )
        } else {
            WorldChatCompactOverflowAction(
                targetSize = resolvedTargetSize,
                isListening = isListening,
                speechRecognitionAvailable = speechRecognitionAvailable,
                emojiPickerOpen = emojiPickerOpen,
                replyTranslateEnabled = replyTranslateEnabled,
                roleplayStripExpanded = roleplayStripExpanded,
                roleplayOocActive = roleplayOocActive,
                dictateStateLabel = dictateStateLabel,
                dictateActionLabel = dictateActionLabel,
                emojiActionLabel = emojiActionLabel,
                translateActionLabel = translateActionLabel,
                showHistoryRecallTrigger = showHistoryRecallTrigger,
                contentColors = contentColors,
                onRecallPrevious = onRecallPrevious,
                onEmojiToggleClick = onEmojiToggleClick,
                onDictateClick = onDictateClick,
                onTranslateToggleClick = onTranslateToggleClick,
                onRoleplayToggleClick = onRoleplayToggleClick,
                onOverflowOpenHaptic = onOverflowOpenHaptic,
            )
        }
    } else {
        if (showHistoryRecallTrigger) {
            ThemedIconButton(
                onClick = onRecallPrevious,
                minSize = resolvedTargetSize,
                modifier = Modifier
                    .defaultMinSize(minWidth = resolvedTargetSize, minHeight = resolvedTargetSize)
                    .testTag("world_chat_history_recall"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Nav.ChevronUp,
                    contentDescription = historyPrevLabel,
                    tint = contentColors.inactiveIcon,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        // Emoji picker toggle
        ThemedIconButton(
            onClick = onEmojiToggleClick,
            checked = emojiPickerOpen,
            minSize = resolvedTargetSize,
            modifier = Modifier
                .defaultMinSize(minWidth = resolvedTargetSize, minHeight = resolvedTargetSize)
                .testTag("world_chat_emoji_toggle"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Comms.EmojiGesture,
                contentDescription = emojiActionLabel,
                tint = if (emojiPickerOpen) contentColors.activeIcon else contentColors.inactiveIcon,
                modifier = Modifier.size(20.dp),
            )
        }

        // Push-to-dictate microphone button (hidden when SpeechRecognizer is unavailable)
        if (speechRecognitionAvailable) {
            val dictateIcon: @Composable () -> Unit = {
                Icon(
                    imageVector = if (isListening) LinkpointIcons.Media.Stop else LinkpointIcons.Media.VoiceMic,
                    contentDescription = dictateActionLabel,
                    tint = if (isListening) contentColors.listeningIcon else contentColors.inactiveIcon,
                    modifier = Modifier.size(20.dp),
                )
            }
            if (onDictateLongClick != null) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .defaultMinSize(minWidth = resolvedTargetSize, minHeight = resolvedTargetSize)
                        .minimumInteractiveComponentSize()
                        .clip(look.buttonShape)
                        .audioCombinedClickable(
                            role = Role.Button,
                            onClickLabel = dictateActionLabel,
                            onLongClickLabel = stringResource(R.string.world_command_palette_voice_cd),
                            sound = null,
                            longClickSound = null,
                            onClick = onDictateClick,
                            onLongClick = onDictateLongClick,
                        )
                        .semantics { stateDescription = dictateStateLabel }
                        .testTag("world_chat_dictate"),
                ) {
                    dictateIcon()
                }
            } else {
                ThemedIconButton(
                    onClick = onDictateClick,
                    playInteractionSound = false,
                    minSize = resolvedTargetSize,
                    modifier = Modifier
                        .defaultMinSize(minWidth = resolvedTargetSize, minHeight = resolvedTargetSize)
                        .semantics { stateDescription = dictateStateLabel }
                        .testTag("world_chat_dictate"),
                ) {
                    dictateIcon()
                }
            }
        }

        // Outgoing reply translation toggle
        ThemedIconButton(
            onClick = onTranslateToggleClick,
            checked = replyTranslateEnabled,
            minSize = resolvedTargetSize,
            modifier = Modifier
                .defaultMinSize(minWidth = resolvedTargetSize, minHeight = resolvedTargetSize)
                .testTag("world_chat_translate_toggle"),
        ) {
            Icon(
                imageVector = LinkpointIcons.System.Locale,
                contentDescription = translateActionLabel,
                tint = if (replyTranslateEnabled) contentColors.activeIcon else contentColors.inactiveIcon,
                modifier = Modifier.size(20.dp),
            )
        }

        // Roleplay strip toggle (collapsed by default)
        ThemedIconButton(
            onClick = onRoleplayToggleClick,
            checked = roleplayStripExpanded,
            minSize = resolvedTargetSize,
            modifier = Modifier
                .defaultMinSize(minWidth = resolvedTargetSize, minHeight = resolvedTargetSize)
                .testTag("world_chat_roleplay_toggle"),
        ) {
            Icon(
                imageVector = LinkpointIcons.System.EffectsSparkle,
                contentDescription = roleplayToggleLabel,
                tint = if (roleplayStripExpanded || roleplayOocActive) contentColors.activeIcon else contentColors.inactiveIcon,
                modifier = Modifier.size(20.dp),
            )
        }

        // Send button
        WorldChatSendButton(
            targetSize = resolvedTargetSize,
            canSend = canSend,
            contentColors = contentColors,
            onSendClick = onSendClick,
        )
    }
}

internal fun formatNearbyChatToastPreview(
    entry: ChatEntry,
    translatedBody: String?,
    privacyShieldActive: Boolean,
    redactedSender: String,
    redactedBody: String,
    labels: ChatAnnouncementLabels = ChatAnnouncementLabels(),
): Pair<String, String> = if (privacyShieldActive) {
    redactedSender to redactedBody
} else {
    val sender = AccessibleControlsDefaults.formatChatSenderHeader(entry, labels)
    val body = translatedBody ?: AccessibleControlsDefaults.formatChatBodyText(entry, labels)
    sender to body
}

@Composable
internal fun NearbyChatOverlayStrip(
    toasts: List<NearbyChatToastItem>,
    translationStates: Map<Long, MessageTranslationState>,
    privacyShieldActive: Boolean,
    shape: Shape,
    onTapToast: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val pack = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val highContrast = rememberHighContrastEnabled()
    val toastColors = resolveNearbyChatToastColors(
        colorScheme = cs,
        look = look,
        extra = lp,
        glassEnabled = glassEnabled,
        highContrast = highContrast,
    )
    val chatAnnounceLabels = chatAnnouncementLabels()
    val openHistoryActionLabel = stringResource(R.string.world_chat_toast_open_history_action)
    val redactedSender = stringResource(R.string.privacy_shield_redacted_chat_sender)
    val redactedBody = stringResource(R.string.privacy_shield_redacted_chat_body)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("world_chat_fading_overlay"),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(resolveNearbyChatToastSpacing(pack = pack, look = look)),
    ) {
        val count = toasts.size
        toasts.forEachIndexed { index, toast ->
            val ageFromNewest = (count - 1 - index).coerceAtLeast(0)
            val borderAlpha = when (ageFromNewest) {
                0 -> 0.55f
                1 -> 0.45f
                else -> 0.35f
            }
            val translationState = translationStates[toast.entry.id]
            val translatedBody = if (
                translationState is MessageTranslationState.Translated &&
                !translationState.showingOriginal
            ) {
                translationState.translatedText
            } else {
                null
            }
            val (sender, body) = formatNearbyChatToastPreview(
                entry = toast.entry,
                translatedBody = translatedBody,
                privacyShieldActive = privacyShieldActive,
                redactedSender = redactedSender,
                redactedBody = redactedBody,
                labels = chatAnnounceLabels,
            )
            val basePillContainerAlpha = resolveNearbyChatToastSurfaceAlpha(
                pack = pack,
                look = look,
                ageFromNewest = ageFromNewest,
            )
            val pillContainerColor = if (look.surfaceTreatment == SurfaceTreatment.GLOSS) {
                resolveNearbyChatToastGlossContainerColor(
                    containerColor = look.panelSurface.copy(alpha = basePillContainerAlpha),
                    colorScheme = cs,
                    extra = lp,
                    highContrast = highContrast,
                )
            } else {
                look.panelSurface.copy(alpha = basePillContainerAlpha)
            }
            val pillContainerAlpha = pillContainerColor.alpha
            val pillBorder: BorderStroke? = resolveNearbyChatToastBorder(
                pack = pack,
                look = look,
                borderAlpha = borderAlpha,
                surfaceBackground = pillContainerColor,
            )
            val isMacAquaGel = look.worldChatChrome.toastChromeStyle == NearbyChatToastChromeStyle.MAC_AQUA_GEL
            val pillElevation = if (pack.navChrome == NavChrome.SKEUOMORPH) look.cardElevation else 0.dp
            val pillChromeModifier = if (nearbyChatToastChromeDelegatesToSurfaceTreatment(look.worldChatChrome.toastChromeStyle)) {
                Modifier
            } else {
                when (look.worldChatChrome.toastChromeStyle) {
                    // ThemedSurface(applySurfaceTreatment = true) renders the canonical retro bevel frame.
                    NearbyChatToastChromeStyle.BEVEL_3D -> Modifier

                    NearbyChatToastChromeStyle.SKEUOMORPH_BEVEL ->
                        Modifier.roundedTactileBevel(
                            cornerRadius = pack.cornerMedium,
                            raised = true,
                            drawRim = false,
                        )

                    // ThemedSurface(applySurfaceTreatment = true) renders the canonical Frutiger Aero gloss pass.
                    NearbyChatToastChromeStyle.FRUTIGER_AERO_GLOSS -> Modifier

                    NearbyChatToastChromeStyle.PSP_XMB_FROSTED -> if (glassEnabled) {
                        Modifier.themedLiquidGlass(
                            cornerRadius = pack.cornerMedium.coerceAtLeast(8.dp),
                            alpha = pillContainerAlpha,
                            refractionStrength = 0.85f,
                            drawRim = false,
                        )
                    } else {
                        Modifier
                    }

                    NearbyChatToastChromeStyle.MAC_AQUA_GEL -> {
                        val aquaGel = resolveNearbyChatToastAquaGelStyle(
                            containerColor = pillContainerColor,
                            colorScheme = cs,
                            extra = lp,
                            cornerRadius = pack.cornerMedium,
                        )
                        Modifier.macAquaGel(
                            base = aquaGel.base,
                            highlight = aquaGel.highlight,
                            cornerRadius = aquaGel.cornerRadius,
                        )
                    }

                    NearbyChatToastChromeStyle.PIP_BOY_BRACKETS ->
                        Modifier.pipBoyCornerBrackets(
                            color = resolvePipBoyTacticalAccentColor(
                                accentColor = cs.primary,
                                surfaceBackground = pillContainerColor,
                                highContrast = highContrast,
                            ),
                            armLength = 6.dp,
                            strokeWidth = 1.5.dp,
                        )

                    NearbyChatToastChromeStyle.STARGATE_FRAME -> {
                        val tactical = stargateTacticalColors(
                            colorScheme = cs,
                            accentColor = cs.primary,
                            surfaceBackground = pillContainerColor,
                        )
                        Modifier.stargateTacticalFrame(
                            borderColor = tactical.border,
                            chevronColor = tactical.chevronActive,
                            chamferSize = pack.cornerMedium.coerceAtLeast(6.dp),
                            strokeWidth = 1.25.dp,
                            showChevronNotches = false,
                        )
                    }

                    NearbyChatToastChromeStyle.CYBERPUNK_TICKS ->
                        Modifier.cyberpunkCornerTicks(
                            color = resolveWorldChatBarCyberpunkTickColor(
                                colorScheme = cs,
                                surfaceBackground = look.panelSurface,
                                inputFocused = false,
                                highContrast = look.highContrast,
                            ),
                            cutSize = 5.dp,
                            armLength = 6.dp,
                            strokeWidth = 1.5.dp,
                        )

                    NearbyChatToastChromeStyle.ART_DECO_STEPPED ->
                        Modifier.artDecoSteppedFrame(
                            fallbackAccent = look.inputUnfocusedBorder.copy(alpha = borderAlpha),
                            outerStrokeWidth = 1.dp,
                            bracketStrokeWidth = 1.25.dp,
                            stepOuterLength = 7.dp,
                            stepInnerLength = 3.5.dp,
                            stepInset = 2.dp,
                            isFocused = false,
                            surfaceBackground = look.panelSurface,
                        )

                    NearbyChatToastChromeStyle.STANDARD -> Modifier
                }
            }

            val isPspXmbFrostedToast =
                !nearbyChatToastChromeDelegatesToSurfaceTreatment(look.worldChatChrome.toastChromeStyle) &&
                    look.worldChatChrome.toastChromeStyle == NearbyChatToastChromeStyle.PSP_XMB_FROSTED &&
                    glassEnabled
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                shape = shape,
                containerColor = if (isMacAquaGel || isPspXmbFrostedToast) Color.Transparent else pillContainerColor,
                contentColor = toastColors.body,
                border = pillBorder,
                useDefaultBorder = false,
                tonalElevation = if (pack.navChrome == NavChrome.SKEUOMORPH) pillElevation else null,
                shadowElevation = if (pack.navChrome == NavChrome.SKEUOMORPH) pillElevation else null,
                applySurfaceTreatment = resolveNearbyChatToastApplySurfaceTreatment(
                    navChrome = pack.navChrome,
                    toastChromeStyle = look.worldChatChrome.toastChromeStyle,
                    glassEnabled = glassEnabled,
                ),
                modifier = Modifier
                    .padding(end = LocalLinkpointDensity.current.controlHorizontalPadding)
                    .defaultMinSize(minHeight = 48.dp)
                    .minimumInteractiveComponentSize()
                    .then(
                        if (isMacAquaGel) {
                            Modifier
                                .clip(shape)
                                .then(pillChromeModifier)
                        } else {
                            pillChromeModifier.clip(shape)
                        },
                    )
                    .audioClickable(
                        role = Role.Button,
                        onClickLabel = openHistoryActionLabel,
                        onClick = onTapToast,
                    )
                    .semantics(mergeDescendants = true) {}
                    .testTag("world_chat_toast_item_${toast.entry.id}"),
            ) {
                FrostedBackdropScope(
                    active = isPspXmbFrostedToast,
                    containerTint = cs.surfaceContainerHigh,
                    rawContentColor = toastColors.body,
                    glassAlpha = pillContainerAlpha,
                    refractionStrength = 0.85f,
                ) {
                    val formattedLine = buildAnnotatedString {
                        withStyle(
                            SpanStyle(
                                color = toastColors.sender,
                                fontWeight = FontWeight.SemiBold,
                            ),
                        ) {
                            append("$sender: ")
                        }
                        append(body)
                    }
                    Box(
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = 7.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(
                            text = formattedLine,
                            style = MaterialTheme.typography.bodySmall,
                            color = toastColors.body,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WorldChatMiniFeed(
    lines: List<ChatEntry>,
    translationStates: Map<Long, MessageTranslationState>,
    containerColor: Color,
    border: BorderStroke?,
    shape: Shape,
    onOpenFullChat: () -> Unit,
    onLinkClick: (uri: String, sender: String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val pack = LocalLinkpointLayout.current
    val chatAnnounceLabels = chatAnnouncementLabels()
    val listState = rememberLazyListState()
    val scrollItems = remember(lines) {
        lines.map { TranscriptScrollItem(id = it.id, isOutgoing = it.outgoing) }
    }
    val autoScroll = rememberTranscriptAutoScrollState(
        listState = listState,
        items = scrollItems,
        animateScroll = false,
    )
    val frameModifier = when (pack.navChrome) {
        NavChrome.STARGATE_COMMAND -> {
            val tactical = stargateTacticalColors(
                colorScheme = cs,
                accentColor = cs.primary,
                surfaceBackground = containerColor,
            )
            Modifier.stargateTacticalFrame(
                borderColor = tactical.border,
                chevronColor = tactical.chevronActive,
                chamferSize = pack.cornerMedium.coerceAtLeast(6.dp),
                showChevronNotches = false,
            )
        }

        NavChrome.CYBERPUNK -> {
            Modifier.cyberpunkTacticalFrameForSurface(
                accentColor = cs.primary,
                containerColor = containerColor,
                colorScheme = cs,
                cutSize = pack.cornerMedium.coerceAtLeast(6.dp),
                showTopEdgeTicks = false,
                highContrast = look.highContrast,
            )
        }

        NavChrome.LEFT_RAIL -> {
            Modifier.artDecoSteppedFrame(
                fallbackAccent = look.inputUnfocusedBorder,
                isFocused = false,
                surfaceBackground = containerColor,
            )
        }

        NavChrome.BOTTOM_DOCK,
        NavChrome.BOTTOM_TERMINAL,
        NavChrome.LCARS_SPLIT_FRAME,
        NavChrome.TOP_PIVOT,
        NavChrome.BOTTOM_EDITORIAL,
        NavChrome.ORBITAL_HUD,
        NavChrome.COMPACT_DOCK,
        NavChrome.PIP_BOY,
        NavChrome.LIQUID_GLASS,
        NavChrome.M3_EXPRESSIVE,
        NavChrome.WINAMP_CLASSIC,
        NavChrome.WIN95_CLASSIC,
        NavChrome.SKEUOMORPH,
        NavChrome.FRUTIGER_AERO,
        NavChrome.PSP_XMB,
        NavChrome.MAC_AQUA,
        NavChrome.SWISS_GRID,
        NavChrome.BRUTALIST,
        -> Modifier
    }
    ThemedSurface(
        role = ThemedSurfaceRole.PANEL,
        shape = shape,
        containerColor = containerColor,
        contentColor = cs.onSurface,
        border = border,
        useDefaultBorder = false,
        modifier = Modifier
            .fillMaxWidth()
            .then(frameModifier)
            .testTag("world_chat_feed"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(contentCs.hudOverlaySurface(look))
                    .padding(start = LocalLinkpointDensity.current.screenPadding, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.world_world_chat_bar_local_chat),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = contentCs.primary,
                )
                ThemedButton(
                    onClick = onOpenFullChat,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("world_chat_open_full"),
                    variant = ThemedButtonVariant.TEXT,
                ) {
                    Text(stringResource(R.string.world_world_chat_bar_full_chat), style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        imageVector = LinkpointIcons.Action.OpenExternal,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            if (lines.isEmpty()) {
                Text(
                    text = stringResource(R.string.world_world_chat_bar_no_nearby_chat_yet),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.padding(
                        horizontal = LocalLinkpointDensity.current.screenPadding,
                        vertical = LocalLinkpointDensity.current.rowVerticalPadding,
                    ),
                )
            } else {
                Box(Modifier.fillMaxWidth()) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 144.dp)
                            .padding(
                                horizontal = LocalLinkpointDensity.current.screenPadding,
                                vertical = LocalLinkpointDensity.current.compactSpacing,
                            ),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        items(lines, key = { it.id }) { entry ->
                            val sender = AccessibleControlsDefaults.formatChatSenderHeader(
                                entry,
                                chatAnnounceLabels,
                            )
                            val body = AccessibleControlsDefaults.formatChatBodyText(
                                entry,
                                chatAnnounceLabels,
                            )
                            val translationState = translationStates[entry.id]
                            val translatedActive = translationState is MessageTranslationState.Translated &&
                                !translationState.showingOriginal
                            val displayBody = if (translatedActive) {
                                translationState.translatedText
                            } else {
                                body
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .semantics(mergeDescendants = true) {},
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                            ) {
                                Text(
                                    text = "$sender:",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (entry.outgoing) contentCs.primary else contentCs.tertiary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 120.dp),
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                ) {
                                    LinkifiedMessageText(
                                        messageId = entry.id,
                                        rawText = displayBody,
                                        onLinkClick = { uri -> onLinkClick(uri, sender) },
                                        modifier = Modifier.fillMaxWidth(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = contentCs.onSurface,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (translatedActive) {
                                        Text(
                                            text = stringResource(
                                                R.string.social_chat_translated_from,
                                                SupportedTranslationLanguages.displayNameFor(translationState.sourceLanguage),
                                            ),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = contentCs.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.testTag("world_chat_feed_translated_${entry.id}"),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    TranscriptJumpToBottomPill(
                        visible = autoScroll.showJumpPill,
                        unreadBelowCount = autoScroll.unreadBelowCount,
                        onClick = autoScroll.jumpToBottom,
                        compact = true,
                        testTag = "world_chat_jump_to_bottom_pill",
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(
                                end = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                bottom = LocalLinkpointDensity.current.menuItemVerticalPadding,
                            ),
                    )
                }
            }
        }
    }
}
