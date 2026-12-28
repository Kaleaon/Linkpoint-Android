package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class PlacesScopingRegressionRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000951")
    private val landmarksId = UUID.fromString("00000000-0000-4000-8000-000000000952")
    private val favoritesId = UUID.fromString("00000000-0000-4000-8000-000000000953")
    private val trashId = UUID.fromString("00000000-0000-4000-8000-000000000954")
    private val unrelatedFolderId = UUID.fromString("00000000-0000-4000-8000-000000000955")

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(
        session: ViewerSession,
        fieldName: String,
        value: T,
    ) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun seedInventory(session: ViewerSession) {
        val lmId = UUID.fromString("00000000-0000-4000-8000-000000000961")
        val lm = InventoryItem(
            id = lmId,
            parentId = landmarksId,
            name = "Harbor Pier",
            description = "Ahern (128, 128, 25)",
            assetType = 3,
            invType = 3,
            assetId = UUID.fromString("00000000-0000-4000-8000-000000000962"),
        )
        val favLink = InventoryItem(
            id = UUID.fromString("00000000-0000-4000-8000-000000000963"),
            parentId = favoritesId,
            name = "Harbor Pier",
            description = "Ahern (128, 128, 25)",
            assetType = 24,
            invType = 3,
            assetId = lmId,
        )
        setSessionFlow(
            session,
            "_inventory",
            InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, Messages.NULL_UUID, "My Inventory", 8, 1),
                    landmarksId to InventoryFolder(landmarksId, rootId, "Landmarks", 3, 1),
                    favoritesId to InventoryFolder(favoritesId, rootId, "Favorites", 23, 1),
                    trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
                    unrelatedFolderId to InventoryFolder(unrelatedFolderId, rootId, "Textures", 0, 1),
                ),
                items = mapOf(
                    landmarksId to listOf(lm),
                    favoritesId to listOf(favLink),
                ),
                loaded = setOf(rootId, landmarksId, favoritesId),
            ),
        )
    }

    @Test
    fun placesDrawerIgnoresSubMeterPositionAndUnrelatedInventoryAndUpdatesLeafIntegerCoords() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val session = host.session
        setSessionFlow(session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(session, "_region", RegionInfo(name = "Ahern", access = 13, handle = 1L))
        setSessionFlow<Vec3?>(session, "_agentPosition", Vec3(10.05f, 20.10f, 30.15f))
        seedInventory(session)
        host.openPlacesDrawer(PlacesTab.FAVORITES)

        val placesRecompositions = AtomicInteger(0)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(
                    LocalRecompositionObserver provides { tag ->
                        if (tag == "PlacesDrawer") placesRecompositions.incrementAndGet()
                    },
                ) {
                    Box(Modifier.fillMaxSize()) {
                        PlacesDrawer(host = host, onDismiss = host::closePlacesDrawer)
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val baselineRecompositions = placesRecompositions.get()
        val initialSnapshot = session.placesInventorySnapshot.value
        assertTrue("Expected initial composition of PlacesDrawer", baselineRecompositions >= 1)
        val _ = composeRule.onNodeWithTag("places_home_current_location", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains("Ahern (10, 20, 30)", substring = true)

        // 1. 25 consecutive sub-meter agentPosition updates -> zero PlacesDrawer recompositions.
        for (i in 1..25) {
            setSessionFlow<Vec3?>(
                session,
                "_agentPosition",
                Vec3(10.05f + i * 0.03f, 20.10f + i * 0.03f, 30.15f + i * 0.03f),
            )
            composeRule.waitForIdle()
        }
        assertEquals(
            "PlacesDrawer must not recompose on sub-meter agentPosition updates",
            baselineRecompositions,
            placesRecompositions.get(),
        )

        // 2. Unrelated inventory folder update -> zero PlacesDrawer recompositions & reference-equal snapshot.
        val textureItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = unrelatedFolderId,
            name = "Cobblestone",
            description = "",
            assetType = 0,
            invType = 0,
            assetId = UUID.randomUUID(),
        )
        val curInv = session.inventory.value
        setSessionFlow(
            session,
            "_inventory",
            curInv.copy(
                items = curInv.items + (unrelatedFolderId to listOf(textureItem)),
                loaded = curInv.loaded + unrelatedFolderId,
            ),
        )
        composeRule.waitForIdle()
        assertSame(initialSnapshot, session.placesInventorySnapshot.value)
        assertEquals(
            "PlacesDrawer must not recompose on unrelated inventory updates",
            baselineRecompositions,
            placesRecompositions.get(),
        )

        // 3. Integer boundary crossings update leaf PlacesHomeActionsBar without recomposing PlacesDrawer.
        setSessionFlow<Vec3?>(session, "_agentPosition", Vec3(11.02f, 20.90f, 30.90f))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("places_home_current_location", useUnmergedTree = true)
            .assertTextContains("Ahern (11, 20, 30)", substring = true)

        setSessionFlow<Vec3?>(session, "_agentPosition", Vec3(11.50f, 21.05f, 31.01f))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("places_home_current_location", useUnmergedTree = true)
            .assertTextContains("Ahern (11, 21, 31)", substring = true)

        assertEquals(
            "PlacesDrawer root must not recompose when leaf PlacesHomeActionsBar integer coords update",
            baselineRecompositions,
            placesRecompositions.get(),
        )
    }

    @Test
    fun teleportScreenIgnoresSubMeterPositionAndUnrelatedInventoryAndUpdatesLeafIntegerCoords() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val session = host.session
        setSessionFlow(session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(session, "_region", RegionInfo(name = "Ahern", access = 13, handle = 1L))
        setSessionFlow<Vec3?>(session, "_agentPosition", Vec3(50.05f, 60.10f, 25.15f))
        seedInventory(session)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_TELEPORT, "landmark")

        val teleportRecompositions = AtomicInteger(0)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(
                    LocalRecompositionObserver provides { tag ->
                        if (tag == "TeleportScreen") teleportRecompositions.incrementAndGet()
                    },
                ) {
                    Box(Modifier.fillMaxSize()) {
                        TeleportScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val baselineRecompositions = teleportRecompositions.get()
        val initialSnapshot = session.placesInventorySnapshot.value
        assertTrue("Expected initial composition of TeleportScreen", baselineRecompositions >= 1)
        val _ = composeRule.onNodeWithTag("teleport_current_coords", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains("<50, 60, 25>", substring = true)

        // 1. 25 consecutive sub-meter agentPosition updates -> zero TeleportScreen recompositions.
        for (i in 1..25) {
            setSessionFlow<Vec3?>(
                session,
                "_agentPosition",
                Vec3(50.05f + i * 0.03f, 60.10f + i * 0.03f, 25.15f + i * 0.03f),
            )
            composeRule.waitForIdle()
        }
        assertEquals(
            "TeleportScreen must not recompose on sub-meter agentPosition updates",
            baselineRecompositions,
            teleportRecompositions.get(),
        )

        // 2. Unrelated inventory folder update -> zero TeleportScreen recompositions & reference-equal snapshot.
        val textureItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = unrelatedFolderId,
            name = "Sand Albedo",
            description = "",
            assetType = 0,
            invType = 0,
            assetId = UUID.randomUUID(),
        )
        val curInv = session.inventory.value
        setSessionFlow(
            session,
            "_inventory",
            curInv.copy(
                items = curInv.items + (unrelatedFolderId to listOf(textureItem)),
                loaded = curInv.loaded + unrelatedFolderId,
            ),
        )
        composeRule.waitForIdle()
        assertSame(initialSnapshot, session.placesInventorySnapshot.value)
        assertEquals(
            "TeleportScreen must not recompose on unrelated inventory updates",
            baselineRecompositions,
            teleportRecompositions.get(),
        )

        // 3. Integer boundary crossings update leaf TeleportCurrentCoordsText without recomposing TeleportScreen.
        setSessionFlow<Vec3?>(session, "_agentPosition", Vec3(51.01f, 60.95f, 25.95f))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("teleport_current_coords", useUnmergedTree = true)
            .assertTextContains("<51, 60, 25>", substring = true)

        setSessionFlow<Vec3?>(session, "_agentPosition", Vec3(51.50f, 62.04f, 26.02f))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("teleport_current_coords", useUnmergedTree = true)
            .assertTextContains("<51, 62, 26>", substring = true)

        assertEquals(
            "TeleportScreen root must not recompose when leaf integer coords update",
            baselineRecompositions,
            teleportRecompositions.get(),
        )

        // 4. Adding an actual landmark updates TeleportScreen immediately.
        val newLm = InventoryItem(
            id = UUID.fromString("00000000-0000-4000-8000-000000000969"),
            parentId = landmarksId,
            name = "Skyline Plaza",
            description = "",
            assetType = 3,
            invType = 3,
            assetId = UUID.randomUUID(),
        )
        val invBeforeLm = session.inventory.value
        setSessionFlow(
            session,
            "_inventory",
            invBeforeLm.copy(
                items = invBeforeLm.items + (landmarksId to (invBeforeLm.items[landmarksId].orEmpty() + newLm)),
            ),
        )
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Skyline Plaza", substring = true).assertIsDisplayed()
    }
}
