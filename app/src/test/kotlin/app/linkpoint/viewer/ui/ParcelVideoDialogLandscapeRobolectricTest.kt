package app.linkpoint.viewer.ui

import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
class ParcelVideoDialogLandscapeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun assertParcelVideoFitsLandscapeViewport(
        qualifiers: String,
        initialErrorMessage: String? = null,
    ) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var dismissed = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ParcelVideoPlayerDialog(
                    host = app.host,
                    url = "https://media.example.invalid/parcel.mp4",
                    volume = 0.5f,
                    onDismiss = { dismissed = true },
                    initialErrorMessage = initialErrorMessage,
                )
            }
        }
        composeRule.waitForIdle()

        val dialogNode = composeRule.onNodeWithTag("parcel_video_dialog")
        val containerNode = composeRule.onNodeWithTag("parcel_video_player_container")
        val playerNode = composeRule.onNodeWithTag("parcel_video_player_view")
        val castButtonNode = composeRule.onNodeWithTag("parcel_video_cast_button")
        val closeButtonNode = composeRule.onNodeWithText(app.getString(R.string.world_sound_close_player))

        val _ = dialogNode.assertIsDisplayed()
        val _ = playerNode.assertIsDisplayed()
        val _ = castButtonNode.assertIsDisplayed()
        val _ = closeButtonNode.assertIsDisplayed()
        if (initialErrorMessage != null) {
            val _ = composeRule.onNodeWithText(initialErrorMessage).assertIsDisplayed()
        }

        val dialogBounds = dialogNode.getUnclippedBoundsInRoot()
        val containerBounds = containerNode.getUnclippedBoundsInRoot()
        val playerBounds = playerNode.getUnclippedBoundsInRoot()
        val castBounds = castButtonNode.getUnclippedBoundsInRoot()

        assertTrue("Player width must be positive ($qualifiers): $playerBounds", playerBounds.width > 0.dp)
        assertTrue("Player height must be positive ($qualifiers): $playerBounds", playerBounds.height > 0.dp)
        assertTrue(
            "Player must stay inside dialog horizontal bounds ($qualifiers): dialog=$dialogBounds player=$playerBounds",
            playerBounds.left >= dialogBounds.left - 1.dp && playerBounds.right <= dialogBounds.right + 1.dp,
        )
        assertTrue(
            "Player bottom must not clip past dialog or overlap footer controls ($qualifiers): " +
                "dialog=$dialogBounds player=$playerBounds cast=$castBounds",
            playerBounds.bottom <= dialogBounds.bottom + 1.dp && playerBounds.bottom <= castBounds.top + 1.dp,
        )

        val actualRatio = playerBounds.width.value / playerBounds.height.value
        val expectedRatio = 16f / 9f
        assertTrue(
            "Player must preserve 16:9 aspect ratio ($qualifiers): actual=$actualRatio expected=$expectedRatio",
            abs(actualRatio - expectedRatio) < 0.12f,
        )

        val leftInset = (playerBounds.left - containerBounds.left).value
        val rightInset = (containerBounds.right - playerBounds.right).value
        assertTrue(
            "Player must stay horizontally centered inside bounded container ($qualifiers): " +
                "leftInset=$leftInset rightInset=$rightInset",
            abs(leftInset - rightInset) <= 2f,
        )

        val _ = closeButtonNode.performClick()
        composeRule.waitForIdle()
        assertTrue("Close button must dismiss ParcelVideoPlayerDialog ($qualifiers)", dismissed)
    }

    @Test
    fun parcelVideoFitsLandscape800x360WithoutClippingControls() {
        assertParcelVideoFitsLandscapeViewport(qualifiers = "w800dp-h360dp-land")
    }

    @Test
    fun parcelVideoFitsLandscape844x390WithoutClippingControls() {
        assertParcelVideoFitsLandscapeViewport(qualifiers = "w844dp-h390dp-land")
    }

    @Test
    fun parcelVideoFitsLandscape800x360WithErrorBannerVisible() {
        assertParcelVideoFitsLandscapeViewport(
            qualifiers = "w800dp-h360dp-land",
            initialErrorMessage = "Stream unavailable (HTTP 503)",
        )
    }

    @OptIn(UnstableApi::class)
    @Test
    fun parcelVideoPlayerDialogInflatesTextureBackedPlayerViewAndClearsPlayerOnRelease() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var showDialog by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (showDialog) {
                    ParcelVideoPlayerDialog(
                        host = app.host,
                        url = "https://media.example.invalid/parcel.mp4",
                        volume = 0.5f,
                        onDismiss = { showDialog = false },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val playerViews = findPlayerViewsInWindows()
        assertEquals("Expected exactly one PlayerView in ParcelVideoPlayerDialog", 1, playerViews.size)
        val playerView = playerViews.single()
        val videoSurface = playerView.videoSurfaceView
        assertTrue(
            "Expected ParcelVideoPlayerDialog PlayerView to use TextureView, got ${videoSurface?.javaClass?.name}",
            videoSurface is TextureView,
        )
        assertFalse(
            "ParcelVideoPlayerDialog PlayerView must not use SurfaceView",
            videoSurface is SurfaceView,
        )
        assertTrue("ParcelVideoPlayerDialog must keep PlayerView controls enabled", playerView.useController)
        assertNotNull("Expected PlayerView to bind ExoPlayer while mounted", playerView.player)

        showDialog = false
        composeRule.waitForIdle()
        assertNull("Expected AndroidView onRelease to clear PlayerView.player", playerView.player)
    }

    private fun findPlayerViewsInWindows(): List<PlayerView> {
        val result = mutableListOf<PlayerView>()
        fun collect(view: View) {
            if (view is PlayerView) {
                result += view
            }
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) {
                    collect(view.getChildAt(i))
                }
            }
        }
        WindowInspector.getGlobalWindowViews().forEach(::collect)
        return result
    }
}
