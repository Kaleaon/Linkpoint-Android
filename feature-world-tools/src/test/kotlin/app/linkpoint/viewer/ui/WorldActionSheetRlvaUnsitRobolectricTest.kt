package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.feature.worldtools.TestFeatureWorldToolsApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests verifying that [WorldActionSheet], [ObjectDetailsDialog],
 * and [WorldRadialPieMenu] enforce RLVa `@unsit=n` lock states on Stand and seated Sit controls
 * and react immediately to [ViewerSession.isSeated] updates.
 */
@RunWith(RobolectricTestRunner::class)
class WorldActionSheetRlvaUnsitRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun tearDown() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val session = app.host.session
        session.rlva.clearAll()
        syncRlvaRestrictions(session)
        setSeated(session, false)
        app.host.setRlvaEnabled(false)
        session.scene.clear()
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSeated(session: ViewerSession, seated: Boolean) {
        val seatedField = ViewerSession::class.java.getDeclaredField("_isSeated")
        seatedField.isAccessible = true
        val seatedFlow = seatedField.get(session) as MutableStateFlow<Boolean>
        seatedFlow.value = seated
    }

    @Suppress("UNCHECKED_CAST")
    private fun syncRlvaRestrictions(session: ViewerSession) {
        val restrictionsField = ViewerSession::class.java.getDeclaredField("_rlvaRestrictions")
        restrictionsField.isAccessible = true
        val restrictionsFlow = restrictionsField.get(session) as MutableStateFlow<List<RlvaRestriction>>
        restrictionsFlow.value = session.rlva.activeRestrictions()
    }

    @Suppress("UNCHECKED_CAST")
    private fun configureSessionForObjectPick(
        app: TestFeatureWorldToolsApp,
        selfId: UUID,
        chairId: UUID,
    ): PickHit {
        val session = app.host.session
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED

        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, selfId)

        val propsField = ViewerSession::class.java.getDeclaredField("_objectProperties")
        propsField.isAccessible = true
        (propsField.get(session) as MutableStateFlow<Map<UUID, ObjectPropertiesInfo>>).value = mapOf(
            chairId to ObjectPropertiesInfo(objectId = chairId, name = "Lounge Chair", ownerId = selfId),
        )

        val selfAvatar = SimObject(
            localId = 100L,
            fullId = selfId,
            pcode = PCode.AVATAR,
            position = Vec3(128f, 128f, 25f),
        )
        val chair = SimObject(
            localId = 200L,
            fullId = chairId,
            ownerId = selfId,
            position = Vec3(129f, 128f, 25f),
        )
        session.scene.clear()
        session.scene.putForTest(selfAvatar)
        session.scene.putForTest(chair)

        return PickHit(
            obj = chair,
            distance = 1.0f,
            worldPoint = Vec3(129f, 128f, 25f),
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = chairId,
            screenX = 200f,
            screenY = 400f,
        )
    }

    @Test
    fun worldActionSheetDisablesStandAndSitWithLockedStateWhenSeatedUnderUnsitRestriction() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val chairId = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val controllerId = UUID.fromString("33333333-3333-4333-8333-333333333333")
        val hit = configureSessionForObjectPick(app, selfId, chairId)

        app.host.setRlvaEnabled(true)
        val _ = app.host.session.rlva.processCommand(controllerId, "Collar", "@unsit=n")
        syncRlvaRestrictions(app.host.session)
        setSeated(app.host.session, false)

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

        // Standing under @unsit=n keeps Sit enabled.
        val _ = composeRule.onNodeWithTag("world_action_sit")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()

        // Becoming seated immediately disables both Stand and Sit with locked state descriptions.
        setSeated(app.host.session, true)
        composeRule.waitForIdle()

        val lockedMatcher = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Locked by RLVa")
        val _ = composeRule.onNodeWithTag("world_action_stand")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsNotEnabled()
            .assert(lockedMatcher)
        val _ = composeRule.onNodeWithTag("world_action_sit")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsNotEnabled()
            .assert(lockedMatcher)

        // Disabling RLVa restores both Stand and Sit immediately.
        app.host.setRlvaEnabled(false)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_action_stand")
            .performScrollTo()
            .assertIsEnabled()
        val _ = composeRule.onNodeWithTag("world_action_sit")
            .performScrollTo()
            .assertIsEnabled()
    }

    @Test
    fun objectDetailsDialogDisablesStandAndSitWithLockedStateWhenSeatedUnderUnsitRestriction() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val chairId = UUID.fromString("22222222-2222-4222-8222-222222222223")
        val controllerId = UUID.fromString("33333333-3333-4333-8333-333333333334")
        val hit = configureSessionForObjectPick(app, selfId, chairId)

        app.host.setRlvaEnabled(true)
        val _ = app.host.session.rlva.processCommand(controllerId, "Collar", "@unsit=n")
        syncRlvaRestrictions(app.host.session)
        setSeated(app.host.session, false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ObjectDetailsDialog(
                    host = app.host,
                    hit = hit,
                    onDismiss = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("object_dialog_sit")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()

        setSeated(app.host.session, true)
        composeRule.waitForIdle()

        val lockedMatcher = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Locked by RLVa")
        val _ = composeRule.onNodeWithTag("object_dialog_stand")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsNotEnabled()
            .assert(lockedMatcher)
        val _ = composeRule.onNodeWithTag("object_dialog_sit")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsNotEnabled()
            .assert(lockedMatcher)
    }

    @Test
    fun radialPieMenuDisablesSitSliceImmediatelyWhenSeatedUnderUnsitRestriction() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val chairId = UUID.fromString("22222222-2222-4222-8222-222222222224")
        val controllerId = UUID.fromString("33333333-3333-4333-8333-333333333335")
        val hit = configureSessionForObjectPick(app, selfId, chairId)

        app.host.setRlvaEnabled(true)
        val _ = app.host.session.rlva.processCommand(controllerId, "Collar", "@unsit=n")
        syncRlvaRestrictions(app.host.session)
        setSeated(app.host.session, false)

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

        // Standing under @unsit=n keeps radial Sit enabled.
        val _ = composeRule.onNodeWithTag("world_radial_slice_sit")
            .assertIsDisplayed()
            .assertIsEnabled()

        // Transitioning to seated immediately disables the radial Sit slice with Stand blocked state.
        setSeated(app.host.session, true)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_radial_slice_sit")
            .assertIsDisplayed()
            .assertIsNotEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Stand blocked by RLVa"))

        // Disabling RLVa re-enables the radial Sit slice.
        app.host.setRlvaEnabled(false)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_radial_slice_sit")
            .assertIsEnabled()
    }
}
