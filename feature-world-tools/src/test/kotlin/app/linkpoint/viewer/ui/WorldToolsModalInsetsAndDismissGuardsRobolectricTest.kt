package app.linkpoint.viewer.ui

import android.app.Application
import android.view.KeyEvent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.net.InetSocketAddress
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Robolectric Compose tests verifying safe-area/IME inset wiring and dismiss-guard behavior for
 * [SharedEepAdminSection] / [EepEditorDialog] and [SimulatorAlertModalDialog].
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorldToolsModalInsetsAndDismissGuardsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else FeatureWorldToolsR.string.world_eep_editor_eep_environment_studio
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun configureConnectedSession(
        session: ViewerSession,
        caps: Map<String, String>,
        fakeHttp: Http? = null,
    ): () -> Unit {
        val stateField = ViewerSession::class.java.getDeclaredField("_state").apply { isAccessible = true }
        val capsField = ViewerSession::class.java.getDeclaredField("_capabilities").apply { isAccessible = true }
        val invField = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }
        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking").apply { isAccessible = true }
        val sessionIdField = ViewerSession::class.java.getDeclaredField("sessionIdBacking").apply { isAccessible = true }
        val circuitField = ViewerSession::class.java.getDeclaredField("circuit").apply { isAccessible = true }
        val httpField = ViewerSession::class.java.getDeclaredField("http").apply { isAccessible = true }

        val stateFlow = stateField.get(session) as MutableStateFlow<ConnectionState>
        val capsFlow = capsField.get(session) as MutableStateFlow<Map<String, String>>
        val invFlow = invField.get(session) as MutableStateFlow<InventoryState>

        val prevState = stateFlow.value
        val prevCaps = capsFlow.value
        val prevInv = invFlow.value
        val prevAgent = agentField.get(session)
        val prevSessionId = sessionIdField.get(session)
        val prevCircuit = circuitField.get(session)
        val prevHttp = httpField.get(session)

        val circuitScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
        val settingsFolderId = UUID.fromString("00000000-0000-4000-8000-000000000056")
        agentField.set(session, UUID.fromString("11111111-1111-4111-8111-111111111111"))
        sessionIdField.set(session, UUID.randomUUID())
        circuitField.set(
            session,
            Circuit(
                scope = circuitScope,
                remote = InetSocketAddress("127.0.0.1", 9),
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            ),
        )
        invFlow.value = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                settingsFolderId to InventoryFolder(settingsFolderId, rootId, "Settings", 56, 1),
            ),
            loaded = setOf(rootId, settingsFolderId),
        )
        stateFlow.value = ConnectionState.CONNECTED
        capsFlow.value = caps
        if (fakeHttp != null) {
            httpField.set(session, fakeHttp)
        }

        return {
            httpField.set(session, prevHttp)
            circuitField.set(session, prevCircuit)
            agentField.set(session, prevAgent)
            sessionIdField.set(session, prevSessionId)
            invFlow.value = prevInv
            capsFlow.value = prevCaps
            stateFlow.value = prevState
            circuitScope.cancel()
        }
    }

    @Test
    fun sharedEepAdminModalGuardsUnsavedEditsAndActiveSave() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        val capUrl = "https://cap.test/new-file-agent-inventory"
        val uploaderUrl = "https://cap.test/upload-settings"
        val saveStarted = CompletableDeferred<Unit>()
        val releaseSave = CompletableDeferred<HttpResponse>()
        val fakeHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                capUrl -> {
                    val _ = saveStarted.complete(Unit)
                    releaseSave.await()
                }

                uploaderUrl -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "state" to "complete",
                            "new_asset" to UUID.randomUUID(),
                            "new_inventory_item" to UUID.randomUUID(),
                        ),
                    ).toByteArray(Charsets.UTF_8),
                )

                else -> HttpResponse(404, ByteArray(0))
            }

            override suspend fun put(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))
        }
        val restore = configureConnectedSession(
            session = host.session,
            caps = mapOf(
                "ExtEnvironment" to "https://cap.test/ext-env",
                "NewFileAgentInventory" to capUrl,
            ),
            fakeHttp = fakeHttp,
        )
        val parcel = ParcelInfo(
            localId = 12,
            name = "Harbor Parcel",
            description = "",
            areaSqm = 512,
            ownerId = UUID.fromString("11111111-1111-4111-8111-111111111111"),
            maxPrims = 117,
            totalPrims = 10,
            musicUrl = "",
            mediaUrl = "",
        )
        val region = RegionInfo(
            name = "Harbor Region",
            access = 13,
            handle = 0L,
            regionFlags = 0L,
        )
        val softKeyHost = SoftKeyHost()

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(LocalSoftKeyRegistry provides softKeyHost) {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                            SharedEepAdminSection(
                                host = host,
                                scope = EepAdminScope.REGION,
                                isConnected = true,
                                canManage = true,
                                parcel = parcel,
                                region = region,
                            )
                        }
                    }
                }
            }

            val _ = composeRule.onNodeWithTag("estate_env_customize_btn").performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodes(hasTestTag("eep_editor_dialog")).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()
            assertNotNull(softKeyHost.activeEntry.value?.right)

            // Dirty the draft by adjusting the sun azimuth slider.
            val _ = composeRule.onNodeWithTag("eep_sun_az").performScrollTo()
            val _ = composeRule.onNodeWithTag("eep_sun_az").performSemanticsAction(SemanticsActions.SetProgress) {
                val _ = it(120f)
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("eep_unsaved_indicator").assertIsDisplayed()

            // Invoking right soft key Close while dirty prompts discard confirmation instead of closing.
            composeRule.runOnUiThread {
                assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("eep_discard_confirm").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("eep_discard_cancel").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("eep_editor_dialog").assertIsDisplayed()

            // Start an async Save to Inventory -> working = true hides Close soft key and blocks dismissal.
            val _ = composeRule.onNodeWithTag("eep_open_save_dialog_button").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("eep_save_inventory_button").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) { saveStarted.isCompleted }
            composeRule.waitForIdle()

            assertNull(
                "Expected no Close right soft key while EEP save is working",
                softKeyHost.activeEntry.value?.right,
            )
            val _ = composeRule.onNodeWithTag("eep_close_button").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("eep_editor_dialog").assertIsDisplayed()

            // Complete save -> baselineDraft updates, editor becomes clean and Close soft key dismisses.
            val responseBody = Llsd.toXml(
                mapOf(
                    "state" to "upload",
                    "uploader" to uploaderUrl,
                    "upload_price" to 0,
                ),
            ).toByteArray(Charsets.UTF_8)
            val _ = releaseSave.complete(HttpResponse(200, responseBody))
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                softKeyHost.activeEntry.value?.right != null
            }
            composeRule.waitForIdle()

            composeRule.runOnUiThread {
                assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("eep_editor_dialog").assertDoesNotExist()
        } finally {
            if (!releaseSave.isCompleted) {
                val _ = releaseSave.complete(HttpResponse(500, ByteArray(0)))
            }
            restore()
            host.close()
        }
    }

    @Test
    fun simulatorAlertModalRegistersNoCloseSoftKeyAndRequiresOkToDismiss() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        val softKeyHost = SoftKeyHost()
        try {
            host.notificationPresentation.reset()
            host.notificationPresentation.onLiveNotification(
                NotificationRecord(
                    id = "modal_guard_test_sim_alert",
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Region Restart Notice",
                    subtitle = "Ahern Estate",
                    body = "Ahern will restart in 5 minutes for scheduled maintenance.",
                    timestampMs = 1_700_000_000_000L,
                    modal = true,
                ),
            )
            assertNotNull(host.activeModalAlert.value)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(LocalSoftKeyRegistry provides softKeyHost) {
                        SimulatorAlertModalDialog(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("simulator_alert_modal_dialog").assertIsDisplayed()
            assertNull(
                "SimulatorAlertModalDialog must register no Close right soft key",
                softKeyHost.activeEntry.value?.right,
            )
            composeRule.runOnUiThread {
                assertFalse(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
            }
            composeRule.waitForIdle()
            assertNotNull("Modal alert must remain active until OK is tapped", host.activeModalAlert.value)

            val _ = composeRule.onNodeWithTag("simulator_alert_modal_ok").performClick()
            composeRule.waitForIdle()
            assertNull(host.activeModalAlert.value)
            composeRule.onNodeWithTag("simulator_alert_modal_dialog").assertDoesNotExist()
        } finally {
            host.close()
        }
    }
}
