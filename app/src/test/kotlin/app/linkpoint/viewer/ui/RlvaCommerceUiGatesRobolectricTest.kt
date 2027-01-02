package app.linkpoint.viewer.ui

import androidx.compose.ui.semantics.SemanticsActions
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
import androidx.compose.ui.test.performSemanticsAction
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
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Behavioral Robolectric Compose tests verifying that [WorldActionSheet], [WorldRadialPieMenu],
 * [ObjectDetailsDialog], [AreaSearchPanel], and [LindenPaymentModal] observe
 * [rememberWorldCommerceRlvaUiState] to enforce `@pay=n`, `@buy=n`, and `@interact=n` with
 * TalkBack state descriptions and inline warning banners.
 */
@RunWith(RobolectricTestRunner::class)
class RlvaCommerceUiGatesRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val vendorId = UUID.fromString("22222222-2222-4222-8222-222222222222")
    private val residentId = UUID.fromString("33333333-3333-4333-8333-333333333333")
    private val controllerId = UUID.fromString("44444444-4444-4444-8444-444444444444")

    @After
    fun tearDown() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        session.rlva.clearAll()
        syncRlvaRestrictions(session)
        app.host.setRlvaEnabled(false)
        session.scene.clear()
    }

    @Suppress("UNCHECKED_CAST")
    private fun syncRlvaRestrictions(session: ViewerSession) {
        val field = ViewerSession::class.java.getDeclaredField("_rlvaRestrictions")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<List<RlvaRestriction>>).value = session.rlva.activeRestrictions()
    }

    @Suppress("UNCHECKED_CAST")
    private fun configureConnectedVendorScene(app: TestLinkpointApp): PickHit {
        val session = app.host.session
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED

        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, selfId)

        val balanceField = ViewerSession::class.java.getDeclaredField("_balance")
        balanceField.isAccessible = true
        (balanceField.get(session) as MutableStateFlow<Int?>).value = 500

        val namesField = ViewerSession::class.java.getDeclaredField("_knownNames")
        namesField.isAccessible = true
        (namesField.get(session) as MutableStateFlow<Map<UUID, String>>).value = mapOf(
            residentId to "Alice Resident",
            vendorId to "Market Vendor",
        )

        val propsField = ViewerSession::class.java.getDeclaredField("_objectProperties")
        propsField.isAccessible = true
        (propsField.get(session) as MutableStateFlow<Map<UUID, ObjectPropertiesInfo>>).value = mapOf(
            vendorId to ObjectPropertiesInfo(
                objectId = vendorId,
                name = "Market Vendor",
                ownerId = residentId,
                saleType = 2,
                salePrice = 25,
            ),
        )

        session.scene.clear()
        val avatarPos = Vec3(128f, 128f, 25f)
        session.scene.putForTest(
            SimObject(
                localId = 100L,
                fullId = selfId,
                pcode = PCode.AVATAR,
                position = avatarPos,
            ),
        )
        val vendor = SimObject(
            localId = 200L,
            fullId = vendorId,
            ownerId = residentId,
            position = Vec3(129f, 128f, 25f),
        )
        session.scene.putForTest(vendor)

        return PickHit(
            obj = vendor,
            distance = 1.0f,
            worldPoint = vendor.position,
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = vendorId,
            screenX = 200f,
            screenY = 400f,
        )
    }

    @Test
    fun worldActionSheetDisablesPayAndBuyWithRlvaStateDescriptions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val hit = configureConnectedVendorScene(app)
        val session = app.host.session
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

        val payBlockedMsg = app.getString(FeatureWorldToolsR.string.core_notice_rlva_pay_restricted)
        val buyBlockedMsg = app.getString(FeatureWorldToolsR.string.core_notice_rlva_buy_restricted)
        val interactBlockedMsg = app.getString(R.string.core_notice_rlva_interact_restricted)

        val _ = composeRule.onNodeWithTag("world_action_buy").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("world_action_pay").performScrollTo().assertIsEnabled()

        composeRule.runOnIdle {
            val _ = session.rlva.processCommand(controllerId, "Collar", "@pay=n,buy=n")
            syncRlvaRestrictions(session)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_action_buy")
            .performScrollTo()
            .assertIsNotEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, buyBlockedMsg))
        val _ = composeRule.onNodeWithTag("world_action_pay")
            .performScrollTo()
            .assertIsNotEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, payBlockedMsg))

        composeRule.runOnIdle {
            val _ = session.rlva.processCommand(controllerId, "Collar", "@pay=y,buy=y,interact=n")
            syncRlvaRestrictions(session)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_action_buy")
            .performScrollTo()
            .assertIsNotEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, interactBlockedMsg))
        val _ = composeRule.onNodeWithTag("world_action_pay")
            .performScrollTo()
            .assertIsNotEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, interactBlockedMsg))
    }

    @Test
    fun worldRadialPieMenuResolvesPaySliceDisabledWhenRlvaBlocksPay() {
        val payBlockedMsg = "Paying objects or residents is blocked by RLVa restrictions."
        val slices = resolveRadialPieSlices(
            isAvatar = false,
            hasTargetId = true,
            isSelfAvatar = false,
            hasOwnerProfileId = true,
            canPerformWorldInventoryActions = true,
            isMuted = false,
            touchBlockedByRlva = false,
            sitBlockedByRlva = false,
            payBlockedByRlva = true,
            payRlvaBlockedState = payBlockedMsg,
        )
        val paySlice = slices.first { it.action == RadialPieAction.PAY }
        assertFalse(paySlice.enabled)
        assertEquals(payBlockedMsg, paySlice.stateDescription)

        val allowedSlices = resolveRadialPieSlices(
            isAvatar = false,
            hasTargetId = true,
            isSelfAvatar = false,
            hasOwnerProfileId = true,
            canPerformWorldInventoryActions = true,
            isMuted = false,
            touchBlockedByRlva = false,
            sitBlockedByRlva = false,
            payBlockedByRlva = false,
        )
        assertTrue(allowedSlices.first { it.action == RadialPieAction.PAY }.enabled)
    }

    @Test
    fun objectDetailsDialogDisablesPayAndBuyWithRlvaStateDescriptions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val hit = configureConnectedVendorScene(app)
        val session = app.host.session
        app.host.setRlvaEnabled(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ObjectDetailsDialog(
                    host = app.host,
                    hit = hit,
                    onDismiss = {},
                )
            }
        }

        val payBlockedMsg = app.getString(FeatureWorldToolsR.string.core_notice_rlva_pay_restricted)
        val buyBlockedMsg = app.getString(FeatureWorldToolsR.string.core_notice_rlva_buy_restricted)

        val _ = composeRule.onNodeWithTag("object_dialog_buy").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("object_dialog_pay").performScrollTo().assertIsEnabled()

        composeRule.runOnIdle {
            val _ = session.rlva.processCommand(controllerId, "Collar", "@pay=n,buy=n")
            syncRlvaRestrictions(session)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("object_dialog_buy")
            .performScrollTo()
            .assertIsNotEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, buyBlockedMsg))
        val _ = composeRule.onNodeWithTag("object_dialog_pay")
            .performScrollTo()
            .assertIsNotEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, payBlockedMsg))
    }

    @Test
    fun areaSearchPanelDisablesRowPayBuyAndBulkBuyUnderRlva() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val _ = configureConnectedVendorScene(app)
        val session = app.host.session
        app.host.setRlvaEnabled(true)
        val _ = session.rlva.processCommand(controllerId, "Collar", "@pay=n,buy=n")
        syncRlvaRestrictions(session)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AreaSearchPanel(
                    host = app.host,
                    onFocusTarget = {},
                    onClose = {},
                )
            }
        }

        val payBlockedMsg = app.getString(FeatureWorldToolsR.string.core_notice_rlva_pay_restricted)
        val buyBlockedMsg = app.getString(FeatureWorldToolsR.string.core_notice_rlva_buy_restricted)

        val _ = composeRule.onNodeWithTag("area_search_buy_200")
            .assertIsNotEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, buyBlockedMsg))

        // Open row overflow menu and verify Pay menu item is disabled with RLVa stateDescription.
        val _ = composeRule.onNodeWithTag("area_search_more_200").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("area_search_pay_btn_200")
            .assertIsNotEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, payBlockedMsg))
    }

    @Test
    fun lindenPaymentModalShowsWarningAndDisablesSubmitWhenRlvaActivatesMidFlow() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val _ = configureConnectedVendorScene(app)
        val session = app.host.session
        app.host.setRlvaEnabled(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LindenPaymentModal(
                    host = app.host,
                    target = PaymentTarget.Resident(
                        id = residentId,
                        name = "Alice Resident",
                        prefilledAmountLinden = 50,
                    ),
                    onDismiss = {},
                )
            }
        }

        val payBlockedMsg = app.getString(FeatureWorldToolsR.string.core_notice_rlva_pay_restricted)
        val interactBlockedMsg = app.getString(R.string.core_notice_rlva_interact_restricted)

        composeRule.onNodeWithTag("payment_rlva_blocked_banner").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("payment_review_button").assertIsEnabled()

        // Activate @pay=n while the modal is open on ENTRY step.
        composeRule.runOnIdle {
            val _ = session.rlva.processCommand(controllerId, "Collar", "@pay=n")
            syncRlvaRestrictions(session)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("payment_rlva_blocked_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("payment_review_button")
            .assertIsNotEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, payBlockedMsg))

        // Clear @pay=n, advance to CONFIRM step, then activate @interact=n mid-flow.
        composeRule.runOnIdle {
            val _ = session.rlva.processCommand(controllerId, "Collar", "@pay=y")
            syncRlvaRestrictions(session)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("payment_review_button")
            .assertIsEnabled()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("payment_confirm_send_button").assertIsEnabled()

        composeRule.runOnIdle {
            val _ = session.rlva.processCommand(controllerId, "Collar", "@interact=n")
            syncRlvaRestrictions(session)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("payment_rlva_blocked_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("payment_confirm_send_button")
            .assertIsNotEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, interactBlockedMsg))
    }
}
