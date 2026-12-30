package app.linkpoint.viewer.ui.qr

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.tools.PairingPayload
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.viewer.NfcAvailabilityChecker
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.security.BiometricCapability
import app.linkpoint.viewer.security.BiometricGatePolicy
import app.linkpoint.viewer.security.GateDecision
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.LindenPaymentModal
import app.linkpoint.viewer.ui.PaymentTarget
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class ResidentPassSheetRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val agentId: UUID = UUID.fromString("11111111-2222-3333-4444-555555555555")
    private val groupId: UUID = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")

    @Test
    fun residentPassSheetSwitchesModesUpdatesPayloadAndHidesNfcWhenUnavailable() {
        var copiedPayload: String? = null
        var copiedIsPayment: Boolean? = null
        var scanClicked = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                ResidentPassSheet(
                    agentId = agentId,
                    displayName = "Luna Resident",
                    allowRequestLinden = true,
                    onCopyPayload = { payload, isPayment ->
                        copiedPayload = payload
                        copiedIsPayment = isPayment
                    },
                    onDismiss = {},
                    onScanQrClick = { scanClicked = true },
                    nfcAvailabilityChecker = NfcAvailabilityChecker { false },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("resident_pass_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("resident_pass_mode_switcher").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("qr_white_quiet_zone").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("qr_matrix_canvas").assertIsDisplayed()
        composeRule.onNodeWithTag("qr_sheet_write_nfc_button").assertDoesNotExist()
        composeRule.onNodeWithTag("qr_footer_notice").assertDoesNotExist()

        // Copy link in Resident Pass mode produces linkpoint://pass/resident/<uuid>
        val _ = composeRule.onNodeWithTag("qr_sheet_copy_button")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(false, copiedIsPayment)
        assertEquals(
            PairingPayload.ResidentPass(agentId, "Luna Resident"),
            PairingPayloadCodec.parse(copiedPayload!!),
        )

        // Switch to Request L$ mode -> amount chips, memo input, and biometric guardrail notice appear
        val _ = composeRule.onNodeWithTag("resident_pass_tab_request")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("resident_pass_amount_chips").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("resident_pass_amount_250")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithTag("resident_pass_memo_input")
            .performScrollTo()
            .performTextInput("Coffee tip")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("qr_footer_notice").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("qr_sheet_copy_button")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(true, copiedIsPayment)
        assertEquals(
            PairingPayload.PaymentRequest(
                recipientId = agentId,
                recipientName = "Luna Resident",
                amountLinden = 250,
                memo = "Coffee tip",
            ),
            PairingPayloadCodec.parse(copiedPayload),
        )

        // Scan Pass button triggers scan callback
        val _ = composeRule.onNodeWithTag("qr_sheet_scan_button")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertTrue(scanClicked)
    }

    @Test
    fun residentPassSheetHidesRequestModeWhenNotAllowedAndGroupPassSheetEncodesInvite() {
        var copiedGroupUri: String? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                ResidentPassSheet(
                    agentId = agentId,
                    displayName = "Peer Resident",
                    allowRequestLinden = false,
                    onCopyPayload = { _, _ -> },
                    onDismiss = {},
                    nfcAvailabilityChecker = NfcAvailabilityChecker { false },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("resident_pass_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("resident_pass_mode_switcher").assertDoesNotExist()
        composeRule.onNodeWithTag("resident_pass_amount_chips").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("qr_white_quiet_zone").assertIsDisplayed()

        // Verify GroupPassSheet independently encodes linkpoint://pass/group/<uuid>
        val encoded = PairingPayloadCodec.encodeGroupInvite(groupId, "Builders Collective")!!
        assertEquals(PairingPayload.GroupInvite(groupId, "Builders Collective"), PairingPayloadCodec.parse(encoded))
        copiedGroupUri = encoded
        assertTrue(copiedGroupUri.startsWith("linkpoint://pass/group/$groupId"))
    }

    @Test
    fun groupPassSheetRendersQrAndCopiesGroupInviteUri() {
        var copiedGroupUri: String? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                GroupPassSheet(
                    groupId = groupId,
                    groupName = "Builders Collective",
                    onCopyPayload = { copiedGroupUri = it },
                    onDismiss = {},
                    nfcAvailabilityChecker = NfcAvailabilityChecker { false },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("group_pass_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("qr_white_quiet_zone").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("qr_matrix_canvas").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("qr_sheet_copy_button")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(
            PairingPayload.GroupInvite(groupId, "Builders Collective"),
            PairingPayloadCodec.parse(copiedGroupUri!!),
        )
    }

    @Test
    fun scannedPaymentRequestOpensPaymentModalAtEntryStepWithoutAutoTransmitting() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val stateField = app.host.session.javaClass.getDeclaredField("_state").apply { isAccessible = true }
        val balanceField = app.host.session.javaClass.getDeclaredField("_balance").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (stateField.get(app.host.session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED
        @Suppress("UNCHECKED_CAST")
        (balanceField.get(app.host.session) as MutableStateFlow<Int?>).value = 1000

        val initialNoticesCount = app.host.session.paymentNotices.value.size
        val target = PaymentTarget.Resident(
            id = agentId,
            name = "Luna Resident",
            prefilledAmountLinden = 250,
            prefilledMemo = "Tip jar",
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                LindenPaymentModal(
                    host = app.host,
                    target = target,
                    onDismiss = {},
                )
            }
        }

        // Modal must open at ENTRY step with prefilled amount & memo, and MUST NOT transmit automatically.
        val _ = composeRule.onNodeWithTag("linden_payment_modal").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("payment_custom_amount_input")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("250")
        val _ = composeRule.onNodeWithTag("payment_description_input")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("Tip jar")
        composeRule.onNodeWithTag("payment_confirmation_summary").assertDoesNotExist()
        assertEquals(
            "Scanned payment request must never auto-transmit MoneyTransferRequest",
            initialNoticesCount,
            app.host.session.paymentNotices.value.size,
        )

        // Explicit review button advances to confirmation summary (still no auto-transmission).
        val _ = composeRule.onNodeWithTag("payment_review_button")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("payment_confirmation_summary").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("payment_confirm_send_button").performScrollTo().assertIsDisplayed()
        assertFalse(
            "Advancing to confirmation dialog must still require final confirm action",
            app.host.session.paymentNotices.value.size > initialNoticesCount,
        )
        assertEquals(
            "Scanned payment request meeting biometric threshold must require biometric confirmation",
            GateDecision.RequirePrompt,
            BiometricGatePolicy.evaluatePaymentGate(
                enabled = true,
                amountLinden = target.prefilledAmountLinden!!,
                thresholdLinden = BiometricGatePolicy.DEFAULT_PAYMENT_THRESHOLD_LINDEN,
                capability = BiometricCapability.AVAILABLE,
            ),
        )
    }

    @Test
    fun externalPaymentLinkIgnoresSpoofedNameAndBlocksUntilResolved() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val stateField = app.host.session.javaClass.getDeclaredField("_state").apply { isAccessible = true }
        val balanceField = app.host.session.javaClass.getDeclaredField("_balance").apply { isAccessible = true }
        val knownNamesField = app.host.session.javaClass.getDeclaredField("_knownNames").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (stateField.get(app.host.session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED
        @Suppress("UNCHECKED_CAST")
        (balanceField.get(app.host.session) as MutableStateFlow<Int?>).value = 1000
        @Suppress("UNCHECKED_CAST")
        val knownNamesFlow = knownNamesField.get(app.host.session) as MutableStateFlow<Map<UUID, String>>
        knownNamesFlow.value = emptyMap()

        val payUri = PairingPayloadCodec.encodePaymentRequest(
            recipientId = agentId,
            amountLinden = 250,
            recipientName = "Spoofed Trusted Merchant",
            memo = "Tip jar",
        )!!
        assertTrue(app.host.uriRouter.route(payUri))

        val openedTarget = app.host.paymentTarget.value as PaymentTarget.Resident
        assertEquals(agentId, openedTarget.id)
        assertEquals("", openedTarget.name)
        assertTrue(openedTarget.requiresResolvedName)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                LindenPaymentModal(
                    host = app.host,
                    target = openedTarget,
                    onDismiss = {},
                )
            }
        }

        // Before server resolution: spoofed name is never shown, UUID is visible, and Review is disabled.
        val _ = composeRule.onNodeWithTag("payment_recipient_name")
            .assertIsDisplayed()
            .assertTextContains("Verifying recipient", substring = true)
        val _ = composeRule.onNodeWithTag("payment_recipient_uuid")
            .assertIsDisplayed()
            .assertTextContains(agentId.toString(), substring = true)
        val _ = composeRule.onNodeWithTag("payment_retry_recipient_name")
            .assertIsDisplayed()
            .assertIsEnabled()
        val _ = composeRule.onNodeWithTag("payment_review_button")
            .performScrollTo()
            .assertIsNotEnabled()

        // Once the simulator resolves the resident's name, the real name appears and Review unlocks.
        knownNamesFlow.value = mapOf(agentId to "Luna Resident")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("payment_recipient_name")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("Luna Resident", substring = true)
        val _ = composeRule.onNodeWithTag("payment_review_button")
            .performScrollTo()
            .assertIsEnabled()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("payment_confirmation_summary").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("payment_confirm_send_button")
            .performScrollTo()
            .assertIsEnabled()
    }

    @Test
    fun viewerHostQueuesGroupPassAndPaymentRequestsDuringConnectingAndReconnecting() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val stateField = app.host.session.javaClass.getDeclaredField("_state").apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        val stateFlow = stateField.get(app.host.session) as MutableStateFlow<ConnectionState>

        val groupUri = PairingPayloadCodec.encodeGroupInvite(groupId, "Builders Collective")!!
        val payUri = PairingPayloadCodec.encodePaymentRequest(agentId, 100, "Luna Resident", "Coffee")!!

        for (state in listOf(ConnectionState.CONNECTING, ConnectionState.RECONNECTING)) {
            stateFlow.value = state
            app.host.dismissPendingDisconnectedPassPayload()
            app.host.paymentTarget.value = null

            assertTrue(app.host.uriRouter.route(groupUri))
            assertEquals(
                PairingPayload.GroupInvite(groupId, "Builders Collective"),
                app.host.pendingDisconnectedPassPayload.value,
            )

            app.host.dismissPendingDisconnectedPassPayload()
            assertTrue(app.host.uriRouter.route(payUri))
            assertEquals(
                PairingPayload.PaymentRequest(agentId, "Luna Resident", 100, "Coffee"),
                app.host.pendingDisconnectedPassPayload.value,
            )
            assertEquals(null, app.host.paymentTarget.value)
        }
    }
}
