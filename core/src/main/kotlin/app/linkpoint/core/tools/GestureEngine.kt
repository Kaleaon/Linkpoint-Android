package app.linkpoint.core.tools

import java.util.UUID

/** One step inside a decoded Second Life gesture asset (`AssetType = 21`). */
sealed class GestureStep {
    data class Animation(val name: String, val assetId: UUID, val stop: Boolean = false) : GestureStep()
    data class Sound(val name: String, val assetId: UUID) : GestureStep()
    data class Chat(val text: String) : GestureStep()
    data class Wait(
        val waitSeconds: Float,
        val waitForAnimations: Boolean = false,
        val waitForTime: Boolean = waitSeconds > 0f,
    ) : GestureStep()
}

/** A decoded Second Life gesture asset. */
data class GestureAsset(
    val version: Int = 2,
    val key: Int = 0,
    val mask: Int = 0,
    val trigger: String = "",
    val replaceWith: String = "",
    val steps: List<GestureStep> = emptyList(),
)

/** An active gesture tracked by the session (from login `gestures` list or `ActivateGestures`). */
data class ActiveGesture(
    val itemId: UUID,
    val assetId: UUID,
    val name: String = "",
    val trigger: String = "",
    val replaceWith: String = "",
    val steps: List<GestureStep> = emptyList(),
    val loaded: Boolean = false,
)

/** Result of matching all active chat gesture triggers in a single outgoing message. */
data class ChatTriggerMatch(
    val gestures: List<ActiveGesture>,
    val revisedText: String,
)

/**
 * Pure-Kotlin Second Life gesture parser, serializer, and chat trigger matcher.
 * Encodes and decodes the official LLMultiGesture text asset format (version 2).
 */
object GestureEngine {
    const val VERSION = 2
    const val MAX_STEPS = 64
    const val MAX_WAIT_SECONDS = 30f
    const val ANIM_FLAG_STOP = 0x01
    const val WAIT_FLAG_TIME = 0x01
    const val WAIT_FLAG_ALL_ANIM = 0x02

    private val NULL_UUID = UUID(0L, 0L)

    /**
     * Merge freshly loaded gestures into the active list.
     *
     * A loaded gesture replaces an active entry only when BOTH itemId and
     * assetId still match: a gesture deactivated or replaced (same item,
     * new asset) while its fetch was in flight must not be resurrected or
     * overwritten by the stale load. Returns [existing] itself when nothing
     * changed, so callers do not emit a spurious state update.
     */
    fun mergeLoadedActiveGestures(
        existing: List<ActiveGesture>,
        loaded: Collection<ActiveGesture>,
    ): List<ActiveGesture> {
        if (existing.isEmpty() || loaded.isEmpty()) return existing
        val loadedByItemId = loaded.associateBy { it.itemId }
        var changed = false
        val next = existing.map { entry ->
            val replacement = loadedByItemId[entry.itemId]
            if (replacement != null && replacement.assetId == entry.assetId) {
                changed = true
                replacement
            } else {
                entry
            }
        }
        return if (changed) next else existing
    }

    /**
     * Sanitize single-line header and step text fields so embedded CR/LF characters
     * cannot corrupt the line-delimited `LLMultiGesture` v2 format.
     */
    fun sanitizeSingleLine(value: String): String = value.replace("\r\n", " ").replace('\r', ' ').replace('\n', ' ').trim()

    /**
     * Serialize a [GestureAsset] into the official Second Life `LLMultiGesture` v2 UTF-8 text
     * payload, enforcing the 64-step cap, `0f..30f` wait-second clamping, and single-line text
     * sanitization while preserving [GestureAsset.key] and [GestureAsset.mask].
     */
    fun serializeAsset(asset: GestureAsset): ByteArray {
        val normalizedSteps = asset.steps
            .filterNot { it is GestureStep.Chat && sanitizeSingleLine(it.text).isEmpty() }
            .take(MAX_STEPS)
        val sb = StringBuilder(256)
        val _ = sb.append(VERSION).append('\n')
        val _ = sb.append(asset.key).append('\n')
        val _ = sb.append(asset.mask).append('\n')
        val _ = sb.append(sanitizeSingleLine(asset.trigger)).append('\n')
        val _ = sb.append(sanitizeSingleLine(asset.replaceWith)).append('\n')
        val _ = sb.append(normalizedSteps.size).append('\n')
        for (step in normalizedSteps) {
            when (step) {
                is GestureStep.Animation -> {
                    val flags = if (step.stop) ANIM_FLAG_STOP else 0
                    val _ = sb.append(0).append('\n')
                    val _ = sb.append(sanitizeSingleLine(step.name)).append('\n')
                    val _ = sb.append(step.assetId).append('\n')
                    val _ = sb.append(flags).append('\n')
                }

                is GestureStep.Sound -> {
                    val _ = sb.append(1).append('\n')
                    val _ = sb.append(sanitizeSingleLine(step.name)).append('\n')
                    val _ = sb.append(step.assetId).append('\n')
                    val _ = sb.append(0).append('\n')
                }

                is GestureStep.Chat -> {
                    val _ = sb.append(2).append('\n')
                    val _ = sb.append(sanitizeSingleLine(step.text)).append('\n')
                    val _ = sb.append(0).append('\n')
                }

                is GestureStep.Wait -> {
                    val rawSeconds = if (step.waitSeconds.isFinite()) step.waitSeconds else 0f
                    val clampedSeconds = rawSeconds.coerceIn(0f, MAX_WAIT_SECONDS)
                    val flags = (if (step.waitForTime) WAIT_FLAG_TIME else 0) or
                        (if (step.waitForAnimations) WAIT_FLAG_ALL_ANIM else 0)
                    val encodedSeconds = if (flags == 0) 0f else clampedSeconds
                    val _ = sb.append(3).append('\n')
                    val _ = sb.append(encodedSeconds).append('\n')
                    val _ = sb.append(flags).append('\n')
                }
            }
        }
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    fun parseAsset(rawBytes: ByteArray): GestureAsset? {
        val text = rawBytes.toString(Charsets.UTF_8)
        val lines = text.replace("\r\n", "\n").split('\n')
        if (lines.size < 6) return null
        val version = lines[0].trim().toIntOrNull() ?: return null
        val key = lines[1].trim().toIntOrNull() ?: 0
        val mask = lines[2].trim().toIntOrNull() ?: 0
        val trigger = lines[3].trim()
        val replaceWith = lines[4].trim()
        val count = lines[5].trim().toIntOrNull()?.coerceIn(0, 64) ?: 0
        var idx = 6
        val steps = ArrayList<GestureStep>(count)
        for (i in 0 until count) {
            if (idx >= lines.size) break
            val stepType = lines[idx++].trim().toIntOrNull() ?: break
            when (stepType) {
                0 -> { // ANIMATION
                    if (idx + 2 >= lines.size) break
                    val animName = lines[idx++].trim()
                    val animId = runCatching { UUID.fromString(lines[idx++].trim()) }.getOrDefault(NULL_UUID)
                    val flags = lines[idx++].trim().toIntOrNull() ?: 0
                    steps += GestureStep.Animation(animName, animId, stop = (flags and 1) != 0)
                }

                1 -> { // SOUND
                    if (idx + 2 >= lines.size) break
                    val sndName = lines[idx++].trim()
                    val sndId = runCatching { UUID.fromString(lines[idx++].trim()) }.getOrDefault(NULL_UUID)
                    idx++ // flags
                    steps += GestureStep.Sound(sndName, sndId)
                }

                2 -> { // CHAT
                    if (idx + 1 >= lines.size) break
                    val chatText = lines[idx++].trim()
                    idx++ // flags
                    if (chatText.isNotEmpty()) steps += GestureStep.Chat(chatText)
                }

                3 -> { // WAIT
                    if (idx + 1 >= lines.size) break
                    val waitSec = lines[idx++].trim().toFloatOrNull()?.coerceIn(0f, 30f) ?: 0f
                    val flags = lines[idx++].trim().toIntOrNull() ?: 0
                    val waitForAnimations = (flags and WAIT_FLAG_ALL_ANIM) != 0
                    val waitForTime = (flags and WAIT_FLAG_TIME) != 0 || (flags == 0 && waitSec > 0f)
                    steps += GestureStep.Wait(
                        waitSeconds = waitSec,
                        waitForAnimations = waitForAnimations,
                        waitForTime = waitForTime,
                    )
                }

                else -> break
            }
        }
        return GestureAsset(version, key, mask, trigger, replaceWith, steps)
    }

    private data class TriggerEdit(
        val start: Int,
        val end: Int,
        val replaceWith: String,
    )

    /**
     * Find all active gestures whose trigger matches [outgoingChat] (case-insensitive word-boundary
     * match anywhere in the original trimmed message) and return every matched gesture together
     * with the cumulatively revised outgoing chat text.
     *
     * Matching runs once against the original trimmed text so replacement text from one gesture
     * cannot cascade into triggering another gesture. Non-overlapping text edits (non-blank
     * [ActiveGesture.replaceWith] substitutions and blank slash-trigger removals) are applied from
     * right to left so earlier character indices remain valid. When multiple active gestures match
     * overlapping spans, all matched gestures are returned while the first claimed edit wins.
     */
    fun matchChatTriggers(outgoingChat: String, activeGestures: List<ActiveGesture>): ChatTriggerMatch? {
        val trimmed = outgoingChat.trim()
        if (trimmed.isEmpty()) return null
        val matchedGestures = ArrayList<ActiveGesture>()
        val edits = ArrayList<TriggerEdit>()
        for (g in activeGestures) {
            val trig = g.trigger.trim()
            if (trig.isEmpty()) continue
            val matchStart = findTriggerMatchStart(trimmed, trig) ?: continue
            val matchEnd = matchStart + trig.length
            matchedGestures += g
            val replace = g.replaceWith.trim()
            val needsEdit = replace.isNotEmpty() || trig.startsWith("/")
            if (needsEdit && edits.none { it.start < matchEnd && matchStart < it.end }) {
                edits += TriggerEdit(matchStart, matchEnd, replace)
            }
        }
        if (matchedGestures.isEmpty()) return null
        var revised = trimmed
        for (edit in edits.sortedByDescending { it.start }) {
            revised = if (edit.replaceWith.isNotEmpty()) {
                revised.replaceRange(edit.start, edit.end, edit.replaceWith)
            } else {
                stripSlashTrigger(revised, edit.start, edit.end)
            }
        }
        return ChatTriggerMatch(matchedGestures, revised)
    }

    /**
     * Find an active gesture whose trigger matches [outgoingChat] (case-insensitive word-boundary
     * match anywhere in the message) and return the first matched gesture + revised outgoing chat
     * text.
     *
     * Delegates to [matchChatTriggers] for backward compatibility.
     */
    fun matchChatTrigger(outgoingChat: String, activeGestures: List<ActiveGesture>): Pair<ActiveGesture, String>? {
        val matched = matchChatTriggers(outgoingChat, activeGestures) ?: return null
        return matched.gestures.first() to matched.revisedText
    }

    private fun Char.isTriggerWordChar(): Boolean = isLetterOrDigit() || this == '_'

    private fun findTriggerMatchStart(text: String, trigger: String): Int? {
        val isSlashTrigger = trigger.startsWith("/")
        var searchFrom = 0
        while (searchFrom <= text.length - trigger.length) {
            val idx = text.indexOf(trigger, startIndex = searchFrom, ignoreCase = true)
            if (idx < 0) return null
            val end = idx + trigger.length
            val startOk = idx == 0 ||
                (!text[idx - 1].isTriggerWordChar() && !(isSlashTrigger && text[idx - 1] == '/'))
            val endOk = end == text.length || !text[end].isTriggerWordChar()
            if (startOk && endOk) return idx
            searchFrom = idx + 1
        }
        return null
    }

    private fun stripSlashTrigger(text: String, start: Int, end: Int): String {
        val before = text.substring(0, start)
        val after = text.substring(end)
        return when {
            before.isEmpty() -> after.trimStart()

            after.isEmpty() -> before.trimEnd()

            before.last().isWhitespace() && after.first().isWhitespace() ->
                "${before.trimEnd()} ${after.trimStart()}"

            else -> (before + after).trim()
        }
    }
}
