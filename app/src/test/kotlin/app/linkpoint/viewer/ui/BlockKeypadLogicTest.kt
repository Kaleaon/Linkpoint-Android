package app.linkpoint.viewer.ui

import androidx.compose.ui.input.key.Key
import app.linkpoint.core.model.ObjectPayPrice
import app.linkpoint.viewer.ui.components.BlockKeypadAxis
import app.linkpoint.viewer.ui.components.BlockKeypadHardwareKey
import app.linkpoint.viewer.ui.components.BlockKeypadLogic
import app.linkpoint.viewer.ui.components.BlockKeypadUnitPosition
import app.linkpoint.viewer.ui.components.mapBlockKeypadHardwareKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.UUID

class BlockKeypadLogicTest {

    @Test
    fun singleValueLindenBoundsAndClampingWorkAsExpected() {
        // Default integer entry up to DEFAULT_MAX_DIGITS (7)
        var draft = ""
        for (digit in listOf(1, 2, 3, 4, 5, 6, 7, 8)) {
            draft = BlockKeypadLogic.appendDigit(draft, digit, maxDigits = BlockKeypadLogic.DEFAULT_MAX_DIGITS)
        }
        assertEquals("1234567", draft)

        // Optional clamping to known balance
        assertEquals(
            "500",
            BlockKeypadLogic.appendDigit(
                current = "60",
                digit = 0,
                maxDigits = BlockKeypadLogic.DEFAULT_MAX_DIGITS,
                maxValue = 500,
                clampToMax = true,
            ),
        )
        // Flagging mode (default clampToMax = false) preserves typed digits for inline error display
        assertEquals(
            "600",
            BlockKeypadLogic.appendDigit(
                current = "60",
                digit = 0,
                maxDigits = BlockKeypadLogic.DEFAULT_MAX_DIGITS,
                maxValue = 500,
                clampToMax = false,
            ),
        )

        // Validation with minValue = 1 and maxValue = 500
        assertNull(BlockKeypadLogic.parseAndValidate("0", minValue = 1, maxValue = 500))
        assertEquals(1, BlockKeypadLogic.parseAndValidate("1", minValue = 1, maxValue = 500))
        assertEquals(500, BlockKeypadLogic.parseAndValidate("500", minValue = 1, maxValue = 500))
        assertNull(BlockKeypadLogic.parseAndValidate("501", minValue = 1, maxValue = 500))
        assertTrue(BlockKeypadLogic.isOutOfBounds("0", minValue = 1, maxValue = 500))
        assertTrue(BlockKeypadLogic.isBelowMin("0", minValue = 1))
        assertTrue(BlockKeypadLogic.isOutOfBounds("501", minValue = 1, maxValue = 500))
        assertTrue(BlockKeypadLogic.isAboveMax("501", maxValue = 500))
        assertFalse(BlockKeypadLogic.isOutOfBounds("250", minValue = 1, maxValue = 500))

        // Unbounded maxValue (LindeX buy flow)
        assertEquals(5000, BlockKeypadLogic.parseAndValidate("5000", minValue = 1, maxValue = null))
        assertFalse(BlockKeypadLogic.isOutOfBounds("50000", minValue = 1, maxValue = null))
        assertFalse(BlockKeypadLogic.isAboveMax("50000", maxValue = null))
    }

    @Test
    fun presetsAndDecimalAndFormattingHelpers() {
        // Presets respect min/max bounds
        assertEquals("2500", BlockKeypadLogic.applyPreset(2500, minValue = 1, maxValue = null))
        assertEquals("300", BlockKeypadLogic.applyPreset(500, minValue = 1, maxValue = 300))
        // When balance is 0 (< minValue 1), preset retains positive value so out-of-bounds error triggers
        assertEquals("50", BlockKeypadLogic.applyPreset(50, minValue = 1, maxValue = 0))

        // Decimal entry is disabled by default and opt-in via allowDecimal
        assertEquals("12", BlockKeypadLogic.appendDecimal("12", allowDecimal = false))
        assertEquals("12.", BlockKeypadLogic.appendDecimal("12", allowDecimal = true))
        assertEquals("12.", BlockKeypadLogic.appendDecimal("12.", allowDecimal = true))
        assertEquals("0.", BlockKeypadLogic.appendDecimal("", allowDecimal = true))
        assertEquals("12.5", BlockKeypadLogic.appendDigit("12.", 5, maxDigits = 7))

        // Display and bound formatting
        assertEquals("—", BlockKeypadLogic.formatNumericDisplay("", Locale.US))
        assertEquals("2,500", BlockKeypadLogic.formatNumericDisplay("2500", Locale.US))
        assertEquals(
            "L$ 500",
            BlockKeypadLogic.formatBoundWithUnit(500, "L$", BlockKeypadUnitPosition.PREFIX, Locale.US),
        )
        assertEquals(
            "512 m",
            BlockKeypadLogic.formatBoundWithUnit(512, "m", BlockKeypadUnitPosition.SUFFIX, Locale.US),
        )
    }

    @Test
    fun paymentModalAndTransactionsPresetsMatchSpecification() {
        assertEquals(listOf(50, 100, 250, 500), LindenPaymentModalDefaults.keypadPresets(isResident = true, payPrice = null))
        val vendorPayPrice = ObjectPayPrice(
            objectId = UUID.randomUUID(),
            defaultPayPrice = ObjectPayPrice.PAY_DEFAULT,
            rawButtons = listOf(25, 75, 150, 300),
        )
        assertEquals(
            listOf(25, 75, 150, 300),
            LindenPaymentModalDefaults.keypadPresets(isResident = false, payPrice = vendorPayPrice),
        )
        assertEquals(
            listOf(50, 100, 250, 500),
            LindenPaymentModalDefaults.keypadPresets(
                isResident = false,
                payPrice = ObjectPayPrice(
                    objectId = UUID.randomUUID(),
                    defaultPayPrice = ObjectPayPrice.PAY_DEFAULT,
                    rawButtons = emptyList(),
                ),
            ),
        )
        assertEquals(listOf(1000, 2500), TransactionsLogic.LINDEX_PACKAGE_AMOUNTS)
        assertEquals(listOf(500, 1000, 2500, 5000), TransactionsLogic.LINDEX_BUY_PRESETS)
    }

    @Test
    fun slurlCoordinateHelpersRemainIntact() {
        assertEquals(BlockKeypadAxis.X, BlockKeypadLogic.defaultAxisForSlurl("secondlife://Ahern"))
        assertEquals(BlockKeypadAxis.Y, BlockKeypadLogic.defaultAxisForSlurl("secondlife://Ahern/128"))
        assertEquals(BlockKeypadAxis.Z, BlockKeypadLogic.defaultAxisForSlurl("secondlife://Ahern/128/64"))
        assertEquals(BlockKeypadAxis.X, BlockKeypadLogic.defaultAxisForSlurl("secondlife://Ahern/128/64/25"))
        assertEquals(
            "secondlife://Ahern/128/64/25",
            BlockKeypadLogic.applyCoordinatesToSlurl("secondlife://Ahern", x = 128, y = 64, z = 25),
        )
    }

    @Test
    fun hardwareKeyMappingAndAxisCyclingWorkWithoutInterceptingDpadOrDismissal() {
        val rowDigits = listOf(
            Key.Zero,
            Key.One,
            Key.Two,
            Key.Three,
            Key.Four,
            Key.Five,
            Key.Six,
            Key.Seven,
            Key.Eight,
            Key.Nine,
        )
        val numPadDigits = listOf(
            Key.NumPad0,
            Key.NumPad1,
            Key.NumPad2,
            Key.NumPad3,
            Key.NumPad4,
            Key.NumPad5,
            Key.NumPad6,
            Key.NumPad7,
            Key.NumPad8,
            Key.NumPad9,
        )
        rowDigits.forEachIndexed { index, key ->
            assertEquals(BlockKeypadHardwareKey.Digit(index), mapBlockKeypadHardwareKey(key))
        }
        numPadDigits.forEachIndexed { index, key ->
            assertEquals(BlockKeypadHardwareKey.Digit(index), mapBlockKeypadHardwareKey(key))
        }
        assertEquals(BlockKeypadHardwareKey.Backspace, mapBlockKeypadHardwareKey(Key.Backspace))
        assertEquals(BlockKeypadHardwareKey.Backspace, mapBlockKeypadHardwareKey(Key.Delete))
        assertEquals(BlockKeypadHardwareKey.Decimal, mapBlockKeypadHardwareKey(Key.Period))
        assertEquals(BlockKeypadHardwareKey.Decimal, mapBlockKeypadHardwareKey(Key.NumPadDot))
        assertEquals(BlockKeypadHardwareKey.Confirm, mapBlockKeypadHardwareKey(Key.Enter))
        assertEquals(BlockKeypadHardwareKey.Confirm, mapBlockKeypadHardwareKey(Key.NumPadEnter))

        // D-pad arrows, center select, Escape, and Back must remain unmapped
        assertNull(mapBlockKeypadHardwareKey(Key.DirectionUp))
        assertNull(mapBlockKeypadHardwareKey(Key.DirectionDown))
        assertNull(mapBlockKeypadHardwareKey(Key.DirectionLeft))
        assertNull(mapBlockKeypadHardwareKey(Key.DirectionRight))
        assertNull(mapBlockKeypadHardwareKey(Key.DirectionCenter))
        assertNull(mapBlockKeypadHardwareKey(Key.Escape))
        assertNull(mapBlockKeypadHardwareKey(Key.Back))

        assertEquals(BlockKeypadAxis.Y, BlockKeypadAxis.X.next())
        assertEquals(BlockKeypadAxis.Z, BlockKeypadAxis.Y.next())
        assertEquals(BlockKeypadAxis.X, BlockKeypadAxis.Z.next())
    }
}
