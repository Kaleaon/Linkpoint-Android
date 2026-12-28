package app.linkpoint.viewer.data

import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.AvatarGroupTitleMode
import app.linkpoint.core.scene.AvatarNameplateMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AvatarNameplatePrefsTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun freshPrefs(name: String): Prefs {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val sp = ctx.getSharedPreferences(name, Context.MODE_PRIVATE)
        sp.edit(commit = true) { clear() }
        return Prefs(sp)
    }

    @Test
    fun migratesLegacyShowAvatarNameplatesBooleanWhenModeUnset() {
        val prefs = freshPrefs("nameplate_migration_test")
        prefs.sp.edit(commit = true) {
            putBoolean(AvatarNameplatePrefKeys.LEGACY_SHOW_AVATAR_NAMEPLATES, false)
            remove(AvatarNameplatePrefKeys.AVATAR_NAMEPLATE_MODE)
        }
        assertEquals(AvatarNameplateMode.OFF, prefs.avatarNameplateMode)
        assertFalse(prefs.showAvatarNameplates)

        prefs.sp.edit(commit = true) {
            putBoolean(AvatarNameplatePrefKeys.LEGACY_SHOW_AVATAR_NAMEPLATES, true)
            remove(AvatarNameplatePrefKeys.AVATAR_NAMEPLATE_MODE)
        }
        assertEquals(AvatarNameplateMode.ON, prefs.avatarNameplateMode)
        assertTrue(prefs.showAvatarNameplates)
    }

    @Test
    fun persistsModesBriefDurationAndTogglesAndKeepsLegacyFlagSynced() {
        val prefs = freshPrefs("nameplate_persist_test")
        prefs.avatarNameplateMode = AvatarNameplateMode.BRIEFLY
        assertEquals(AvatarNameplateMode.BRIEFLY, prefs.avatarNameplateMode)
        assertTrue(prefs.showAvatarNameplates)

        prefs.avatarNameplateMode = AvatarNameplateMode.OFF
        assertEquals(AvatarNameplateMode.OFF, prefs.avatarNameplateMode)
        assertFalse(prefs.showAvatarNameplates)

        prefs.avatarNameplateBriefSeconds = 14
        assertEquals(15, prefs.avatarNameplateBriefSeconds)
        prefs.avatarNameplateBriefSeconds = 30
        assertEquals(30, prefs.avatarNameplateBriefSeconds)

        prefs.avatarGroupTitleMode = AvatarGroupTitleMode.OWN_ONLY
        assertEquals(AvatarGroupTitleMode.OWN_ONLY, prefs.avatarGroupTitleMode)

        prefs.showOwnNameplate = true
        assertTrue(prefs.showOwnNameplate)
        prefs.highlightFriendsNameplates = false
        assertFalse(prefs.highlightFriendsNameplates)
        prefs.colorizeContactSetNameplates = false
        assertFalse(prefs.colorizeContactSetNameplates)
    }
}
