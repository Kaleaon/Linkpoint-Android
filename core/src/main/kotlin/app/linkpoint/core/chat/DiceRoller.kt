package app.linkpoint.core.chat

import kotlin.random.Random

/**
 * Parsed, bounded tabletop dice roll specification (`NdS`, optional `+M`/`-M` modifier).
 *
 * Counts are clamped to `[DiceRoller.MIN_DICE_COUNT]..[DiceRoller.MAX_DICE_COUNT]` and sides to
 * `[DiceRoller.MIN_DICE_SIDES]..[DiceRoller.MAX_DICE_SIDES]` to prevent memory or chat spam abuse.
 */
data class DiceRollSpec(
    val count: Int,
    val sides: Int,
    val modifier: Int = 0,
    val wasClamped: Boolean = false,
) {
    init {
        require(count in DiceRoller.MIN_DICE_COUNT..DiceRoller.MAX_DICE_COUNT) {
            "count must be in ${DiceRoller.MIN_DICE_COUNT}..${DiceRoller.MAX_DICE_COUNT}, was $count"
        }
        require(sides in DiceRoller.MIN_DICE_SIDES..DiceRoller.MAX_DICE_SIDES) {
            "sides must be in ${DiceRoller.MIN_DICE_SIDES}..${DiceRoller.MAX_DICE_SIDES}, was $sides"
        }
        require(modifier in -DiceRoller.MAX_ABS_MODIFIER..DiceRoller.MAX_ABS_MODIFIER) {
            "modifier must be in ${-DiceRoller.MAX_ABS_MODIFIER}..${DiceRoller.MAX_ABS_MODIFIER}, was $modifier"
        }
    }

    /** Canonical normalized notation string such as `1d20+4`, `2d6`, or `1d100-5`. */
    fun toNotation(): String = buildString {
        val _ = append(count)
        val _ = append('d')
        val _ = append(sides)
        when {
            modifier > 0 -> {
                val _ = append('+')
                val _ = append(modifier)
            }

            modifier < 0 -> {
                val _ = append(modifier)
            }
        }
    }
}

/** Evaluated outcome of a single [DiceRollSpec] execution. */
data class DiceRollResult(
    val spec: DiceRollSpec,
    val rolls: List<Int>,
    val total: Int,
) {
    /**
     * Formats a concise chat-ready summary displaying the normalized notation, total, individual
     * die results, and modifier (e.g. `Roll 1d20+4 = 18 [14 + 4]`, `Roll 2d6 = 8 [3, 5]`).
     */
    fun formatForChat(): String {
        val diceBreakdown = rolls.joinToString(", ")
        val detail = when {
            spec.modifier > 0 -> "$diceBreakdown + ${spec.modifier}"
            spec.modifier < 0 -> "$diceBreakdown - ${-spec.modifier}"
            else -> diceBreakdown
        }
        return "Roll ${spec.toNotation()} = $total [$detail]"
    }
}

/**
 * Pure-Kotlin tabletop dice notation parser and evaluator for roleplay encounters.
 */
object DiceRoller {
    const val MIN_DICE_COUNT: Int = 1
    const val MAX_DICE_COUNT: Int = 20
    const val MIN_DICE_SIDES: Int = 2
    const val MAX_DICE_SIDES: Int = 1_000
    const val MAX_ABS_MODIFIER: Int = 10_000

    private val NOTATION_REGEX = Regex(
        pattern = "^(\\d*)\\s*[dD]\\s*(\\d+)(?:\\s*([+-])\\s*(\\d+))?$",
    )

    /**
     * Parses [expression] in standard `NdS[+/-M]` notation (also accepting shorthand `d20` for
     * `1d20`). Returns `null` for malformed syntax or non-positive counts/sides (`0d6`, `1d1`).
     * Counts above [MAX_DICE_COUNT], sides above [MAX_DICE_SIDES], and modifiers beyond
     * `±[MAX_ABS_MODIFIER]` are clamped cleanly with [DiceRollSpec.wasClamped] set to `true`.
     */
    fun parse(expression: String): DiceRollSpec? {
        val trimmed = expression.trim()
        if (trimmed.isEmpty()) return null
        val match = NOTATION_REGEX.matchEntire(trimmed) ?: return null

        val countGroup = match.groupValues[1]
        val rawCount = if (countGroup.isEmpty()) {
            1L
        } else {
            countGroup.toLongOrNull() ?: Long.MAX_VALUE
        }
        if (rawCount < MIN_DICE_COUNT.toLong()) return null

        val rawSides = match.groupValues[2].toLongOrNull() ?: Long.MAX_VALUE
        if (rawSides < MIN_DICE_SIDES.toLong()) return null

        val signGroup = match.groupValues[3]
        val modGroup = match.groupValues[4]
        val rawModifier = if (signGroup.isEmpty()) {
            0L
        } else {
            val mag = modGroup.toLongOrNull() ?: Long.MAX_VALUE
            if (signGroup == "-") -mag else mag
        }

        val clampedCount = rawCount.coerceIn(MIN_DICE_COUNT.toLong(), MAX_DICE_COUNT.toLong()).toInt()
        val clampedSides = rawSides.coerceIn(MIN_DICE_SIDES.toLong(), MAX_DICE_SIDES.toLong()).toInt()
        val clampedModifier = rawModifier.coerceIn(-MAX_ABS_MODIFIER.toLong(), MAX_ABS_MODIFIER.toLong()).toInt()
        val wasClamped = clampedCount.toLong() != rawCount ||
            clampedSides.toLong() != rawSides ||
            clampedModifier.toLong() != rawModifier

        return DiceRollSpec(
            count = clampedCount,
            sides = clampedSides,
            modifier = clampedModifier,
            wasClamped = wasClamped,
        )
    }

    /** Evaluates [spec] using [random] and returns individual die results and total. */
    fun roll(
        spec: DiceRollSpec,
        random: Random = Random.Default,
    ): DiceRollResult {
        val rolls = List(spec.count) { random.nextInt(1, spec.sides + 1) }
        val total = rolls.sum() + spec.modifier
        return DiceRollResult(
            spec = spec,
            rolls = rolls,
            total = total,
        )
    }

    /** Convenience helper that parses [expression] and rolls it with [random], or returns `null`. */
    fun parseAndRoll(
        expression: String,
        random: Random = Random.Default,
    ): DiceRollResult? = parse(expression)?.let { roll(it, random) }
}
