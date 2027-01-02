package app.linkpoint.viewer.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Behavioral Robolectric Compose tests verifying that [WorldActionSheet] reactively disables
 * Touch, Edit, Build, Contents, and Save Info controls under `@touchall=n`, `@touchworld=n`,
 * `@fartouch` with missing position, and `@edit=n`, and re-enables them when restrictions clear.
 */
@RunWith(RobolectricTestRunner::class)
class WorldActionSheetRlvaTouchEditRobolectricTest {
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
        app.host.setRlvaEnabled(false)
        session.scene.clear()
    }

    @Suppress("UNCHECKED_CAST")
    private fun syncRlvaRestrictions(session: ViewerSession) {
        val restrictionsField = ViewerSession::class.java.getDeclaredField("_rlvaRestrictions")
        restrictionsField.isAccessible = true
        val restrictionsFlow = restrictionsField.get(session) as MutableStateFlow<List<RlvaRestriction>>
        restrictionsFlow.value = session.rlva.activeRestrictions()
    }

    @Suppress("UNCHECKED_CAST")
    private fun setAgentPosition(session: ViewerSession, pos: Vec3?) {
        val posField = ViewerSession::class.java.getDeclaredField("_agentPosition")
        posField.isAccessible = true
        (posField.get(session) as MutableStateFlow<Vec3?>).value = pos
    }

    @Suppress("UNCHECKED_CAST")
    private fun configureSessionForObjectPick(
        app: TestFeatureWorldToolsApp,
        selfId: UUID,
        objId: UUID,
        includeSelfAvatar: Boolean = true,
        hitWorldPoint: Vec3 = Vec3(129f, 128f, 25f),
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
            objId to ObjectPropertiesInfo(objectId = objId, name = "Workshop Crate", ownerId = selfId),
        )

        session.scene.clear()
        if (includeSelfAvatar) {
            val avatarPos = Vec3(128f, 128f, 25f)
            setAgentPosition(session, avatarPos)
            session.scene.putForTest(
                SimObject(
                    localId = 100L,
                    fullId = selfId,
                    pcode = PCode.AVATAR,
                    position = avatarPos,
                ),
            )
        } else {
            setAgentPosition(session, null)
        }
        val crate = SimObject(
            localId = 200L,
            fullId = objId,
            ownerId = selfId,
            position = Vec3(129f, 128f, 25f),
        )
        session.scene.putForTest(crate)

        return PickHit(
            obj = crate,
            distance = 1.0f,
            worldPoint = hitWorldPoint,
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = objId,
            screenX = 200f,
            screenY = 400f,
        )
    }

    @Test
    fun worldActionSheetReactivelyDisablesAndReenablesTouchAndEditControls() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val objId = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val controllerId = UUID.fromString("33333333-3333-4333-8333-333333333333")
        val hit = configureSessionForObjectPick(app, selfId, objId)

        app.host.setRlvaEnabled(true)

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

        val blockedState = app.getString(FeatureWorldToolsR.string.world_action_sheet_blocked_by_rlva)
        val editBlockedBannerText = app.getString(FeatureWorldToolsR.string.core_notice_rlva_edit_restricted)

        // Open Build & Inventory and Danger & Moderation accordions and inline Edit panel while unrestricted.
        val _ = composeRule.onNodeWithTag("world_action_touch")
            .performScrollTo()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, ""))
        composeRule.onNodeWithTag("build_rlva_edit_restricted_banner").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_action_accordion_build_inventory").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_action_edit").performScrollTo().assertIsEnabled().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_action_build").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("world_action_take").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("world_action_take_copy").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("world_edit_save_meta").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("world_action_accordion_danger_moderation").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_action_return").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("world_action_delete").performScrollTo().assertIsEnabled()

        // Apply @touchworld=n -> Touch enters RLVa-blocked state immediately while Edit remains enabled.
        composeRule.runOnUiThread {
            val _ = app.host.session.rlva.processCommand(controllerId, "Collar", "@touchworld=n")
            syncRlvaRestrictions(app.host.session)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_action_touch")
            .performScrollTo()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, blockedState))
        val _ = composeRule.onNodeWithTag("world_action_edit").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("world_action_take").performScrollTo().assertIsEnabled()

        // Open inline delete confirmation before @edit=n arrives to verify confirmation buttons also lock reactively.
        val _ = composeRule.onNodeWithTag("world_action_delete").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_delete_move_to_trash").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("world_delete_permanently").performScrollTo().assertIsEnabled()

        // Apply @touchworld=y,touchall=n,edit=n -> banner appears and Edit, Build, Contents, Take, Take Copy, Return, Delete, and Delete Confirm buttons disable.
        composeRule.runOnUiThread {
            val _ = app.host.session.rlva.processCommand(controllerId, "Collar", "@touchworld=y,touchall=n,edit=n")
            syncRlvaRestrictions(app.host.session)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_action_touch")
            .performScrollTo()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, blockedState))
        val _ = composeRule.onNodeWithTag("build_rlva_edit_restricted_banner")
            .performScrollTo()
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Text, listOf(androidx.compose.ui.text.AnnotatedString(editBlockedBannerText))))
        val _ = composeRule.onNodeWithTag("world_action_edit").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("world_action_build").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("world_action_contents").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("world_action_take").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("world_action_take_copy").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("world_action_return").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("world_action_delete").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("world_delete_move_to_trash").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("world_delete_permanently").performScrollTo().assertIsNotEnabled()

        // Exempt object via @edit:<uuid>=add -> banner disappears and Take/Take Copy/Return/Delete re-enable.
        composeRule.runOnUiThread {
            val _ = app.host.session.rlva.processCommand(controllerId, "Collar", "@edit:$objId=add")
            syncRlvaRestrictions(app.host.session)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("build_rlva_edit_restricted_banner").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_action_take").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("world_action_take_copy").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("world_action_return").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("world_action_delete").performScrollTo().assertIsEnabled()

        // Clear all restrictions -> all controls re-enable reactively.
        composeRule.runOnUiThread {
            val _ = app.host.session.rlva.processCommand(controllerId, "Collar", "@clear")
            syncRlvaRestrictions(app.host.session)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_action_touch")
            .performScrollTo()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, ""))
        val _ = composeRule.onNodeWithTag("world_action_edit").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("world_action_build").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("world_action_take").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("world_action_take_copy").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("world_action_return").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("world_action_delete").performScrollTo().assertIsEnabled()
    }

    @Test
    fun worldActionSheetDisablesTouchWhenFartouchActiveWithMissingPosition() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111112")
        val objId = UUID.fromString("22222222-2222-4222-8222-222222222223")
        val controllerId = UUID.fromString("33333333-3333-4333-8333-333333333334")
        val hit = configureSessionForObjectPick(
            app = app,
            selfId = selfId,
            objId = objId,
            includeSelfAvatar = false,
            hitWorldPoint = Vec3.ZERO,
        )

        app.host.setRlvaEnabled(true)
        val _ = app.host.session.rlva.processCommand(controllerId, "Collar", "@fartouch:0=n")
        syncRlvaRestrictions(app.host.session)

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

        val blockedState = app.getString(FeatureWorldToolsR.string.world_action_sheet_blocked_by_rlva)
        val _ = composeRule.onNodeWithTag("world_action_touch")
            .performScrollTo()
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, blockedState))
    }
}
