package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.AttachmentPickResolver
import app.linkpoint.core.scene.BeaconClassifier
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class AttachmentPickMenuRoutingRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private companion object {
        const val SELF_LOCAL_ID = 100L
        const val OTHER_AVATAR_LOCAL_ID = 200L
        const val UNSCRIPTED_ATTACH_LOCAL_ID = 201L
        const val SCRIPTED_ATTACH_LOCAL_ID = 202L

        val SELF_ID: UUID = UUID.fromString("00000000-0000-4000-8000-000000000901")
        val OTHER_AVATAR_ID: UUID = UUID.fromString("00000000-0000-4000-8000-000000000902")
        val UNSCRIPTED_ATTACH_ID: UUID = UUID.fromString("00000000-0000-4000-8000-000000000903")
        val SCRIPTED_ATTACH_ID: UUID = UUID.fromString("00000000-0000-4000-8000-000000000904")
    }

    private fun seedScene(host: app.linkpoint.viewer.ViewerHost): Triple<SimObject, SimObject, SimObject> {
        val scene = host.session.scene
        scene.clear()
        val otherAvatar = SimObject(
            localId = OTHER_AVATAR_LOCAL_ID,
            fullId = OTHER_AVATAR_ID,
            pcode = PCode.AVATAR,
            position = Vec3(128f, 128f, 25f),
        )
        val unscriptedAttach = SimObject(
            localId = UNSCRIPTED_ATTACH_LOCAL_ID,
            fullId = UNSCRIPTED_ATTACH_ID,
            pcode = PCode.PRIM,
            parentId = OTHER_AVATAR_LOCAL_ID,
            attachmentPoint = 1,
        )
        val scriptedAttach = SimObject(
            localId = SCRIPTED_ATTACH_LOCAL_ID,
            fullId = SCRIPTED_ATTACH_ID,
            pcode = PCode.PRIM,
            parentId = OTHER_AVATAR_LOCAL_ID,
            attachmentPoint = 1,
            updateFlags = BeaconClassifier.FLAG_HANDLE_TOUCH,
        )
        scene.putForTest(otherAvatar)
        scene.putForTest(unscriptedAttach)
        scene.putForTest(scriptedAttach)
        return Triple(otherAvatar, unscriptedAttach, scriptedAttach)
    }

    private fun rawAttachmentHit(obj: SimObject): PickHit = PickHit(
        obj = obj,
        distance = 3.5f,
        worldPoint = Vec3(128f, 128f, 26f),
        localPoint = Vec3.ZERO,
        faceIndex = 0,
        uv = Vec3(0.5f, 0.5f, 0f),
        isAvatar = false,
        fullId = obj.fullId,
        screenX = 200f,
        screenY = 400f,
    )

    @Test
    fun actionSheetShowsResidentActionsAndInspectPickedAttachmentForPromotedHit() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val (_, unscriptedAttach, _) = seedScene(host)
        val promotedHit = AttachmentPickResolver.resolvePickHit(
            hit = rawAttachmentHit(unscriptedAttach),
            scene = host.session.scene,
            selfAvatarLocalId = SELF_LOCAL_ID,
            selfAvatarId = SELF_ID,
        )
        assertTrue(promotedHit.isAvatar)

        var selectedNextHit: PickHit? = null
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldActionSheet(
                    host = host,
                    hit = promotedHit,
                    avatarComplexity = null,
                    onFocusCamera = {},
                    onSelectPick = { selectedNextHit = it },
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag("world_action_profile").assertIsDisplayed()
        composeRule.onNodeWithTag("world_action_im").assertIsDisplayed()
        composeRule.onNodeWithTag("world_action_offer_tp").assertIsDisplayed()
        composeRule.onNodeWithTag("world_action_add_friend").assertIsDisplayed()
        composeRule.onNodeWithTag("world_action_inspect_attachments").assertIsDisplayed()
        composeRule.onNodeWithTag("world_action_inspect_picked_attachment").assertIsDisplayed().performClick()

        val nextHit = selectedNextHit
        assertNotNull(nextHit)
        assertFalse(nextHit!!.isAvatar)
        assertEquals(UNSCRIPTED_ATTACH_LOCAL_ID, nextHit.obj.localId)
    }

    @Test
    fun actionSheetShowsObjectActionsAndResidentSwitchForInteractiveAttachmentHit() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val (_, _, scriptedAttach) = seedScene(host)
        val interactiveHit = AttachmentPickResolver.resolvePickHit(
            hit = rawAttachmentHit(scriptedAttach),
            scene = host.session.scene,
            selfAvatarLocalId = SELF_LOCAL_ID,
            selfAvatarId = SELF_ID,
        )
        assertFalse(interactiveHit.isAvatar)

        var selectedNextHit: PickHit? = null
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldActionSheet(
                    host = host,
                    hit = interactiveHit,
                    avatarComplexity = null,
                    onFocusCamera = {},
                    onSelectPick = { selectedNextHit = it },
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag("world_action_touch").assertIsDisplayed()
        composeRule.onNodeWithTag("world_action_resident_actions").assertIsDisplayed().performClick()

        val nextHit = selectedNextHit
        assertNotNull(nextHit)
        assertTrue(nextHit!!.isAvatar)
        assertEquals(OTHER_AVATAR_LOCAL_ID, nextHit.obj.localId)
        assertEquals(SCRIPTED_ATTACH_LOCAL_ID, nextHit.sourceAttachmentHit?.obj?.localId)
    }

    @Test
    fun radialPieMenuRoutesPromotedHitToResidentAndExposesAttachmentInspection() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val (_, unscriptedAttach, _) = seedScene(host)
        val promotedHit = AttachmentPickResolver.resolvePickHit(
            hit = rawAttachmentHit(unscriptedAttach),
            scene = host.session.scene,
            selfAvatarLocalId = SELF_LOCAL_ID,
            selfAvatarId = SELF_ID,
        )

        var inspectedAttachmentHit: PickHit? = null
        var inspectedResidentId: UUID? = null
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldRadialPieMenu(
                    host = host,
                    hit = promotedHit,
                    onOpenMoreActions = {},
                    onOpenProfile = { _, _ -> },
                    onInspectAttachments = { avatarId, _, _ -> inspectedResidentId = avatarId },
                    onInspectPickedAttachment = { inspectedAttachmentHit = it },
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag("world_radial_slice_inspect").assertIsEnabled().performClick()
        assertEquals(OTHER_AVATAR_ID, inspectedResidentId)

        composeRule.onNodeWithTag("world_radial_inspect_picked_attachment").assertIsDisplayed().performClick()
        val inspected = inspectedAttachmentHit
        assertNotNull(inspected)
        assertFalse(inspected!!.isAvatar)
        assertEquals(UNSCRIPTED_ATTACH_LOCAL_ID, inspected.obj.localId)
    }

    @Test
    fun radialPieMenuKeepsTouchEnabledAndExposesResidentSwitchForInteractiveAttachment() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val (_, _, scriptedAttach) = seedScene(host)
        val interactiveHit = AttachmentPickResolver.resolvePickHit(
            hit = rawAttachmentHit(scriptedAttach),
            scene = host.session.scene,
            selfAvatarLocalId = SELF_LOCAL_ID,
            selfAvatarId = SELF_ID,
        )

        var switchedHit: PickHit? = null
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldRadialPieMenu(
                    host = host,
                    hit = interactiveHit,
                    onOpenMoreActions = {},
                    onOpenProfile = { _, _ -> },
                    onSelectPick = { switchedHit = it },
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag("world_radial_slice_touch").assertIsEnabled()
        composeRule.onNodeWithTag("world_radial_resident_actions").assertIsDisplayed().performClick()

        val switched = switchedHit
        assertNotNull(switched)
        assertTrue(switched!!.isAvatar)
        assertEquals(OTHER_AVATAR_LOCAL_ID, switched.obj.localId)
    }
}
