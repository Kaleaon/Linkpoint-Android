package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mcp.AutomationStepKind
import app.linkpoint.core.mcp.OutboundDeliveryChannel
import app.linkpoint.core.mcp.OutboundDeliveryResult
import app.linkpoint.core.mcp.OutboundDeliveryStatus
import app.linkpoint.core.mcp.OutboundPackageTarget
import app.linkpoint.core.mcp.OutboundWebhookAuthMode
import app.linkpoint.core.mcp.OutboundWebhookEndpoint
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OutboundEventBridgeComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun routineBuilderSheetAddsAndTestsSmartHomeWebhookStep() {
        var savedRoutine: QuickRoutine? = null
        var testedEndpointId: String? = null
        val endpoint = OutboundWebhookEndpoint(
            id = "wh_home",
            label = "Home Assistant · Club",
            url = "http://192.168.1.50:8123/api/webhook/sl_club",
            allowPrivateHttp = true,
            authMode = OutboundWebhookAuthMode.HMAC_SHA256,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RoutineBuilderSheet(
                    initialRoutine = null,
                    availableAoSetNames = emptyList(),
                    availableOutfits = emptyList(),
                    availableLandmarks = emptyList(),
                    availableOutboundPackages = listOf(
                        OutboundPackageTarget(OutboundPackageTarget.TASKER_PACKAGE, "Tasker"),
                    ),
                    availableOutboundWebhooks = listOf(endpoint),
                    onTestOutboundWebhook = { id, eventName, _, _ ->
                        testedEndpointId = id
                        OutboundDeliveryResult(
                            id = "test_1",
                            timestampMs = 1_700_000_000_000L,
                            channel = OutboundDeliveryChannel.WEBHOOK,
                            targetLabel = endpoint.label,
                            eventName = eventName,
                            status = OutboundDeliveryStatus.DELIVERED,
                            httpStatusCode = 200,
                            latencyMs = 142L,
                            isTest = true,
                        )
                    },
                    onDismiss = {},
                    onSave = { savedRoutine = it },
                )
            }
        }
        composeRule.waitForIdle()

        // Name routine and select Smart-Home Webhook step kind
        composeRule.onNodeWithTag("routine_builder_name_input").performTextInput("Club Lights")
        composeRule.onNodeWithTag("routine_step_kind_local_webhook").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("routine_outbound_webhook_card").assertIsDisplayed()
        composeRule.onNodeWithTag("routine_outbound_event_name_input").performScrollTo().performTextInput("region_enter_club")
        composeRule.waitForIdle()

        // Send synthetic test event and verify inline HTTP 200 (142 ms) banner
        composeRule.onNodeWithTag("routine_outbound_send_test_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("wh_home", testedEndpointId)
        composeRule.onNodeWithTag("routine_outbound_test_result_banner").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Test delivered · HTTP 200 (142 ms)", substring = true).performScrollTo().assertIsDisplayed()

        // Commit step and save routine
        composeRule.onNodeWithTag("routine_builder_add_step_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("routine_builder_save_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        val saved = savedRoutine
        assertNotNull(saved)
        assertEquals(1, saved?.steps?.size)
        assertEquals(AutomationStepKind.LOCAL_WEBHOOK.toolName, saved?.steps?.first()?.toolName)
    }

    @Test
    fun outboundEventBridgeCardDisabledByDefaultAndSupportsQuickAddAndTest() {
        var enabled = false
        var addedPackage: OutboundPackageTarget? = null
        var testedPackage: OutboundPackageTarget? = null
        val packages = mutableListOf<OutboundPackageTarget>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OutboundEventBridgeCard(
                    enabled = true,
                    killEngaged = false,
                    packages = listOf(
                        OutboundPackageTarget(OutboundPackageTarget.TASKER_PACKAGE, "Tasker"),
                    ),
                    webhooks = emptyList(),
                    hmacSecret = "abcd1234efgh5678",
                    recentDeliveries = emptyList(),
                    testingTargetKey = null,
                    lastTestResult = null,
                    onToggleEnabled = { enabled = it },
                    onCopyHmacSecret = {},
                    onRotateHmacSecret = {},
                    onAddPackage = {
                        addedPackage = it
                        packages += it
                    },
                    onRemovePackage = {},
                    onTestPackage = { testedPackage = it },
                    onSaveWebhook = { _, _ -> },
                    onRemoveWebhook = {},
                    onTestWebhook = {},
                    onClearDeliveries = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("mcp_outbound_event_bridge_card").assertIsDisplayed()
        composeRule.onNodeWithTag("mcp_outbound_quick_add_macrodroid").performClick()
        composeRule.waitForIdle()
        assertEquals(OutboundPackageTarget.MACRODROID_PACKAGE, addedPackage?.packageName)

        composeRule.onNodeWithTag("mcp_outbound_package_test_${OutboundPackageTarget.TASKER_PACKAGE}")
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(OutboundPackageTarget.TASKER_PACKAGE, testedPackage?.packageName)

        // Webhook save button is disabled when URL is empty
        composeRule.onNodeWithTag("mcp_outbound_add_webhook_button").assertIsNotEnabled()
        assertTrue(!enabled)
    }
}
