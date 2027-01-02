package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.MiniMapMarkColor
import app.linkpoint.viewer.data.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class AvatarMarkColorsUndoTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun restoreAvatarMarkColorsMergesRestoredMarksUnderneathConcurrentEdits() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("avatar_mark_undo_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp))
        try {
            val alice = UUID.fromString("11111111-1111-4111-8111-111111111111")
            val bob = UUID.fromString("22222222-2222-4222-8222-222222222222")
            val carol = UUID.fromString("33333333-3333-4333-8333-333333333333")

            host.setAvatarMarkColor(alice, MiniMapMarkColor.RED)
            host.setAvatarMarkColor(bob, MiniMapMarkColor.BLUE)

            val snapshot = host.avatarMarkColors.value
            host.clearAllAvatarMarkColors()
            assertTrue(host.avatarMarkColors.value.isEmpty())

            // Concurrent edits while Undo snackbar is visible:
            // Carol is newly marked, and Bob is re-marked to GREEN.
            host.setAvatarMarkColor(carol, MiniMapMarkColor.YELLOW)
            host.setAvatarMarkColor(bob, MiniMapMarkColor.GREEN)

            host.restoreAvatarMarkColors(snapshot)

            assertEquals(MiniMapMarkColor.RED, host.avatarMarkColors.value[alice])
            assertEquals(MiniMapMarkColor.GREEN, host.avatarMarkColors.value[bob])
            assertEquals(MiniMapMarkColor.YELLOW, host.avatarMarkColors.value[carol])
            assertEquals(3, host.avatarMarkColors.value.size)
        } finally {
            host.close()
        }
    }
}
