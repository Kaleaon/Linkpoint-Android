package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class MultiAvatarPoserAndPhototoolsBridgeComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun poserDrawerSupportsNearbyAvatarSelectionJellyDollNoticeSpatialSteppersAndGroupPresets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.avatarPoser.resetAllAvatars()

        val friendId = UUID.randomUUID()
        val jellyId = UUID.randomUUID()
        val nearby = listOf(
            NearbyAvatar(id = friendId, name = "Avery", x = 128, y = 130, z = 25, distance = 2.0),
            NearbyAvatar(id = jellyId, name = "Nova", x = 131, y = 130, z = 25, distance = 3.0),
        )
        val complexity = mapOf(
            jellyId to AvatarComplexityReport(
                avatarId = jellyId,
                localId = 55L,
                score = 220_000,
                attachmentCount = 12,
                triangleEstimate = 90_000,
                isJellyDoll = true,
            ),
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    PoserDrawer(
                        host = host,
                        onClose = {},
                        nearbyAvatarsOverride = nearby,
                        nearbyComplexityOverride = complexity,
                    )
                }
            }
        }

        // Self is selected initially; nearby picker lists both friends and flags JellyDoll
        val _ = composeRule.onNodeWithTag("poser_avatar_picker").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("poser_target_self").assertIsSelected().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("poser_target_$jellyId").assertTextContains("Simplified", substring = true)

        // Select JellyDolled avatar and verify notice appears
        val _ = composeRule.onNodeWithTag("poser_target_$jellyId").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("poser_target_$jellyId").assertIsSelected()
        val _ = composeRule.onNodeWithTag("poser_target_jellydoll_notice").assertIsDisplayed()

        // Nudge X offset on selected target and verify multi-avatar state updates
        val _ = composeRule.onNodeWithTag("poser_offset_x_inc").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(0.1f, host.multiAvatarPoseState.value.spatialOffsetFor(jellyId).deltaX, 1e-3f)

        // Apply built-in Couple Portrait group preset
        val _ = composeRule.onNodeWithTag("poser_group_preset_couple_portrait").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(host.multiAvatarPoseState.value.stagedAvatarCount >= 2)

        // Reset All clears staged avatars
        val _ = composeRule.onNodeWithTag("poser_reset_all_avatars_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(0, host.multiAvatarPoseState.value.stagedAvatarCount)
    }

    @Test
    fun phototoolsStageAvatarsChipShowsStagedCountAndOpensPoserPreservingFreezeFrame() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.avatarPoser.resetAllAvatars()

        val friendId = UUID.randomUUID()
        var freezeFrameEnabled by mutableStateOf(true)
        var openedPoser = false

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    PhototoolsDrawer(
                        host = host,
                        cameraRig = CameraRig(),
                        freezeFrameEnabled = freezeFrameEnabled,
                        onToggleFreezeFrame = { freezeFrameEnabled = it },
                        onOpenPoser = { openedPoser = true },
                    )
                }
            }
        }

        // Initially no staged avatars — chip displays "Stage Avatars" with >= 48.dp height
        val _ = composeRule.onNodeWithTag("phototools_stage_avatars")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertTextContains("Stage Avatars")

        // Stage two avatars (self + friend) and verify count badge updates
        host.avatarPoser.nudgeAvatarSpatialOffset(deltaX = 0.2f)
        host.avatarPoser.selectTargetAvatar(friendId)
        host.avatarPoser.nudgeAvatarSpatialOffset(deltaX = -0.2f)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("phototools_stage_avatars")
            .assertTextContains("Stage Avatars (2)")
            .performClick()
        composeRule.waitForIdle()

        assertTrue("Tapping Stage Avatars should invoke onOpenPoser", openedPoser)
        assertTrue("Opening Poser from Phototools must preserve Freeze Frame state", freezeFrameEnabled)

        host.avatarPoser.resetAllAvatars()
    }
}
