package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mcp.AutomationScheduleWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import java.util.Locale

class GroupNotificationRulesLocaleTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun formatQuietHoursRangeRespectsActiveLocale() {
        val window = AutomationScheduleWindow(startMinuteOfDay = 22 * 60, endMinuteOfDay = 7 * 60 + 30)
        val usFormatted = formatQuietHoursRange(window, locale = Locale.US)
        val arFormatted = formatQuietHoursRange(window, locale = Locale.forLanguageTag("ar-EG"))
        assertEquals("22:00–07:30", usFormatted)
        assertNotEquals("Expected Arabic locale quiet-hours digits to differ from en-US", usFormatted, arFormatted)
    }
}
