package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.CompanionSessionManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
class CompanionAltLimitMessageTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun localizedContext(locale: Locale): Context {
        val context = ApplicationProvider.getApplicationContext<Application>()
        return context.createConfigurationContext(
            Configuration(context.resources.configuration).apply { setLocale(locale) },
        )
    }

    @Test
    fun defaultLimitUsesManagerCapAndEnglishSingularAndPlural() {
        val context = localizedContext(Locale.ENGLISH)
        val cap = CompanionSessionManager.MAX_COMPANION_SESSIONS
        assertEquals(companionAltLimitMessage(context, cap), companionAltLimitMessage(context))
        assertEquals("Up to 1 companion alt can be monitored at once.", companionAltLimitMessage(context, 1))
        assertEquals("Up to 2 companion alts can be monitored at once.", companionAltLimitMessage(context, 2))
        assertEquals("Up to 7 companion alts can be monitored at once.", companionAltLimitMessage(context, 7))
    }

    @Test
    fun allTierOneLocalesRenderChangingCapsWithoutEnglishFallback() {
        val enContext = localizedContext(Locale.ENGLISH)
        for (tag in listOf("ar", "de", "es", "fr", "it", "ja", "ko", "pt-BR", "ru", "zh-CN")) {
            val context = localizedContext(Locale.forLanguageTag(tag))
            for (limit in listOf(1, 2, 7)) {
                val message = companionAltLimitMessage(context, limit)
                assertTrue("No message for $tag", message.isNotBlank())
                assertFalse("Raw format token for $tag", message.contains("%1"))
                assertTrue("Missing dynamic cap in $tag: $message", message.any { Character.getNumericValue(it) == limit })
                assertNotEquals(companionAltLimitMessage(enContext, limit), message)
            }
        }
    }
}
