package app.linkpoint.viewer.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PrefsRecentEmojisTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun persistsDeduplicatesAndCapsRecentEmojisAt24AcrossReloads() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val spName = "prefs_recent_emojis_test_${System.nanoTime()}"
        val sp = ctx.getSharedPreferences(spName, Context.MODE_PRIVATE)
        val prefs = Prefs(sp = sp, defaultContext = ctx)

        assertTrue(prefs.loadChatRecentEmojis().isEmpty())

        val input = (1..30).map { "emoji_$it" } + listOf("emoji_1", ":emoji_2:")
        prefs.saveChatRecentEmojis(input)

        val reloaded = Prefs(
            sp = ctx.getSharedPreferences(spName, Context.MODE_PRIVATE),
            defaultContext = ctx,
        ).loadChatRecentEmojis()

        assertEquals(Prefs.MAX_RECENT_EMOJIS, reloaded.size)
        assertEquals("emoji_1", reloaded.first())
        assertEquals("emoji_24", reloaded.last())
    }

    @Test
    fun prefsKeyRegistryIncludesRecentEmojisKey() {
        val spec = PrefsKeyRegistry.resolve(Prefs.KEY_CHAT_RECENT_EMOJIS)
        assertEquals(SettingsCategory.CONTROLS_AUDIO, spec?.category)
        assertEquals(PrefValueType.STRING, spec?.valueType)
    }
}
