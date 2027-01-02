package app.linkpoint.core

import app.linkpoint.core.diagnostics.RenderDebugFilter
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class RenderDebugFilterAlwaysRenderTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `always render non-friend avatar and body attachment stay visible under renderFriendsOnly unless explicitly disabled`() {
        val friendsOnly = RenderDebugFilter(renderFriendsOnly = true)

        assertTrue(
            friendsOnly.shouldDrawObject(
                localId = 5L,
                isAvatar = true,
                isSelfAvatar = false,
                isAttachment = false,
                isSelfAttachment = false,
                isMesh = false,
                isSculpt = false,
                isPrim = false,
                isMouselook = false,
                isFriendAvatar = false,
                isAlwaysRenderAvatar = true,
            ),
        )
        assertTrue(
            friendsOnly.shouldDrawObject(
                localId = 6L,
                isAvatar = false,
                isSelfAvatar = false,
                isAttachment = true,
                isSelfAttachment = false,
                isMesh = true,
                isSculpt = false,
                isPrim = false,
                isMouselook = false,
                attachmentPoint = 2,
                isFriendAvatar = false,
                isAlwaysRenderAvatar = true,
            ),
        )
        assertTrue(
            friendsOnly.shouldDrawObjectForReflection(
                localId = 5L,
                isAvatar = true,
                isSelfAvatar = false,
                isAttachment = false,
                isSelfAttachment = false,
                isMesh = false,
                isSculpt = false,
                isPrim = false,
                isFriendAvatar = false,
                isAlwaysRenderAvatar = true,
            ),
        )
        assertTrue(
            friendsOnly.shouldDrawObjectForReflection(
                localId = 6L,
                isAvatar = false,
                isSelfAvatar = false,
                isAttachment = true,
                isSelfAttachment = false,
                isMesh = true,
                isSculpt = false,
                isPrim = false,
                attachmentPoint = 2,
                isFriendAvatar = false,
                isAlwaysRenderAvatar = true,
            ),
        )
        assertFalse(
            friendsOnly.copy(showOtherAvatars = false).shouldDrawObject(
                localId = 5L,
                isAvatar = true,
                isSelfAvatar = false,
                isAttachment = false,
                isSelfAttachment = false,
                isMesh = false,
                isSculpt = false,
                isPrim = false,
                isMouselook = false,
                isFriendAvatar = false,
                isAlwaysRenderAvatar = true,
            ),
        )
        assertFalse(
            friendsOnly.copy(showOtherAttachments = false).shouldDrawObject(
                localId = 6L,
                isAvatar = false,
                isSelfAvatar = false,
                isAttachment = true,
                isSelfAttachment = false,
                isMesh = true,
                isSculpt = false,
                isPrim = false,
                isMouselook = false,
                attachmentPoint = 2,
                isFriendAvatar = false,
                isAlwaysRenderAvatar = true,
            ),
        )
    }
}
