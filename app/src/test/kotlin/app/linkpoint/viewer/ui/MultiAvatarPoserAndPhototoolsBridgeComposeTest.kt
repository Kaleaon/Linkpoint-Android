package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarSpatialOffset
import app.linkpoint.core.scene.BoneRotationDeg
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

        // Expand Spatial Alignment, nudge X offset on selected target, and verify multi-avatar state + active badge
        val _ = composeRule.onNodeWithTag("poser_accordion_spatial_alignment").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("poser_offset_x_inc").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(0.1f, host.multiAvatarPoseState.value.spatialOffsetFor(jellyId).deltaX, 1e-3f)
        val _ = composeRule.onNodeWithTag("poser_accordion_spatial_alignment").performScrollTo()
        val _ = composeRule.onNodeWithTag("poser_accordion_active_spatial_alignment", useUnmergedTree = true).assertIsDisplayed()

        // Expand Group Presets, apply built-in Couple Portrait group preset, and verify active badge
        val _ = composeRule.onNodeWithTag("poser_accordion_group_presets").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("poser_group_preset_couple_portrait").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(host.multiAvatarPoseState.value.stagedAvatarCount >= 2)
        val _ = composeRule.onNodeWithTag("poser_accordion_group_presets").performScrollTo()
        val _ = composeRule.onNodeWithTag("poser_accordion_active_group_presets", useUnmergedTree = true).assertIsDisplayed()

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

    @Test
    fun poserDrawerCollapsesSecondaryAccordionsSurfacesOverrideBadgesAndRetainsExpandedState() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.avatarPoser.resetAllAvatars()

        val restorationTester = StateRestorationTester(composeRule)
        restorationTester.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    PoserDrawer(
                        host = host,
                        onClose = {},
                    )
                }
            }
        }

        // Primary posing controls are immediately visible on open
        val _ = composeRule.onNodeWithTag("poser_enable_switch").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("poser_mirror_switch").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("poser_preset_relaxed").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("poser_pitch_slider").performScrollTo().assertIsDisplayed()

        // All four secondary accordions start collapsed with >= 48.dp touch targets and no active badges
        val accordionTags = listOf(
            "poser_accordion_publish_capture" to "poser_accordion_active_publish_capture",
            "poser_accordion_timeline" to "poser_accordion_active_timeline",
            "poser_accordion_spatial_alignment" to "poser_accordion_active_spatial_alignment",
            "poser_accordion_group_presets" to "poser_accordion_active_group_presets",
        )
        accordionTags.forEach { (accordionTag, badgeTag) ->
            val _ = composeRule.onNodeWithTag(accordionTag)
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            composeRule.onNodeWithTag(badgeTag, useUnmergedTree = true).assertDoesNotExist()
        }
        composeRule.onNodeWithTag("poser_capture_pose_button").assertDoesNotExist()
        composeRule.onNodeWithTag("poser_timeline_section").assertDoesNotExist()
        composeRule.onNodeWithTag("poser_spatial_alignment_section").assertDoesNotExist()
        composeRule.onNodeWithTag("poser_group_presets_section").assertDoesNotExist()

        // Mutate state behind all four secondary sections while they stay collapsed
        val friendId = UUID.randomUUID()
        composeRule.runOnIdle {
            host.avatarPoser.setAvatarPoseBone("mHead", BoneRotationDeg(pitchDeg = 20f, yawDeg = 0f, rollDeg = 0f))
            host.avatarPoser.commitAvatarPoseEdit()
            val _ = host.avatarPoser.addTimelineKeyframe(0f)
            host.avatarPoser.setAvatarPoseBone("mHead", BoneRotationDeg(pitchDeg = 35f, yawDeg = 0f, rollDeg = 0f))
            host.avatarPoser.commitAvatarPoseEdit()
            val _ = host.avatarPoser.addTimelineKeyframe(1.0f)
            host.avatarPoser.setAvatarSpatialOffset(AvatarSpatialOffset(deltaX = 0.25f))
            host.avatarPoser.selectTargetAvatar(friendId)
            host.avatarPoser.setAvatarSpatialOffset(AvatarSpatialOffset(deltaX = -0.25f))
            host.avatarPoser.selectTargetAvatar(null)
        }
        composeRule.waitForIdle()

        // Every collapsed accordion surfaces its active-override badge
        accordionTags.forEach { (accordionTag, badgeTag) ->
            val _ = composeRule.onNodeWithTag(accordionTag).performScrollTo()
            val _ = composeRule.onNodeWithTag(badgeTag, useUnmergedTree = true).assertIsDisplayed()
        }

        // Expand Timeline and verify rememberSaveable preserves expanded state across restoration
        val _ = composeRule.onNodeWithTag("poser_accordion_timeline").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("poser_timeline_section").performScrollTo().assertIsDisplayed()

        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("poser_timeline_section").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("poser_spatial_alignment_section").assertDoesNotExist()

        host.avatarPoser.resetAllAvatars()
    }
}
