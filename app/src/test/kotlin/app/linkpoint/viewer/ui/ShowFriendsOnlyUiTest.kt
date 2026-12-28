package app.linkpoint.viewer.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ShowFriendsOnlyUiTest {
    @Test
    fun ctrlAltShiftFResolvesToToggleShowFriendsOnlyAndRespectsGating() {
        val action = resolveDesktopShortcutAction(
            key = Key.F,
            type = KeyEventType.KeyDown,
            isCtrlPressed = true,
            isShiftPressed = true,
            isAltPressed = true,
            textInputFocused = false,
            hasOpenModal = false,
        )
        assertEquals(DesktopMenuAction.ToggleShowFriendsOnly, action)

        assertNull(
            resolveDesktopShortcutAction(
                key = Key.F,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = true,
                isAltPressed = true,
                textInputFocused = true,
                hasOpenModal = false,
            ),
        )
        assertNull(
            resolveDesktopShortcutAction(
                key = Key.F,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = true,
                isAltPressed = true,
                textInputFocused = false,
                hasOpenModal = true,
            ),
        )
    }

    @Test
    fun bannerQueueSelectsFriendsOnlyWithExpectedPriority() {
        assertEquals(
            TopCenterBannerKind.FRIENDS_ONLY,
            WorldHudBannerQueue.selectHighestPriority(friendsOnlyActive = true),
        )
        assertEquals(
            TopCenterBannerKind.CROWD_DIET,
            WorldHudBannerQueue.selectHighestPriority(
                crowdDietActive = true,
                friendsOnlyActive = true,
            ),
        )
        assertEquals(
            TopCenterBannerKind.FRIENDS_ONLY,
            WorldHudBannerQueue.selectHighestPriority(
                friendsOnlyActive = true,
                renderFallbackVisible = true,
            ),
        )
        assertNull(WorldHudBannerQueue.selectHighestPriority(friendsOnlyActive = false))
    }

    @Test
    fun quickPrefsCatalogIncludesRenderFriendsOnlyToggle() {
        assertNotNull(QuickPrefsCatalog.findByPrefKey("render_friends_only"))
    }
}
