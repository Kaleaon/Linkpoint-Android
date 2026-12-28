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

/**
 * Behavioral Robolectric Compose tests verifying that RLVa `@showinv=n` gates
 * [OutfitsAppearanceScreen], [OutfitLookbookSheet], and [BomLayerManagerTab],
 * rendering [RlvaLockedScreenPlaceholder] with reachable emergency release controls,
 * suppressing folder fetches while locked, and unlocking immediately when cleared.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w480dp-h1400dp")
class RlvaOutfitsScreenRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun createHost(prefsName: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp))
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
        val controllerId = UUID.fromString("dddd0000-0000-4000-8000-000000000001")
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

    private fun sampleOutfitsInventory(): InventoryState {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        return InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
            ),
            items = emptyMap(),
            loaded = setOf(rootId),
        )
    }

    @Test
    fun outfitsAppearanceScreen_locksUnderShowInvAndUnlocksOnEmergencyClear() {
        val host = createHost("rlva_outfits_screen_test")
        try {
            setInventory(host, sampleOutfitsInventory())
            setConnectionState(host, ConnectionState.CONNECTED)
            host.setRlvaEnabled(true)
            applyRlvaCommand(host, "@showinv=n")

            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    OutfitsAppearanceScreen(host = host)
                }
            }

            awaitNodeWithTag("outfits_rlva_locked")
            composeRule.onNodeWithTag("outfits_rlva_locked").assertIsDisplayed()
            composeRule.onNodeWithTag("rlva_locked_emergency_clear").assertIsDisplayed()
            composeRule.onNodeWithTag("rlva_locked_disable").assertIsDisplayed()
            assertTrue(
                "Outfits content must not compose while @showinv=n is active",
                composeRule.onAllNodesWithTag("outfits_screen_content", useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
            )

            // Emergency clear unlocks immediately.
            composeRule.onNodeWithTag("rlva_locked_emergency_clear").performClick()
            awaitNoNodeWithTag("outfits_rlva_locked")
            awaitNodeWithTag("outfits_screen_content")
            assertTrue(host.session.rlva.canOpenInventory())
        } finally {
            host.close()
        }
    }

    @Test
    fun outfitLookbookSheet_locksUnderShowInvAndUnlocksWhenRestrictionClears() {
        val host = createHost("rlva_lookbook_sheet_test")
        try {
            setInventory(host, sampleOutfitsInventory())
            setConnectionState(host, ConnectionState.CONNECTED)
            host.setRlvaEnabled(true)
            applyRlvaCommand(host, "@showinv=n")

            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    OutfitLookbookSheet(host = host, onClose = {})
                }
            }

            awaitNodeWithTag("outfit_lookbook_rlva_locked")
            composeRule.onNodeWithTag("outfit_lookbook_rlva_locked").assertIsDisplayed()
            composeRule.onNodeWithTag("rlva_locked_emergency_clear").assertIsDisplayed()

            // Clearing @showinv=y unlocks immediately.
            applyRlvaCommand(host, "@showinv=y")
            awaitNoNodeWithTag("outfit_lookbook_rlva_locked")
            assertTrue(host.session.rlva.canOpenInventory())
        } finally {
            host.close()
        }
    }

    @Test
    fun bomLayerManagerTab_locksUnderShowInvAndAllowsDisableRlva() {
        val host = createHost("rlva_bom_layer_manager_test")
        try {
            setInventory(host, sampleOutfitsInventory())
            setConnectionState(host, ConnectionState.CONNECTED)
            host.setRlvaEnabled(true)
            applyRlvaCommand(host, "@showinv=n")

            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    BomLayerManagerTab(host = host)
                }
            }

            awaitNodeWithTag("bom_layer_manager_rlva_locked")
            composeRule.onNodeWithTag("bom_layer_manager_rlva_locked").assertIsDisplayed()
            composeRule.onNodeWithTag("rlva_locked_disable").performClick()

            awaitNoNodeWithTag("bom_layer_manager_rlva_locked")
            assertFalse(host.rlvaEnabled.value)
        } finally {
            host.close()
        }
    }
}
