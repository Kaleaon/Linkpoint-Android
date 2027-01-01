package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Locale

class BuildStudioLocaleTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun parseLinearArrayMetresAcceptsCommaAndDotDecimalsAndRejectsMalformedInputs() {
        for (locale in listOf(Locale.GERMANY, Locale.US)) {
            assertEquals(1.25f, parseLinearArrayMetres("1,25", locale), 0.0001f)
            assertEquals(1.25f, parseLinearArrayMetres("1.25", locale), 0.0001f)
            assertEquals(-2.5f, parseLinearArrayMetres(" -2,5 ", locale), 0.0001f)
            assertTrue(parseLinearArrayMetres("1,2,3", locale).isNaN())
            assertTrue(parseLinearArrayMetres("1.2,3", locale).isNaN())
            assertTrue(parseLinearArrayMetres("NaN", locale).isNaN())
            assertTrue(parseLinearArrayMetres("Infinity", locale).isNaN())
        }
    }

    @Test
    fun formatArrayDecimalUsesActiveLocale() {
        assertEquals("1,50", formatArrayDecimal(1.5f, decimals = 2, locale = Locale.GERMANY))
        assertEquals("1.50", formatArrayDecimal(1.5f, decimals = 2, locale = Locale.US))
        assertEquals("12,5", formatArrayDecimal(12.5f, decimals = 1, locale = Locale.GERMANY))
        assertEquals("12.5", formatArrayDecimal(12.5f, decimals = 1, locale = Locale.US))
    }
}
