package app.linkpoint.core.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class DiceRollerTest {

    @Test
    fun parseHandlesStandardShorthandAndModifierNotation() {
        assertEquals(DiceRollSpec(1, 20, 4), DiceRoller.parse("1d20+4"))
        assertEquals(DiceRollSpec(1, 20, 0), DiceRoller.parse("d20"))
        assertEquals(DiceRollSpec(2, 6, -1), DiceRoller.parse("2D6 - 1"))
        assertEquals(DiceRollSpec(3, 100, 12), DiceRoller.parse("  3d100 + 12  "))
    }

    @Test
    fun parseClampsExcessiveCountsSidesAndModifiers() {
        val clampedCount = DiceRoller.parse("50d6")
        assertNotNull(clampedCount)
        assertEquals(DiceRoller.MAX_DICE_COUNT, clampedCount!!.count)
        assertEquals(6, clampedCount.sides)
        assertTrue(clampedCount.wasClamped)

        val clampedSides = DiceRoller.parse("1d9999")
        assertNotNull(clampedSides)
        assertEquals(1, clampedSides!!.count)
        assertEquals(DiceRoller.MAX_DICE_SIDES, clampedSides.sides)
        assertTrue(clampedSides.wasClamped)

        val clampedMod = DiceRoller.parse("1d20+999999")
        assertNotNull(clampedMod)
        assertEquals(DiceRoller.MAX_ABS_MODIFIER, clampedMod!!.modifier)
        assertTrue(clampedMod.wasClamped)

        val unclamped = DiceRoller.parse("2d6+3")
        assertNotNull(unclamped)
        assertFalse(unclamped!!.wasClamped)
    }

    @Test
    fun parseRejectsInvalidOrNonPositiveExpressions() {
        val invalid = listOf("", "   ", "0d6", "1d0", "1d1", "2d", "abc", "1d20+", "1d20++2", "2d6*2")
        for (expr in invalid) {
            assertNull("Expected '$expr' to fail parsing", DiceRoller.parse(expr))
        }
    }

    @Test
    fun rollProducesBoundedValuesAndDeterministicFormattedSummary() {
        val spec = DiceRoller.parse("2d6+3")!!
        val result = DiceRoller.roll(spec, Random(42))
        assertEquals(2, result.rolls.size)
        assertTrue(result.rolls.all { it in 1..6 })
        assertEquals(result.rolls.sum() + 3, result.total)
        assertEquals(
            "Roll 2d6+3 = ${result.total} [${result.rolls.joinToString(", ")} + 3]",
            result.formatForChat(),
        )

        val negSpec = DiceRoller.parse("1d20-2")!!
        val negResult = DiceRoller.roll(negSpec, Random(7))
        assertEquals(
            "Roll 1d20-2 = ${negResult.total} [${negResult.rolls.single()} - 2]",
            negResult.formatForChat(),
        )

        val plainSpec = DiceRoller.parse("d100")!!
        val plainResult = DiceRoller.roll(plainSpec, Random(99))
        assertEquals(
            "Roll 1d100 = ${plainResult.total} [${plainResult.rolls.single()}]",
            plainResult.formatForChat(),
        )
    }
}
