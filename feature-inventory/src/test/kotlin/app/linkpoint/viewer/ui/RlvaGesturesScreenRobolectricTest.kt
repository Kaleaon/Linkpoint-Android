package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Behavioral Robolectric Compose tests verifying that RLVa `@showinv=n` gates
 * [GesturesScreen], [WorldGesturesSheet], [GestureEditorLoaderDialog], and [GestureEditorDialog],
 * suppressing personal inventory folder/item fetches while locked, keeping emergency release
 * controls reachable, and unlocking immediately when cleared or disabled.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w480dp-h1400dp")
class RlvaGesturesScreenRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class RecordingHttp : Http {
        val postUrls = CopyOnWriteArrayList<String>()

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
        ): HttpResponse {
            val _ = postUrls.add(url)
            return HttpResponse(500, ByteArray(0))
        }
    }

    private fun createHost(prefsName: String): Pair<ViewerHost, RecordingHttp> {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp))
        val spyHttp = RecordingHttp()
        installSpyHttpAndCaps(host, spyHttp)
        return host to spyHttp
    }

    @Suppress("UNCHECKED_CAST")
    private fun installSpyHttpAndCaps(host: ViewerHost, spyHttp: Http) {
        val httpField = ViewerSession::class.java.getDeclaredField("http").apply {
            isAccessible = true
        }
        httpField.set(host.session, spyHttp)

        val capsField = ViewerSession::class.java.getDeclaredField("_capabilities").apply {
            isAccessible = true
        }
        val capsFlow = capsField.get(host.session) as MutableStateFlow<Map<String, String>>
        capsFlow.value = mapOf(
            "FetchInventoryDescendents2" to "https://sim.example.invalid/cap/fetch-descendents",
            "FetchInventory2" to "https://sim.example.invalid/cap/fetch-items",
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun setInventory(host: ViewerHost, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<InventoryState>
        flow.value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun setConnectionState(host: ViewerHost, state: ConnectionState) {
        val field = ViewerSession::class.java.getDeclaredField("_state").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<ConnectionState>
        flow.value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun applyRlvaCommand(host: ViewerHost, command: String) {
        val controllerId = UUID.fromString("eeee0000-0000-4000-8000-000000000001")
        val _ = host.session.rlva.processCommand(controllerId, "Collar", command)
        val field = ViewerSession::class.java.getDeclaredField("_rlvaRestrictions").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<List<RlvaRestriction>>
        flow.value = host.session.rlva.activeRestrictions()
    }

    private fun awaitNodeWithTag(tag: String) {
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun awaitNoNodeWithTag(tag: String) {
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
        }
    }

    private fun sampleGesturesInventory(): Triple<InventoryState, UUID, UUID> {
        val rootId = UUID.randomUUID()
        val gesturesId = UUID.randomUUID()
        val animationsId = UUID.randomUUID()
        val soundsId = UUID.randomUUID()
        val state = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                gesturesId to InventoryFolder(gesturesId, rootId, "Gestures", InventoryActionLogic.ASSET_GESTURE, 1),
                animationsId to InventoryFolder(animationsId, rootId, "Animations", InventoryActionLogic.ASSET_ANIMATION, 1),
                soundsId to InventoryFolder(soundsId, rootId, "Sounds", InventoryActionLogic.ASSET_SOUND, 1),
            ),
            items = emptyMap(),
            loaded = setOf(rootId),
        )
        return Triple(state, gesturesId, animationsId)
    }

    @Test
    fun gesturesScreen_locksUnderShowInv_suppressesFetch_andUnlocksOnEmergencyClear() {
        val (host, spyHttp) = createHost("rlva_gestures_screen_test")
        try {
            val (inv, _, _) = sampleGesturesInventory()
            setInventory(host, inv)
            setConnectionState(host, ConnectionState.CONNECTED)
            host.setRlvaEnabled(true)
            applyRlvaCommand(host, "@showinv=n")

            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.byKey("material_design_dark"),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    GesturesScreen(host = host)
                }
            }

            awaitNodeWithTag("gestures_rlva_locked")
            composeRule.onNodeWithTag("gestures_rlva_locked").assertIsDisplayed()
            composeRule.onNodeWithTag("rlva_locked_emergency_clear").assertIsDisplayed()
            composeRule.onNodeWithTag("rlva_locked_disable").assertIsDisplayed()
            assertTrue(
                "GesturesScreen content must not compose while @showinv=n is active",
                composeRule.onAllNodesWithTag("gestures_screen", useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
            )
            assertTrue(
                "Zero inventory folder fetches may run while @showinv=n is active",
                spyHttp.postUrls.isEmpty(),
            )

            composeRule.onNodeWithTag("rlva_locked_emergency_clear").performClick()
            awaitNoNodeWithTag("gestures_rlva_locked")
            awaitNodeWithTag("gestures_screen")
            assertTrue(host.session.rlva.canOpenInventory())
        } finally {
            host.close()
        }
    }

    @Test
    fun gesturesScreen_clearsOpenCreateModalWhenShowInvArrives() {
        val (host, _) = createHost("rlva_gestures_screen_clear_modal_test")
        try {
            val (inv, _, _) = sampleGesturesInventory()
            setInventory(host, inv)
            setConnectionState(host, ConnectionState.CONNECTED)
            host.setRlvaEnabled(true)

            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.byKey("material_design_dark"),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    GesturesScreen(host = host)
                }
            }

            awaitNodeWithTag("gestures_new_button")
            composeRule.onNodeWithTag("gestures_new_button").performClick()
            awaitNodeWithTag("gesture_editor_dialog")

            applyRlvaCommand(host, "@showinv=n")
            awaitNodeWithTag("gestures_rlva_locked")
            assertTrue(
                "Create gesture modal must close when @showinv=n arrives",
                composeRule.onAllNodesWithTag("gesture_editor_dialog", useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
            )

            applyRlvaCommand(host, "@showinv=y")
            awaitNoNodeWithTag("gestures_rlva_locked")
            awaitNodeWithTag("gestures_screen")
            assertTrue(
                "Cleared create gesture modal must stay dismissed after unlock",
                composeRule.onAllNodesWithTag("gesture_editor_dialog", useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
            )
        } finally {
            host.close()
        }
    }

    @Test
    fun worldGesturesSheet_locksUnderShowInv_suppressesFetch_andUnlocksWhenRestrictionClears() {
        val (host, spyHttp) = createHost("rlva_world_gestures_sheet_test")
        try {
            val (inv, _, _) = sampleGesturesInventory()
            setInventory(host, inv)
            setConnectionState(host, ConnectionState.CONNECTED)
            host.setRlvaEnabled(true)
            applyRlvaCommand(host, "@showinv=n")

            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.byKey("material_design_dark"),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    WorldGesturesSheet(
                        host = host,
                        onOpenManager = {},
                        onClose = {},
                        embeddedInSheet = true,
                    )
                }
            }

            awaitNodeWithTag("world_gestures_rlva_locked")
            composeRule.onNodeWithTag("world_gestures_rlva_locked").assertIsDisplayed()
            composeRule.onNodeWithTag("rlva_locked_emergency_clear").assertIsDisplayed()
            composeRule.onNodeWithTag("rlva_locked_disable").assertIsDisplayed()
            composeRule.onNodeWithTag("world_gestures_close").assertIsDisplayed()
            assertTrue(
                "Manager shortcut must stay hidden while @showinv=n is active",
                composeRule.onAllNodesWithTag("world_gestures_open_manager", useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
            )
            assertTrue(
                "Zero inventory folder fetches may run from WorldGesturesSheet while @showinv=n is active",
                spyHttp.postUrls.isEmpty(),
            )

            applyRlvaCommand(host, "@showinv=y")
            awaitNoNodeWithTag("world_gestures_rlva_locked")
            awaitNodeWithTag("world_gestures_sheet")
            awaitNodeWithTag("world_gestures_open_manager")
            assertTrue(host.session.rlva.canOpenInventory())
        } finally {
            host.close()
        }
    }

    @Test
    fun gestureEditorLoaderDialog_locksUnderShowInv_suppressesItemFetch_andUnlocksOnDisableRlva() {
        val (host, spyHttp) = createHost("rlva_gesture_editor_loader_test")
        try {
            val (inv, _, _) = sampleGesturesInventory()
            setInventory(host, inv)
            setConnectionState(host, ConnectionState.CONNECTED)
            host.setRlvaEnabled(true)
            applyRlvaCommand(host, "@showinv=n")

            val target = GestureEditorTarget.ActiveItem(
                itemId = UUID.randomUUID(),
                displayName = "Wave Gesture",
                assetId = UUID.randomUUID(),
            )

            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.byKey("material_design_dark"),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    GestureEditorLoaderDialog(
                        host = host,
                        target = target,
                        onDismiss = {},
                    )
                }
            }

            awaitNodeWithTag("gesture_editor_loader_rlva_locked")
            composeRule.onNodeWithTag("gesture_editor_loader_rlva_locked").assertIsDisplayed()
            composeRule.onNodeWithTag("rlva_locked_emergency_clear").assertIsDisplayed()
            composeRule.onNodeWithTag("rlva_locked_disable").assertIsDisplayed()
            assertTrue(
                "Zero inventory item fetches may run from GestureEditorLoaderDialog while @showinv=n is active",
                spyHttp.postUrls.isEmpty(),
            )

            composeRule.onNodeWithTag("rlva_locked_disable").performClick()
            awaitNoNodeWithTag("gesture_editor_loader_rlva_locked")
            assertFalse(host.rlvaEnabled.value)
        } finally {
            host.close()
        }
    }

    @Test
    fun gestureEditorDialog_locksUnderShowInv_suppressesFolderFetch_andLocksMidEdit() {
        val (host, spyHttp) = createHost("rlva_gesture_editor_dialog_test")
        try {
            val (inv, gesturesFolderId, _) = sampleGesturesInventory()
            setInventory(host, inv)
            setConnectionState(host, ConnectionState.CONNECTED)
            host.setRlvaEnabled(true)
            applyRlvaCommand(host, "@showinv=n")

            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.byKey("material_design_dark"),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    GestureEditorDialog(
                        host = host,
                        mode = GestureEditMode.Create(folderId = gesturesFolderId),
                        onSaved = {},
                        onDismiss = {},
                    )
                }
            }

            awaitNodeWithTag("gesture_editor_rlva_locked")
            composeRule.onNodeWithTag("gesture_editor_rlva_locked").assertIsDisplayed()
            composeRule.onNodeWithTag("rlva_locked_emergency_clear").assertIsDisplayed()
            composeRule.onNodeWithTag("rlva_locked_disable").assertIsDisplayed()
            assertTrue(
                "Gesture editor content must not compose while @showinv=n is active",
                composeRule.onAllNodesWithTag("gesture_editor_dialog", useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
            )
            assertTrue(
                "Zero Animation/Sound folder fetches may run while @showinv=n is active",
                spyHttp.postUrls.isEmpty(),
            )

            // Unlock via @showinv=y and verify the editor opens.
            applyRlvaCommand(host, "@showinv=y")
            awaitNoNodeWithTag("gesture_editor_rlva_locked")
            awaitNodeWithTag("gesture_editor_dialog")

            // Re-lock mid-edit via @showinv=n and verify immediate lock transition.
            applyRlvaCommand(host, "@showinv=n")
            awaitNodeWithTag("gesture_editor_rlva_locked")
            assertTrue(
                "Gesture editor content must hide immediately when @showinv=n arrives mid-edit",
                composeRule.onAllNodesWithTag("gesture_editor_dialog", useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
            )
        } finally {
            host.close()
        }
    }
}
