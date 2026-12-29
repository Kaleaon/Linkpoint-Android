package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.wear.WearCompanionSnapshotMapper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h800dp")
class RlvaShowNearbyRadarRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val (owner, field) = try {
            session to ViewerSession::class.java.getDeclaredField(fieldName)
        } catch (_: NoSuchFieldException) {
            ViewerSession::class.java.declaredFields.filter { it.name.endsWith("State") }
                .firstNotNullOf { delegateField ->
                    delegateField.isAccessible = true
                    val delegate = delegateField.get(session) ?: return@firstNotNullOf null
                    try {
                        delegate to delegate.javaClass.getDeclaredField(fieldName)
                    } catch (_: NoSuchFieldException) {
                        null
                    }
                }
        }
        field.isAccessible = true
        val flow = field.get(owner) as MutableStateFlow<T>
        flow.value = value
    }

    private fun applyRlvaCommand(app: TestLinkpointApp, objectId: UUID, command: String) {
        app.host.setRlvaEnabled(true)
        app.host.session.rlva.enabled = true
        val _ = app.host.session.rlva.processCommand(objectId, "RlvaRadarCollar", command)
        setSessionFlow(app.host.session, "_rlvaRestrictions", app.host.session.rlva.activeRestrictions())
    }

    @Test
    fun showNearbyRestrictionHidesAvatarCountRadarBlipsAndAvatarListAndRestoresOnLift() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val collarId = UUID.randomUUID()
        val alice = NearbyAvatar(
            id = UUID(0L, 9201L),
            name = "Alice Resident",
            x = 132,
            y = 128,
            z = 25,
            distance = 4.0,
        )
        val bob = NearbyAvatar(
            id = UUID(0L, 9202L),
            name = "Bob Resident",
            x = 140,
            y = 128,
            z = 25,
            distance = 12.0,
        )
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(app.host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        setSessionFlow(app.host.session, "_nearby", listOf(alice, bob))
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_RADAR, "avatar")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(360.dp).height(600.dp)) {
                    RadarScreen(app.host)
                }
            }
        }
        composeRule.waitForIdle()

        // Unrestricted: census count, nearest avatar readout, and avatar list rows are visible.
        val _ = composeRule.onNodeWithTag("radar_census_header").assertTextContains("2 avatars", substring = true)
        val _ = composeRule.onNodeWithTag("radar_nearest_readout").assertTextContains("4m", substring = true)
        val _ = composeRule.onNodeWithTag("radar_row_${alice.id}").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("radar_row_${bob.id}").assertIsDisplayed()

        // Activate @shownearby=n: count, radar blips/nearest readout, and avatar rows are hidden.
        composeRule.runOnUiThread {
            applyRlvaCommand(app, collarId, "@shownearby=n")
        }
        composeRule.waitForIdle()

        assertFalse(app.host.session.rlva.canShowNearby())
        assertEquals(0, composeRule.onAllNodesWithTag("radar_census_header").fetchSemanticsNodes().size)
        val _ = composeRule.onNodeWithTag("radar_nearby_restricted_notice").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithTag("radar_row_${alice.id}").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("radar_row_${bob.id}").fetchSemanticsNodes().size)
        val _ = composeRule.onNodeWithTag("radar_nearest_readout").assertTextContains("none", substring = true, ignoreCase = true)

        // Release @shownearby=y: count, radar readout, and avatar rows are restored.
        composeRule.runOnUiThread {
            applyRlvaCommand(app, collarId, "@shownearby=y")
        }
        composeRule.waitForIdle()

        assertTrue(app.host.session.rlva.canShowNearby())
        val _ = composeRule.onNodeWithTag("radar_census_header").assertTextContains("2 avatars", substring = true)
        val _ = composeRule.onNodeWithTag("radar_row_${alice.id}").assertIsDisplayed()
    }

    @Test
    fun radarScopeHidesNearestDistanceUnderShowNearbyAndRestoresOnLift() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val collarId = UUID.randomUUID()
        val alice = NearbyAvatar(
            id = UUID(0L, 9301L),
            name = "Alice Resident",
            x = 132,
            y = 128,
            z = 25,
            distance = 4.0,
        )
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(app.host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        setSessionFlow(app.host.session, "_nearby", listOf(alice))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(360.dp).height(360.dp)) {
                    RadarScope(
                        host = app.host,
                        selectedAvatarId = null,
                        onSelectAvatar = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("radar_nearest_readout").assertTextContains("4m", substring = true)

        composeRule.runOnUiThread {
            applyRlvaCommand(app, collarId, "@shownearby=n")
        }
        composeRule.waitForIdle()

        assertFalse(app.host.canShowNearby.value)
        assertTrue(app.host.visibleNearby.value.isEmpty())
        val _ = composeRule.onNodeWithTag("radar_nearest_readout").assertTextContains("none", substring = true, ignoreCase = true)

        composeRule.runOnUiThread {
            applyRlvaCommand(app, collarId, "@shownearby=y")
        }
        composeRule.waitForIdle()

        assertTrue(app.host.canShowNearby.value)
        val _ = composeRule.onNodeWithTag("radar_nearest_readout").assertTextContains("4m", substring = true)
    }

    @Test
    fun worldMinimapHudClearsTrackedAvatarBeaconUnderShowNearby() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val collarId = UUID.randomUUID()
        val alice = NearbyAvatar(
            id = UUID(0L, 9401L),
            name = "Alice Resident",
            x = 135,
            y = 130,
            z = 25,
            distance = 7.0,
        )
        val cameraYaw = MutableStateFlow(0f)
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(app.host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        setSessionFlow(app.host.session, "_nearby", listOf(alice))
        app.host.startTrackingMiniMapAvatar(
            avatarId = alice.id,
            displayLabel = "Alice Resident",
            position = Vec3(135f, 130f, 25f),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                val miniMapState by app.host.miniMapState.collectAsStateWithLifecycle()
                val rlvaEnabled by app.host.rlvaEnabled.collectAsStateWithLifecycle()
                Box(Modifier.width(360.dp).height(600.dp)) {
                    WorldMinimapHud(
                        host = app.host,
                        miniMapState = miniMapState,
                        cameraYawFlow = cameraYaw,
                        rlvaEnabled = rlvaEnabled,
                        showMinimap = true,
                        topClearance = 8.dp,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(alice.id, app.host.miniMapState.value.trackedAvatarId)
        assertNotNull(app.host.activeBeacon.value)
        assertEquals("Alice Resident", app.host.activeBeacon.value?.label)

        composeRule.runOnUiThread {
            applyRlvaCommand(app, collarId, "@shownearby=n")
        }
        composeRule.waitForIdle()

        assertFalse(app.host.canShowNearby.value)
        assertNull(app.host.miniMapState.value.trackedAvatarId)
        assertNull(app.host.activeBeacon.value)
    }

    @Test
    fun persistentRadarMapPaneHidesLiveCountAndShowsRestrictedNoticeUnderShowNearby() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val collarId = UUID.randomUUID()
        val alice = NearbyAvatar(
            id = UUID(0L, 9501L),
            name = "Alice Resident",
            x = 132,
            y = 128,
            z = 25,
            distance = 4.0,
        )
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(app.host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        setSessionFlow(app.host.session, "_nearby", listOf(alice))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(360.dp).height(600.dp)) {
                    PersistentRadarMapPane(
                        host = app.host,
                        paneMode = PersistentSidePaneMode.RADAR,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        assertTrue(app.host.canShowNearby.value)
        assertEquals(1, app.host.visibleNearby.value.size)
        val _ = composeRule.onNodeWithTag("persistent_pane_header_count").assertTextContains("1 avatar", substring = true)
        val _ = composeRule.onNodeWithTag("radar_nearest_readout").assertTextContains("4m", substring = true)

        composeRule.runOnUiThread {
            applyRlvaCommand(app, collarId, "@shownearby=n")
        }
        composeRule.waitForIdle()

        assertFalse(app.host.canShowNearby.value)
        assertTrue(app.host.visibleNearby.value.isEmpty())
        assertEquals(1, app.host.session.nearby.value.size)
        val _ = composeRule.onNodeWithTag("persistent_pane_header_count").assertTextContains("Nearby hidden", substring = true)
        val _ = composeRule.onNodeWithTag("radar_nearest_readout").assertTextContains("none", substring = true, ignoreCase = true)

        composeRule.runOnUiThread {
            applyRlvaCommand(app, collarId, "@shownearby=y")
        }
        composeRule.waitForIdle()

        assertTrue(app.host.canShowNearby.value)
        assertEquals(1, app.host.visibleNearby.value.size)
        val _ = composeRule.onNodeWithTag("persistent_pane_header_count").assertTextContains("1 avatar", substring = true)
        val _ = composeRule.onNodeWithTag("radar_nearest_readout").assertTextContains("4m", substring = true)
    }

    @Test
    fun targetPickerAndAreaSearchOmitAvatarsWhileKeepingSceneObjectsUnderShowNearby() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val collarId = UUID.randomUUID()
        val avatarId = UUID(0L, 9601L)
        val crateId = UUID(0L, 9602L)
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(app.host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        app.host.session.scene.putForTest(
            SimObject(
                localId = 9601L,
                fullId = avatarId,
                parentId = 0L,
                pcode = PCode.AVATAR,
                position = Vec3(131f, 128f, 25f),
            ),
        )
        app.host.session.scene.putForTest(
            SimObject(
                localId = 9602L,
                fullId = crateId,
                parentId = 0L,
                pcode = PCode.PRIM,
                position = Vec3(132f, 128f, 25f),
            ),
        )

        val restrictedEntries = queryNearbyTargetPickerEntries(
            scene = app.host.session.scene,
            referencePos = Vec3(128f, 128f, 25f),
            filter = TargetPickerFilter.ALL,
            selfId = null,
            nameLookup = { id ->
                when (id) {
                    avatarId -> "Alice Resident"
                    crateId -> "Supply Crate"
                    else -> null
                }
            },
            canShowNearby = false,
        )
        assertTrue(restrictedEntries.none { it.isAvatar })
        assertTrue(restrictedEntries.any { !it.isAvatar && it.displayName == "Supply Crate" })

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(360.dp).height(640.dp)) {
                    WorldTargetPickerSheet(
                        host = app.host,
                        onSelectTarget = {},
                        onOpenAreaSearch = {},
                        onClose = {},
                    )
                }
            }
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Alice Resident", substring = true).fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithText("Supply Crate", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("world_target_picker_filter_avatars").assertIsEnabled()

        composeRule.runOnUiThread {
            applyRlvaCommand(app, collarId, "@shownearby=n")
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Alice Resident", substring = true).fetchSemanticsNodes().isEmpty()
        }
        val _ = composeRule.onNodeWithText("Supply Crate", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_target_picker_filter_avatars").assertIsNotEnabled()

        composeRule.runOnUiThread {
            applyRlvaCommand(app, collarId, "@shownearby=y")
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Alice Resident", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithText("Supply Crate", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_target_picker_filter_avatars").assertIsEnabled()
    }

    @Test
    fun areaSearchPanelOmitsAvatarsAndKeepsObjectsUnderShowNearby() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val collarId = UUID.randomUUID()
        val avatarId = UUID(0L, 9241L)
        val tableId = UUID(0L, 9242L)
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(app.host.session, "_agentPosition", Vec3(100f, 100f, 25f))
        setSessionFlow(app.host.session, "_knownNames", mapOf(avatarId to "Cara Resident"))
        setSessionFlow(
            app.host.session,
            "_objectProperties",
            mapOf(tableId to ObjectInspectInfo(objectId = tableId, name = "Pine Table")),
        )
        app.host.session.scene.putForTest(
            SimObject(
                localId = 601L,
                fullId = avatarId,
                parentId = 0L,
                pcode = PCode.AVATAR,
                position = Vec3(103f, 100f, 25f),
            ),
        )
        app.host.session.scene.putForTest(
            SimObject(
                localId = 602L,
                fullId = tableId,
                parentId = 0L,
                pcode = PCode.PRIM,
                position = Vec3(105f, 100f, 25f),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(360.dp).height(600.dp)) {
                    AreaSearchPanel(
                        host = app.host,
                        onClose = {},
                    )
                }
            }
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Cara Resident", substring = true).fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithText("Pine Table", substring = true).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.runOnUiThread {
            applyRlvaCommand(app, collarId, "@shownearby=n")
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Cara Resident", substring = true).fetchSemanticsNodes().isEmpty()
        }
        val _ = composeRule.onNodeWithText("Pine Table", substring = true).assertIsDisplayed()

        composeRule.runOnUiThread {
            applyRlvaCommand(app, collarId, "@shownearby=y")
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Cara Resident", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun mcpAndWearCompanionRedactNearbyAvatarsUnderShowNearbyAndRestoreOnLift() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val collarId = UUID.randomUUID()
        val alice = NearbyAvatar(
            id = UUID(0L, 9251L),
            name = "Alice Resident",
            x = 132,
            y = 128,
            z = 25,
            distance = 4.0,
        )
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(app.host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        setSessionFlow(app.host.session, "_nearby", listOf(alice))

        // Unrestricted MCP + Wear
        val openNearbyJson = Json.parseToJsonElement(
            runBlocking { app.host.mcpBridge.readResource("linkpoint://scene/nearby-avatars").text },
        ).jsonObject
        assertEquals(1, openNearbyJson["count"]!!.jsonPrimitive.int)
        assertEquals(1, openNearbyJson["avatars"]!!.jsonArray.size)
        val openSummaryJson = Json.parseToJsonElement(
            runBlocking { app.host.mcpBridge.executeTool("get_social_summary", JsonObject(emptyMap())).text },
        ).jsonObject
        assertEquals(1, openSummaryJson["nearbyAvatarCount"]!!.jsonPrimitive.int)
        assertFalse(app.host.currentWearCompanionPrivacyPolicy().hideNearby)

        // Restricted via @shownearby=n
        applyRlvaCommand(app, collarId, "@shownearby=n")
        val restrictedNearbyJson = Json.parseToJsonElement(
            runBlocking { app.host.mcpBridge.readResource("linkpoint://scene/nearby-avatars").text },
        ).jsonObject
        assertEquals(0, restrictedNearbyJson["count"]!!.jsonPrimitive.int)
        assertTrue(restrictedNearbyJson["avatars"]!!.jsonArray.isEmpty())
        val restrictedSummaryJson = Json.parseToJsonElement(
            runBlocking { app.host.mcpBridge.executeTool("get_social_summary", JsonObject(emptyMap())).text },
        ).jsonObject
        assertEquals(0, restrictedSummaryJson["nearbyAvatarCount"]!!.jsonPrimitive.int)

        val restrictedWearPolicy = app.host.currentWearCompanionPrivacyPolicy()
        assertTrue(restrictedWearPolicy.hideNearby)
        val restrictedWearRadar = WearCompanionSnapshotMapper.mapNearbyRadar(
            connectionState = ConnectionState.CONNECTED,
            nearby = app.host.visibleNearby.value,
            privacyPolicy = restrictedWearPolicy,
        )
        assertEquals(0, restrictedWearRadar.totalCount)
        assertTrue(restrictedWearRadar.avatars.isEmpty())

        // Restored via @shownearby=y
        applyRlvaCommand(app, collarId, "@shownearby=y")
        val restoredNearbyJson = Json.parseToJsonElement(
            runBlocking { app.host.mcpBridge.readResource("linkpoint://scene/nearby-avatars").text },
        ).jsonObject
        assertEquals(1, restoredNearbyJson["count"]!!.jsonPrimitive.int)
        assertEquals(1, restoredNearbyJson["avatars"]!!.jsonArray.size)
        val restoredSummaryJson = Json.parseToJsonElement(
            runBlocking { app.host.mcpBridge.executeTool("get_social_summary", JsonObject(emptyMap())).text },
        ).jsonObject
        assertEquals(1, restoredSummaryJson["nearbyAvatarCount"]!!.jsonPrimitive.int)
        assertFalse(app.host.currentWearCompanionPrivacyPolicy().hideNearby)
    }

    @Test
    fun rlvaSafetyHubDisplaysShowNearbyDescriptionAndGuardChip() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val collarId = UUID.randomUUID()
        applyRlvaCommand(app, collarId, "@shownearby=n")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(360.dp).height(640.dp)) {
                    RlvaAuditSheet(
                        host = app.host,
                        onClose = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("rlva_active_guards_summary").assertTextContains("Nearby hidden", substring = true)
        val _ = composeRule.onNodeWithText("Hide Nearby Avatars", substring = true).assertIsDisplayed()
    }
}
