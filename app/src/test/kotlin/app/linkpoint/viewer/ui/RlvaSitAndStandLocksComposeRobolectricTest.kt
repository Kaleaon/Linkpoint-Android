package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Behavioral Robolectric Compose UI tests verifying that RLVa `@unsit=n` locks disable
 * `world_action_stand`, `world_action_sit`, `object_dialog_sit`, and `world_radial_slice_sit`
 * with localized locked state descriptions and recompute immediately when `isSeated` or RLVa
 * state changes.
 */
@RunWith(RobolectricTestRunner::class)
class RlvaSitAndStandLocksComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun tearDown() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        session.rlva.clearAll()
        app.host.setRlvaEnabled(false)
        setSeated(session, false)
        session.scene.clear()
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSeated(session: ViewerSession, seated: Boolean) {
        val field = ViewerSession::class.java.getDeclaredField("_isSeated")
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<Boolean>
        flow.value = seated
    }

    @Suppress("UNCHECKED_CAST")
    private fun configureSession(
        app: TestLinkpointApp,
        selfId: UUID,
        targetObj: SimObject,
        seated: Boolean,
        rlvaEnabled: Boolean,
    ) {
        val session = app.host.session
        session.scene.clear()
        session.scene.putForTest(
            SimObject(
                localId = 100L,
                fullId = selfId,
                pcode = PCode.AVATAR,
                position = Vec3(128f, 128f, 25f),
            ),
        )
        session.scene.putForTest(targetObj)

        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED

        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, selfId)

        val propsField = ViewerSession::class.java.getDeclaredField("_objectProperties")
        propsField.isAccessible = true
        val targetFullId = targetObj.fullId
        (propsField.get(session) as MutableStateFlow<Map<UUID, ObjectPropertiesInfo>>).value =
            if (targetFullId != null) {
                mapOf(targetFullId to ObjectPropertiesInfo(objectId = targetFullId, name = "Lounge Chair", ownerId = selfId))
            } else {
                emptyMap()
            }

        session.rlva.clearAll()
        app.host.setRlvaEnabled(rlvaEnabled)
        setSeated(session, seated)
    }

    @Test
    fun worldActionSheetLocksStandAndSitWhenSeatedUnderUnsitRestrictionAndUnlocksWhenStanding() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val chairId = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val controllerId = UUID.fromString("33333333-3333-4333-8333-333333333333")
        val chair = SimObject(
            localId = 201L,
            fullId = chairId,
            position = Vec3(129f, 128f, 25f),
        )
        configureSession(app, selfId, chair, seated = true, rlvaEnabled = true)
        val _ = app.host.session.rlva.processCommand(controllerId, "Collar", "@unsit=n")

        val hit = PickHit(
            obj = chair,
            distance = 1f,
            worldPoint = chair.position,
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = chairId,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldActionSheet(
                    host = app.host,
                    hit = hit,
                    avatarComplexity = null,
                    onFocusCamera = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val lockedState = app.getString(R.string.world_rlva_locked_state)
        val standNode = composeRule.onNodeWithTag("world_action_stand")
        val _ = standNode.performScrollTo().assertIsDisplayed().assertIsNotEnabled()
        assertEquals(
            lockedState,
            standNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )

        val sitNode = composeRule.onNodeWithTag("world_action_sit")
        val _ = sitNode.performScrollTo().assertIsDisplayed().assertIsNotEnabled()
        assertEquals(
            lockedState,
            sitNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )

        // Transitioning isSeated -> false recomputes sitReach and re-enables Sit immediately.
        setSeated(app.host.session, false)
        composeRule.waitForIdle()
        val _ = sitNode.performScrollTo().assertIsEnabled()
        assertNull(
            sitNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )

        // Re-seating and disabling RLVa unlocks both Stand and Sit.
        setSeated(app.host.session, true)
        app.host.setRlvaEnabled(false)
        composeRule.waitForIdle()
        val _ = standNode.performScrollTo().assertIsEnabled()
        assertNull(
            standNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        val _ = sitNode.performScrollTo().assertIsEnabled()
    }

    @Test
    fun objectDetailsDialogRecomputesSitLockWhenSeatedStateChangesUnderUnsitRestriction() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111112")
        val chairId = UUID.fromString("22222222-2222-4222-8222-222222222223")
        val controllerId = UUID.fromString("33333333-3333-4333-8333-333333333334")
        val chair = SimObject(
            localId = 202L,
            fullId = chairId,
            position = Vec3(129f, 128f, 25f),
        )
        configureSession(app, selfId, chair, seated = true, rlvaEnabled = true)
        val _ = app.host.session.rlva.processCommand(controllerId, "Collar", "@unsit=n")

        val hit = PickHit(
            obj = chair,
            distance = 1f,
            worldPoint = chair.position,
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = chairId,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ObjectDetailsDialog(
                    host = app.host,
                    hit = hit,
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val lockedState = app.getString(R.string.world_rlva_locked_state)
        val standNode = composeRule.onNodeWithTag("object_dialog_stand")
        val _ = standNode.assertIsNotEnabled()
        assertEquals(
            lockedState,
            standNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )

        val sitNode = composeRule.onNodeWithTag("object_dialog_sit")
        val _ = sitNode.assertIsNotEnabled()
        assertEquals(
            lockedState,
            sitNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )

        setSeated(app.host.session, false)
        composeRule.waitForIdle()
        val _ = sitNode.assertIsEnabled()
        assertNull(
            sitNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
    }

    @Test
    fun worldRadialPieMenuLocksSitSliceWhenSeatedUnderUnsitRestrictionAndUnlocksWhenStanding() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111113")
        val chairId = UUID.fromString("22222222-2222-4222-8222-222222222224")
        val controllerId = UUID.fromString("33333333-3333-4333-8333-333333333335")
        val chair = SimObject(
            localId = 203L,
            fullId = chairId,
            position = Vec3(129f, 128f, 25f),
        )
        configureSession(app, selfId, chair, seated = true, rlvaEnabled = true)
        val _ = app.host.session.rlva.processCommand(controllerId, "Collar", "@unsit=n")

        val hit = PickHit(
            obj = chair,
            distance = 1f,
            worldPoint = chair.position,
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = chairId,
            screenX = 200f,
            screenY = 400f,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(400.dp, 800.dp)) {
                    WorldRadialPieMenu(
                        host = app.host,
                        hit = hit,
                        onOpenMoreActions = {},
                        onOpenProfile = { _, _ -> },
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val sitSlice = composeRule.onNodeWithTag("world_radial_slice_sit")
        val _ = sitSlice.assertIsNotEnabled()
        assertEquals(
            app.getString(R.string.world_action_stand_blocked_rlva),
            sitSlice.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )

        // Transitioning isSeated -> false recomputes sitReach and re-enables RadialPieAction.SIT.
        setSeated(app.host.session, false)
        composeRule.waitForIdle()
        val _ = sitSlice.assertIsEnabled()
        assertNull(
            sitSlice.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
    }
}
