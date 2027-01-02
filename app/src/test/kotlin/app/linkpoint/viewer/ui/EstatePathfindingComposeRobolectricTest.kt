package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.NavMeshStatus
import app.linkpoint.core.model.NavMeshStatusState
import app.linkpoint.core.model.PathfindingCharacter
import app.linkpoint.core.model.PathfindingLinkset
import app.linkpoint.core.model.PathfindingLinksetUseType
import app.linkpoint.core.model.PathfindingState
import app.linkpoint.core.model.PathfindingWalkability
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EstatePathfindingComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var activeCircuit: Circuit? = null
    private var receiverSocket: DatagramSocket? = null

    @After
    fun resetFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.session.rlva.clearAll()
        syncRlvaRestrictions(app.host.session)
        app.host.setRlvaEnabled(false)
        activeCircuit?.close()
        activeCircuit = null
        receiverSocket?.close()
        receiverSocket = null
        testScope.cancel()
        RuntimeEnvironment.setFontScale(1.0f)
    }

    @Suppress("UNCHECKED_CAST")
    private fun syncRlvaRestrictions(session: ViewerSession) {
        val restrictionsField = ViewerSession::class.java.getDeclaredField("_rlvaRestrictions")
        restrictionsField.isAccessible = true
        (restrictionsField.get(session) as MutableStateFlow<List<RlvaRestriction>>).value =
            session.rlva.activeRestrictions()
    }

    private fun assertPhoneStressInvariants(
        configName: String,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        fontScale: Float,
    ) {
        RuntimeEnvironment.setFontScale(fontScale)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setSessionFields(
            session = app.host.session,
            connected = true,
            capabilities = mapOf(Caps.CAP_RETRIEVE_NAV_MESH_SRC to "https://sim.example.org/cap/nav"),
            pathfindingState = PathfindingState(
                isAvailable = true,
                canModifyNavMesh = true,
                loaded = true,
                navMeshStatus = NavMeshStatus(state = NavMeshStatusState.PENDING, version = 3),
                linksets = listOf(
                    PathfindingLinkset(
                        objectId = floorId,
                        name = "Courtyard Stone Floor",
                        ownerId = ownerId,
                        landImpact = 4,
                        useType = PathfindingLinksetUseType.WALKABLE,
                        walkability = PathfindingWalkability(100, 100, 100, 100),
                    ),
                    PathfindingLinkset(
                        objectId = wallId,
                        name = "Tavern Timber Wall",
                        ownerId = ownerId,
                        landImpact = 12,
                        useType = PathfindingLinksetUseType.STATIC_OBSTACLE,
                    ),
                ),
                terrainWalkability = PathfindingWalkability(100, 90, 80, 70),
                characters = listOf(
                    PathfindingCharacter(
                        objectId = highCpuCharId,
                        name = "Guard NPC",
                        ownerId = ownerId,
                        cpuTimeUs = 1850.0,
                        isHorizontal = false,
                        length = 1.8f,
                        radius = 0.4f,
                        location = Vec3(128f, 128f, 25f),
                        localId = 202L,
                    ),
                ),
            ),
            knownNames = mapOf(ownerId to "Aria Vance"),
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalDensity provides Density(baseDensity.density, fontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState()),
                        ) {
                            EstatePathfindingTabContent(
                                host = app.host,
                                isConnected = true,
                                disconnectedMsg = "Disconnected",
                                onStatus = {},
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val violations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = "estate_pathfinding",
            surfaceDisplayName = "Estate Pathfinding",
            configName = configName,
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            fontScale = fontScale,
        )
        assertTrue(
            "Expected zero layout invariant violations for $configName, got:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    private val ownerId = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val floorId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")
    private val wallId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb")
    private val highCpuCharId = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc")
    private val lowCpuCharId = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd")

    @Suppress("UNCHECKED_CAST")
    private fun setSessionFields(
        session: ViewerSession,
        connected: Boolean,
        capabilities: Map<String, String>,
        pathfindingState: PathfindingState,
        knownNames: Map<UUID, String> = emptyMap(),
    ) {
        fun setFlow(name: String, value: Any?) {
            val field = ViewerSession::class.java.getDeclaredField(name)
            field.isAccessible = true
            (field.get(session) as MutableStateFlow<Any?>).value = value
        }
        setFlow("_state", if (connected) ConnectionState.CONNECTED else ConnectionState.DISCONNECTED)
        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, if (connected) ownerId else null)
        val sessionIdField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
        sessionIdField.isAccessible = true
        sessionIdField.set(
            session,
            if (connected) UUID.fromString("99999999-9999-9999-9999-999999999999") else null,
        )
        setFlow("_region", RegionInfo(name = "Emerald Haven", access = 13, handle = 1L))
        setFlow("_capabilities", capabilities)
        setFlow("_pathfindingState", pathfindingState)
        setFlow("_knownNames", knownNames)

        val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
        circuitField.isAccessible = true
        activeCircuit?.close()
        receiverSocket?.close()
        val sock = if (connected) {
            DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply {
                soTimeout = 2_000
            }
        } else {
            null
        }
        receiverSocket = sock
        activeCircuit = if (sock != null) {
            Circuit(
                scope = testScope,
                remote = InetSocketAddress("127.0.0.1", sock.localPort),
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            ).apply { start() }
        } else {
            null
        }
        circuitField.set(session, activeCircuit)
    }

    @Test
    fun pathfindingTabShowsUnavailableNoticeWhenRetrieveNavMeshSrcMissing() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setSessionFields(
            session = app.host.session,
            connected = true,
            capabilities = emptyMap(),
            pathfindingState = PathfindingState(isAvailable = false, loaded = true),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    EstateAdminTabs(
                        host = app.host,
                        isConnected = true,
                        canManageEstate = true,
                        disconnectedMsg = "Disconnected",
                        onStatus = {},
                    )
                }
            }
        }

        val tab = composeRule.onNodeWithTag("estate_admin_tab_pathfinding")
        val _ = tab.assertExists()
        val _ = tab.assertHeightIsAtLeast(48.dp)
        val _ = tab.performScrollTo()
        val _ = tab.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("pathfinding_unavailable_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("pathfinding_rebake_btn").assertDoesNotExist()
    }

    @Test
    fun pathfindingTabFiltersLinksetsDisplaysNavMeshStatusAndSortsCharactersByCpu() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val state = PathfindingState(
            isAvailable = true,
            canModifyNavMesh = true,
            loaded = true,
            navMeshStatus = NavMeshStatus(state = NavMeshStatusState.PENDING, version = 3),
            linksets = listOf(
                PathfindingLinkset(
                    objectId = floorId,
                    name = "Courtyard Stone Floor",
                    ownerId = ownerId,
                    landImpact = 4,
                    useType = PathfindingLinksetUseType.WALKABLE,
                    walkability = PathfindingWalkability(100, 100, 100, 100),
                ),
                PathfindingLinkset(
                    objectId = wallId,
                    name = "Tavern Timber Wall",
                    ownerId = ownerId,
                    landImpact = 12,
                    useType = PathfindingLinksetUseType.STATIC_OBSTACLE,
                ),
            ),
            terrainWalkability = PathfindingWalkability(100, 90, 80, 70),
            characters = listOf(
                PathfindingCharacter(
                    objectId = lowCpuCharId,
                    name = "Ambient Butterfly",
                    ownerId = ownerId,
                    cpuTimeUs = 120.0,
                    isHorizontal = true,
                    length = 0.5f,
                    radius = 0.2f,
                    location = Vec3(40f, 50f, 22f),
                    localId = 101L,
                ),
                PathfindingCharacter(
                    objectId = highCpuCharId,
                    name = "Guard NPC",
                    ownerId = ownerId,
                    cpuTimeUs = 1850.0,
                    isHorizontal = false,
                    length = 1.8f,
                    radius = 0.4f,
                    location = Vec3(128f, 128f, 25f),
                    localId = 202L,
                ),
            ),
        )
        setSessionFields(
            session = app.host.session,
            connected = true,
            capabilities = mapOf(Caps.CAP_RETRIEVE_NAV_MESH_SRC to "https://sim.example.org/cap/nav"),
            pathfindingState = state,
            knownNames = mapOf(ownerId to "Aria Vance"),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    EstatePathfindingTabContent(
                        host = app.host,
                        isConnected = true,
                        disconnectedMsg = "Disconnected",
                        onStatus = {},
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("pathfinding_navmesh_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("pathfinding_navmesh_status_text").assertTextContains("Changes pending", substring = true)
        val rebakeBtn = composeRule.onNodeWithTag("pathfinding_rebake_btn")
        val _ = rebakeBtn.assertIsEnabled()
        val _ = rebakeBtn.assertHeightIsAtLeast(48.dp)

        // Both linksets visible initially.
        val _ = composeRule.onNodeWithTag("pathfinding_linkset_card_$floorId").assertExists()
        val _ = composeRule.onNodeWithTag("pathfinding_linkset_card_$wallId").assertExists()

        // Filter by Pathfinding type name.
        composeRule.onNodeWithTag("pathfinding_linksets_filter").performTextInput("Static Obstacle")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("pathfinding_linkset_card_$wallId").assertExists()
        composeRule.onNodeWithTag("pathfinding_linkset_card_$floorId").assertDoesNotExist()

        // Terrain Walkability accordion starts collapsed and expands to reveal Edit button >= 48dp.
        composeRule.onNodeWithTag("pathfinding_terrain_walkability_edit_btn").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("pathfinding_terrain_walkability_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val terrainEditBtn = composeRule.onNodeWithTag("pathfinding_terrain_walkability_edit_btn")
        val _ = terrainEditBtn.performScrollTo()
        val _ = terrainEditBtn.assertIsEnabled()
        val _ = terrainEditBtn.assertHeightIsAtLeast(48.dp)

        // Switch to Characters sub-view.
        val charsChip = composeRule.onNodeWithTag("pathfinding_subview_characters")
        val _ = charsChip.performScrollTo()
        val _ = charsChip.assertHeightIsAtLeast(48.dp)
        val _ = charsChip.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("pathfinding_character_card_$highCpuCharId").assertExists()
        val _ = composeRule.onNodeWithTag("pathfinding_character_card_$lowCpuCharId").assertExists()
        val _ = composeRule.onNodeWithText("Guard NPC").assertExists()
        val _ = composeRule.onNodeWithTag("pathfinding_character_tp_$highCpuCharId").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("pathfinding_character_take_$highCpuCharId").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("pathfinding_character_return_$highCpuCharId").assertIsEnabled()

        // Verify pure sort logic places highest CPU character first.
        val sorted = EstatePathfindingLogic.sortCharactersByCpuDesc(state.characters)
        assertEquals(highCpuCharId, sorted.first().objectId)
    }

    @Test
    fun rebakeAndEditControlsDisabledWhenCanModifyNavMeshIsFalse() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setSessionFields(
            session = app.host.session,
            connected = true,
            capabilities = mapOf(Caps.CAP_RETRIEVE_NAV_MESH_SRC to "https://sim.example.org/cap/nav"),
            pathfindingState = PathfindingState(
                isAvailable = true,
                canModifyNavMesh = false,
                loaded = true,
                navMeshStatus = NavMeshStatus(state = NavMeshStatusState.COMPLETE),
                linksets = listOf(
                    PathfindingLinkset(
                        objectId = floorId,
                        name = "Courtyard Stone Floor",
                        useType = PathfindingLinksetUseType.WALKABLE,
                    ),
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    EstatePathfindingTabContent(
                        host = app.host,
                        isConnected = true,
                        disconnectedMsg = "Disconnected",
                        onStatus = {},
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("pathfinding_rebake_btn").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("pathfinding_linkset_edit_$floorId").assertIsNotEnabled()
        composeRule.onNodeWithTag("pathfinding_terrain_walkability_edit_btn").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("pathfinding_terrain_walkability_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("pathfinding_terrain_walkability_edit_btn").assertIsNotEnabled()
    }

    private fun assertEstatePathfindingPhoneInvariants(
        configName: String,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        fontScales: List<Float>,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setSessionFields(
            session = app.host.session,
            connected = true,
            capabilities = mapOf(Caps.CAP_RETRIEVE_NAV_MESH_SRC to "https://sim.example.org/cap/nav"),
            pathfindingState = PathfindingState(
                isAvailable = true,
                canModifyNavMesh = true,
                loaded = true,
                navMeshStatus = NavMeshStatus(state = NavMeshStatusState.PENDING, version = 3),
                linksets = listOf(
                    PathfindingLinkset(
                        objectId = floorId,
                        name = "Courtyard Stone Floor",
                        ownerId = ownerId,
                        landImpact = 4,
                        useType = PathfindingLinksetUseType.WALKABLE,
                        walkability = PathfindingWalkability(100, 100, 100, 100),
                    ),
                ),
                terrainWalkability = PathfindingWalkability(100, 90, 80, 70),
                characters = listOf(
                    PathfindingCharacter(
                        objectId = highCpuCharId,
                        name = "Guard NPC",
                        ownerId = ownerId,
                        cpuTimeUs = 1850.0,
                        isHorizontal = false,
                        length = 1.8f,
                        radius = 0.4f,
                        location = Vec3(128f, 128f, 25f),
                        localId = 202L,
                    ),
                ),
            ),
            knownNames = mapOf(ownerId to "Aria Vance"),
        )

        var activeFontScale by mutableFloatStateOf(fontScales.first())
        RuntimeEnvironment.setFontScale(activeFontScale)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(
                    density = baseDensity.density,
                    fontScale = activeFontScale,
                ),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        EstatePathfindingTabContent(
                            host = app.host,
                            isConnected = true,
                            disconnectedMsg = "Disconnected",
                            onStatus = {},
                        )
                    }
                }
            }
        }

        for (scale in fontScales) {
            composeRule.runOnUiThread {
                activeFontScale = scale
            }
            composeRule.waitForIdle()

            val violations = LayoutInvariantChecker.collectSurfaceViolations(
                composeRule = composeRule,
                surfaceId = "estate_pathfinding_tab",
                surfaceDisplayName = "Estate Pathfinding Tab",
                configName = "${configName}_font_${scale}x",
                viewportWidthDp = viewportWidthDp,
                viewportHeightDp = viewportHeightDp,
                fontScale = scale,
            )
            assertTrue(
                "Unexpected layout invariant violations on Estate Pathfinding Tab " +
                    "(${viewportWidthDp.toInt()}x${viewportHeightDp.toInt()}dp, ${scale}x): " +
                    violations.joinToString("\n") { it.formatMessage() },
                violations.isEmpty(),
            )
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun phone320dpEstatePathfindingTabPassesLayoutInvariants() {
        assertEstatePathfindingPhoneInvariants(
            configName = "estate_pathfinding_phone_320dp",
            viewportWidthDp = 320f,
            viewportHeightDp = 533f,
            fontScales = listOf(1.0f),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun phone360dpScaledFontEstatePathfindingTabPassesLayoutInvariants() {
        assertEstatePathfindingPhoneInvariants(
            configName = "estate_pathfinding_phone_360dp",
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            fontScales = listOf(1.0f, 1.5f, 2.0f),
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun estatePathfindingPassesPhone320dpInvariants() {
        assertPhoneStressInvariants(
            configName = "estate_pathfinding_phone_320dp",
            viewportWidthDp = 320f,
            viewportHeightDp = 533f,
            fontScale = 1.0f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun estatePathfindingPassesPhone360dpFontScale1_5xInvariants() {
        assertPhoneStressInvariants(
            configName = "estate_pathfinding_phone_360dp_1.5x",
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            fontScale = 1.5f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun estatePathfindingPassesPhone360dpFontScale2_0xInvariants() {
        assertPhoneStressInvariants(
            configName = "estate_pathfinding_phone_360dp_2.0x",
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            fontScale = 2.0f,
        )
    }

    @Test
    fun compactWidthAndLargeFontStackActionButtonsAndCollapseWalkabilityGrid() {
        RuntimeEnvironment.setFontScale(1.5f)
        try {
            val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
            setSessionFields(
                session = app.host.session,
                connected = true,
                capabilities = mapOf(Caps.CAP_RETRIEVE_NAV_MESH_SRC to "https://sim.example.org/cap/nav"),
                pathfindingState = PathfindingState(
                    isAvailable = true,
                    canModifyNavMesh = true,
                    loaded = true,
                    navMeshStatus = NavMeshStatus(state = NavMeshStatusState.PENDING, version = 4),
                    linksets = listOf(
                        PathfindingLinkset(
                            objectId = floorId,
                            name = "Courtyard Stone Floor",
                            ownerId = ownerId,
                            landImpact = 4,
                            useType = PathfindingLinksetUseType.WALKABLE,
                            walkability = PathfindingWalkability(100, 90, 80, 70),
                        ),
                    ),
                    terrainWalkability = PathfindingWalkability(100, 90, 80, 70),
                ),
                knownNames = mapOf(ownerId to "Aria Vance"),
            )

            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = 1.5f),
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        Column(
                            modifier = Modifier
                                .width(320.dp)
                                .verticalScroll(rememberScrollState()),
                        ) {
                            EstatePathfindingTabContent(
                                host = app.host,
                                isConnected = true,
                                disconnectedMsg = "Disconnected",
                                onStatus = {},
                            )
                        }
                    }
                }
            }

            val statusBounds = composeRule.onNodeWithTag("pathfinding_navmesh_status_text").getUnclippedBoundsInRoot()
            val rebakeBounds = composeRule.onNodeWithTag("pathfinding_rebake_btn")
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Rebake button (${rebakeBounds.top}) to stack below status text (${statusBounds.bottom})",
                rebakeBounds.top >= statusBounds.bottom,
            )

            val linksetTitleBounds = composeRule.onNodeWithText("Courtyard Stone Floor")
                .performScrollTo()
                .getUnclippedBoundsInRoot()
            val linksetEditBounds = composeRule.onNodeWithTag("pathfinding_linkset_edit_$floorId")
                .performScrollTo()
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected linkset type button (${linksetEditBounds.top}) to stack below title (${linksetTitleBounds.bottom})",
                linksetEditBounds.top >= linksetTitleBounds.bottom,
            )

            composeRule.onNodeWithTag("pathfinding_terrain_walkability_values").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("pathfinding_terrain_walkability_accordion").performScrollTo().performClick()
            composeRule.waitForIdle()
            val terrainEditBtn = composeRule.onNodeWithTag("pathfinding_terrain_walkability_edit_btn")
            val _ = terrainEditBtn.performScrollTo().assertHeightIsAtLeast(48.dp)
            val terrainValuesBounds = composeRule.onNodeWithTag("pathfinding_terrain_walkability_values")
                .getUnclippedBoundsInRoot()
            val terrainEditBounds = terrainEditBtn.getUnclippedBoundsInRoot()
            assertTrue(
                "Expected terrain Edit button (${terrainEditBounds.top}) to stack below values (${terrainValuesBounds.bottom})",
                terrainEditBounds.top >= terrainValuesBounds.bottom,
            )

            // Open terrain walkability dialog and verify WalkabilityFieldsGrid collapses to one vertical column.
            val _ = terrainEditBtn.performClick()
            composeRule.waitForIdle()

            val fieldTags = listOf(
                "pathfinding_terrain_walk_a",
                "pathfinding_terrain_walk_b",
                "pathfinding_terrain_walk_c",
                "pathfinding_terrain_walk_d",
            )
            val fieldBounds = fieldTags.map { tag ->
                composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            }
            for (i in 1 until fieldBounds.size) {
                assertTrue(
                    "Expected ${fieldTags[i]} (${fieldBounds[i].top}) to stack below ${fieldTags[i - 1]} (${fieldBounds[i - 1].bottom})",
                    fieldBounds[i].top >= fieldBounds[i - 1].bottom,
                )
            }
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    @Test
    fun pathfindingTabExposesPoliteLiveRegionsHeadingsAndSelectableGroups() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setSessionFields(
            session = app.host.session,
            connected = true,
            capabilities = emptyMap(),
            pathfindingState = PathfindingState(isAvailable = false, loaded = true),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    EstatePathfindingTabContent(
                        host = app.host,
                        isConnected = true,
                        disconnectedMsg = "Disconnected",
                        onStatus = {},
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("pathfinding_unavailable_banner")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        val _ = composeRule.onNodeWithText(app.getString(R.string.settings_estate_pathfinding_unavailable_title))
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))

        // Switch to available with empty linksets and empty characters to verify all polite live regions.
        setSessionFields(
            session = app.host.session,
            connected = true,
            capabilities = mapOf(Caps.CAP_RETRIEVE_NAV_MESH_SRC to "https://sim.example.org/cap/nav"),
            pathfindingState = PathfindingState(
                isAvailable = true,
                canModifyNavMesh = true,
                loaded = true,
                navMeshStatus = NavMeshStatus(state = NavMeshStatusState.PENDING, version = 2),
                linksets = emptyList(),
                characters = emptyList(),
            ),
        )
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("pathfinding_navmesh_banner")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        // Rebake button must remain independently focusable (not swallowed by mergeDescendants).
        val _ = composeRule.onNodeWithTag("pathfinding_rebake_btn").assertIsEnabled()

        val _ = composeRule.onNodeWithTag("pathfinding_subview_linksets")
            .onParent()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))
        val _ = composeRule.onNodeWithTag("pathfinding_linksets_empty")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        val _ = composeRule.onNodeWithText(app.getString(R.string.settings_estate_pathfinding_terrain_walkability))
            .performScrollTo()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))

        val _ = composeRule.onNodeWithTag("pathfinding_subview_characters").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("pathfinding_characters_empty")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test
    fun walkabilityDialogsExposeSelectableGroupAssertiveErrorBannerAndPerFieldErrors() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val expectedError = app.getString(R.string.settings_estate_pathfinding_invalid_walkability)

        // Pure validation logic check
        val errors = EstatePathfindingLogic.validateWalkabilityDraft("100", "abc", "150", "-1")
        assertFalse(errors.aInvalid)
        assertTrue(errors.bInvalid)
        assertTrue(errors.cInvalid)
        assertTrue(errors.dInvalid)
        assertTrue(errors.hasAnyError)
        assertNull(EstatePathfindingLogic.parseWalkabilityDraft("100", "abc", "50", "50"))
        assertNull(EstatePathfindingLogic.parseWalkabilityDraft("100", "101", "50", "50"))

        val sampleLinkset = PathfindingLinkset(
            objectId = floorId,
            name = "Courtyard Stone Floor",
            ownerId = ownerId,
            landImpact = 4,
            useType = PathfindingLinksetUseType.WALKABLE,
            walkability = PathfindingWalkability(100, 90, 80, 70),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PathfindingLinksetEditDialog(
                    linkset = sampleLinkset,
                    worldInput = app.host.worldInput,
                    onDismiss = {},
                    onSave = { _, _ -> },
                )
            }
        }

        // Use-type chip FlowRow exposes SelectableGroup semantics.
        val _ = composeRule.onNodeWithTag("pathfinding_dialog_type_walkable")
            .onParent()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))

        // Enter invalid values in A (non-numeric) and C (out-of-range > 100), leave B and D valid.
        composeRule.onNodeWithTag("pathfinding_linkset_walk_a").performTextClearance()
        composeRule.onNodeWithTag("pathfinding_linkset_walk_a").performTextInput("abc")
        composeRule.onNodeWithTag("pathfinding_linkset_walk_c").performTextClearance()
        composeRule.onNodeWithTag("pathfinding_linkset_walk_c").performTextInput("150")
        val _ = composeRule.onNodeWithTag("pathfinding_linkset_dialog_save").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("pathfinding_linkset_walkability_error_banner")
            .performScrollTo()
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))

        val errorMatcher = SemanticsMatcher("SemanticsProperties.Error == '$expectedError'") { node ->
            node.config.getOrNull(SemanticsProperties.Error) == expectedError
        }
        val _ = composeRule.onNodeWithTag("pathfinding_linkset_walk_a").assert(errorMatcher)
        val _ = composeRule.onNodeWithTag("pathfinding_linkset_walk_b")
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Error))
        val _ = composeRule.onNodeWithTag("pathfinding_linkset_walk_c").assert(errorMatcher)
        val _ = composeRule.onNodeWithTag("pathfinding_linkset_walk_d")
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Error))

        // Editing invalid field A clears its error while C remains invalid until edited.
        composeRule.onNodeWithTag("pathfinding_linkset_walk_a").performTextClearance()
        composeRule.onNodeWithTag("pathfinding_linkset_walk_a").performTextInput("80")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("pathfinding_linkset_walk_a")
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Error))
        val _ = composeRule.onNodeWithTag("pathfinding_linkset_walk_c").assert(errorMatcher)
    }

    @Test
    fun terrainWalkabilityDialogExposesAssertiveErrorBannerAndPerFieldErrors() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val expectedError = app.getString(R.string.settings_estate_pathfinding_invalid_walkability)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PathfindingTerrainWalkabilityDialog(
                    initial = PathfindingWalkability(100, 90, 80, 70),
                    worldInput = app.host.worldInput,
                    onDismiss = {},
                    onSave = {},
                )
            }
        }

        composeRule.onNodeWithTag("pathfinding_terrain_walk_b").performTextClearance()
        composeRule.onNodeWithTag("pathfinding_terrain_walk_d").performTextClearance()
        composeRule.onNodeWithTag("pathfinding_terrain_walk_d").performTextInput("-5")
        val _ = composeRule.onNodeWithTag("pathfinding_terrain_dialog_save").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("pathfinding_terrain_walkability_error_banner")
            .performScrollTo()
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))

        val errorMatcher = SemanticsMatcher("SemanticsProperties.Error == '$expectedError'") { node ->
            node.config.getOrNull(SemanticsProperties.Error) == expectedError
        }
        val _ = composeRule.onNodeWithTag("pathfinding_terrain_walk_a")
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Error))
        val _ = composeRule.onNodeWithTag("pathfinding_terrain_walk_b").assert(errorMatcher)
        val _ = composeRule.onNodeWithTag("pathfinding_terrain_walk_c")
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Error))
        val _ = composeRule.onNodeWithTag("pathfinding_terrain_walk_d").assert(errorMatcher)
    }

    @Test
    fun characterTakeAndReturnRequireConfirmationAndExecuteOnlyOnConfirm() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val statuses = mutableListOf<String>()
        setSessionFields(
            session = app.host.session,
            connected = true,
            capabilities = mapOf(Caps.CAP_RETRIEVE_NAV_MESH_SRC to "https://sim.example.org/cap/nav"),
            pathfindingState = PathfindingState(
                isAvailable = true,
                canModifyNavMesh = true,
                loaded = true,
                navMeshStatus = NavMeshStatus(state = NavMeshStatusState.COMPLETE, version = 5),
                characters = listOf(
                    PathfindingCharacter(
                        objectId = highCpuCharId,
                        name = "Guard NPC",
                        ownerId = ownerId,
                        cpuTimeUs = 1850.0,
                        isHorizontal = false,
                        length = 1.8f,
                        radius = 0.4f,
                        location = Vec3(128f, 128f, 25f),
                        localId = 202L,
                    ),
                ),
            ),
            knownNames = mapOf(ownerId to "Aria Vance"),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    EstatePathfindingTabContent(
                        host = app.host,
                        isConnected = true,
                        disconnectedMsg = "Disconnected",
                        onStatus = { statuses += it },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("pathfinding_subview_characters").performClick()
        composeRule.waitForIdle()

        // Tapping Take opens confirmation dialog with character and owner names without executing.
        val _ = composeRule.onNodeWithTag("pathfinding_character_take_$highCpuCharId").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("pathfinding_character_take_confirm_btn").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("pathfinding_character_take_dismiss_btn").assertIsDisplayed()
        val expectedTakeMessage = app.getString(
            R.string.settings_estate_pathfinding_character_take_confirm_message,
            "Guard NPC",
            "Aria Vance",
        )
        val _ = composeRule.onNodeWithText(expectedTakeMessage).assertIsDisplayed()
        assertTrue("Expected no take status before confirmation", statuses.isEmpty())

        // Dismiss cancels cleanly without executing.
        val _ = composeRule.onNodeWithTag("pathfinding_character_take_dismiss_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pathfinding_character_take_confirm_btn").assertDoesNotExist()
        assertTrue("Expected no take status after dismiss", statuses.isEmpty())

        // Confirm executes Take.
        val _ = composeRule.onNodeWithTag("pathfinding_character_take_$highCpuCharId").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("pathfinding_character_take_confirm_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pathfinding_character_take_confirm_btn").assertDoesNotExist()
        assertEquals(
            listOf(app.getString(R.string.settings_estate_pathfinding_character_taken, "Guard NPC")),
            statuses,
        )

        statuses.clear()

        // Tapping Return opens confirmation dialog without executing.
        val _ = composeRule.onNodeWithTag("pathfinding_character_return_$highCpuCharId").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("pathfinding_character_return_confirm_btn").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("pathfinding_character_return_dismiss_btn").assertIsDisplayed()
        val expectedReturnMessage = app.getString(
            R.string.settings_estate_pathfinding_character_return_confirm_message,
            "Guard NPC",
            "Aria Vance",
        )
        val _ = composeRule.onNodeWithText(expectedReturnMessage).assertIsDisplayed()
        assertTrue("Expected no return status before confirmation", statuses.isEmpty())

        // Dismiss cancels Return cleanly.
        val _ = composeRule.onNodeWithTag("pathfinding_character_return_dismiss_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pathfinding_character_return_confirm_btn").assertDoesNotExist()
        assertTrue("Expected no return status after dismiss", statuses.isEmpty())

        // Confirm executes Return.
        val _ = composeRule.onNodeWithTag("pathfinding_character_return_$highCpuCharId").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("pathfinding_character_return_confirm_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pathfinding_character_return_confirm_btn").assertDoesNotExist()
        assertEquals(
            listOf(app.getString(R.string.settings_estate_pathfinding_character_returned, "Guard NPC")),
            statuses,
        )
    }

    @Test
    fun rebakeRequiresConfirmationCancelsCleanlyOnDismissAndExecutesOnConfirm() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val statuses = mutableListOf<String>()
        setSessionFields(
            session = app.host.session,
            connected = true,
            capabilities = mapOf(Caps.CAP_RETRIEVE_NAV_MESH_SRC to "https://sim.example.org/cap/nav"),
            pathfindingState = PathfindingState(
                isAvailable = true,
                canModifyNavMesh = true,
                loaded = true,
                navMeshStatus = NavMeshStatus(state = NavMeshStatusState.PENDING, version = 3),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    EstatePathfindingTabContent(
                        host = app.host,
                        isConnected = true,
                        disconnectedMsg = "Disconnected",
                        onStatus = { statuses += it },
                    )
                }
            }
        }

        // Tapping Rebake opens ConfirmDestructiveDialog without starting rebake.
        val _ = composeRule.onNodeWithTag("pathfinding_rebake_btn").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("pathfinding_rebake_confirm_btn").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("pathfinding_rebake_dismiss_btn").assertIsDisplayed()
        assertTrue("Expected no rebake status before confirmation", statuses.isEmpty())
        assertFalse(app.host.session.pathfindingState.value.rebaking)

        // Dismiss closes dialog and leaves Rebake button enabled.
        val _ = composeRule.onNodeWithTag("pathfinding_rebake_dismiss_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pathfinding_rebake_confirm_btn").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("pathfinding_rebake_btn").assertIsEnabled()
        assertTrue("Expected no rebake status after dismiss", statuses.isEmpty())

        // Confirm invokes requestRebakeNavMesh and reports result.
        val _ = composeRule.onNodeWithTag("pathfinding_rebake_btn").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("pathfinding_rebake_confirm_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pathfinding_rebake_confirm_btn").assertDoesNotExist()
        assertTrue("Expected rebake to report a status after confirmation", statuses.isNotEmpty())
        assertFalse(app.host.session.pathfindingState.value.rebaking)
        val _ = composeRule.onNodeWithTag("pathfinding_rebake_btn").assertIsEnabled()
    }

    @Test
    fun confirmingCharacterTakeAfterDisconnectReportsDisconnectedInsteadOfTaking() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val statuses = mutableListOf<String>()
        var isConnected by mutableStateOf(true)
        val state = PathfindingState(
            isAvailable = true,
            canModifyNavMesh = true,
            loaded = true,
            navMeshStatus = NavMeshStatus(state = NavMeshStatusState.COMPLETE),
            characters = listOf(
                PathfindingCharacter(
                    objectId = highCpuCharId,
                    name = "Guard NPC",
                    ownerId = ownerId,
                    cpuTimeUs = 1850.0,
                    isHorizontal = false,
                    length = 1.8f,
                    radius = 0.4f,
                    location = Vec3(128f, 128f, 25f),
                    localId = 202L,
                ),
            ),
        )
        setSessionFields(
            session = app.host.session,
            connected = true,
            capabilities = mapOf(Caps.CAP_RETRIEVE_NAV_MESH_SRC to "https://sim.example.org/cap/nav"),
            pathfindingState = state,
            knownNames = mapOf(ownerId to "Aria Vance"),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    EstatePathfindingTabContent(
                        host = app.host,
                        isConnected = isConnected,
                        disconnectedMsg = "Disconnected",
                        onStatus = { statuses += it },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("pathfinding_subview_characters").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("pathfinding_character_take_$highCpuCharId").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("pathfinding_character_take_confirm_btn").assertIsDisplayed()

        // Disconnect while dialog is open.
        setSessionFields(
            session = app.host.session,
            connected = false,
            capabilities = mapOf(Caps.CAP_RETRIEVE_NAV_MESH_SRC to "https://sim.example.org/cap/nav"),
            pathfindingState = state,
            knownNames = mapOf(ownerId to "Aria Vance"),
        )
        composeRule.runOnUiThread {
            isConnected = false
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("pathfinding_character_take_confirm_btn").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("Disconnected"), statuses)
    }

    @Test
    fun rlvaEditWorldLockShowsBannerDisablesLockedControlsAndAllowsExemptLinkset() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val lockSourceId = UUID.fromString("77777777-7777-7777-7777-777777777777")
        setSessionFields(
            session = app.host.session,
            connected = true,
            capabilities = mapOf(Caps.CAP_RETRIEVE_NAV_MESH_SRC to "https://sim.example.org/cap/nav"),
            pathfindingState = PathfindingState(
                isAvailable = true,
                canModifyNavMesh = true,
                loaded = true,
                navMeshStatus = NavMeshStatus(state = NavMeshStatusState.PENDING, version = 3),
                linksets = listOf(
                    PathfindingLinkset(
                        objectId = floorId,
                        name = "Courtyard Stone Floor",
                        ownerId = ownerId,
                        landImpact = 4,
                        useType = PathfindingLinksetUseType.WALKABLE,
                    ),
                    PathfindingLinkset(
                        objectId = wallId,
                        name = "Tavern Timber Wall",
                        ownerId = ownerId,
                        landImpact = 12,
                        useType = PathfindingLinksetUseType.STATIC_OBSTACLE,
                    ),
                ),
                terrainWalkability = PathfindingWalkability(100, 90, 80, 70),
            ),
            knownNames = mapOf(ownerId to "Aria Vance"),
        )
        app.host.setRlvaEnabled(true)
        val _ = app.host.session.rlva.processCommand(lockSourceId, "Lock", "@editworld=n,editworld:$floorId=add")
        syncRlvaRestrictions(app.host.session)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    EstatePathfindingTabContent(
                        host = app.host,
                        isConnected = true,
                        disconnectedMsg = "Disconnected",
                        onStatus = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val expectedBanner = app.getString(FeatureWorldToolsR.string.core_notice_rlva_edit_restricted)
        val _ = composeRule.onNodeWithTag("pathfinding_rlva_warning_banner")
            .assertIsDisplayed()
            .assertTextContains(expectedBanner)
        val _ = composeRule.onNodeWithTag("pathfinding_rebake_btn").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("pathfinding_linkset_edit_$wallId").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("pathfinding_linkset_edit_$floorId").performScrollTo().assertIsEnabled()

        val _ = composeRule.onNodeWithTag("pathfinding_terrain_walkability_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("pathfinding_terrain_walkability_edit_btn").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun rlvaInteractLockShowsInteractBannerAndDisablesAllPathfindingEditControls() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val lockSourceId = UUID.fromString("88888888-8888-8888-8888-888888888888")
        setSessionFields(
            session = app.host.session,
            connected = true,
            capabilities = mapOf(Caps.CAP_RETRIEVE_NAV_MESH_SRC to "https://sim.example.org/cap/nav"),
            pathfindingState = PathfindingState(
                isAvailable = true,
                canModifyNavMesh = true,
                loaded = true,
                navMeshStatus = NavMeshStatus(state = NavMeshStatusState.COMPLETE, version = 4),
                linksets = listOf(
                    PathfindingLinkset(
                        objectId = floorId,
                        name = "Courtyard Stone Floor",
                        ownerId = ownerId,
                        landImpact = 4,
                        useType = PathfindingLinksetUseType.WALKABLE,
                    ),
                ),
                terrainWalkability = PathfindingWalkability(100, 100, 100, 100),
            ),
            knownNames = mapOf(ownerId to "Aria Vance"),
        )
        app.host.setRlvaEnabled(true)
        val _ = app.host.session.rlva.processCommand(lockSourceId, "Lock", "@interact=n")
        syncRlvaRestrictions(app.host.session)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    EstatePathfindingTabContent(
                        host = app.host,
                        isConnected = true,
                        disconnectedMsg = "Disconnected",
                        onStatus = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val expectedBanner = app.getString(R.string.core_notice_rlva_interact_restricted)
        val _ = composeRule.onNodeWithTag("pathfinding_rlva_warning_banner")
            .assertIsDisplayed()
            .assertTextContains(expectedBanner)
        val _ = composeRule.onNodeWithTag("pathfinding_rebake_btn").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("pathfinding_linkset_edit_$floorId").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("pathfinding_terrain_walkability_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("pathfinding_terrain_walkability_edit_btn").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun confirmingRebakeAfterRlvaLockActivatesMidDialogReportsLocalizedRlvaError() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val lockSourceId = UUID.fromString("66666666-6666-6666-6666-666666666666")
        val statuses = mutableListOf<String>()
        setSessionFields(
            session = app.host.session,
            connected = true,
            capabilities = mapOf(
                Caps.CAP_RETRIEVE_NAV_MESH_SRC to "https://sim.example.org/cap/nav",
                Caps.CAP_NAV_MESH_GENERATION_STATUS to "https://sim.example.org/cap/nav-status",
            ),
            pathfindingState = PathfindingState(
                isAvailable = true,
                canModifyNavMesh = true,
                loaded = true,
                navMeshStatus = NavMeshStatus(state = NavMeshStatusState.PENDING, version = 3),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    EstatePathfindingTabContent(
                        host = app.host,
                        isConnected = true,
                        disconnectedMsg = "Disconnected",
                        onStatus = { statuses += it },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Open rebake confirmation while unlocked.
        val _ = composeRule.onNodeWithTag("pathfinding_rebake_btn").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("pathfinding_rebake_confirm_btn").assertIsDisplayed()

        // Activate RLVa @edit=n while confirmation dialog is open.
        composeRule.runOnUiThread {
            app.host.setRlvaEnabled(true)
            val _ = app.host.session.rlva.processCommand(lockSourceId, "Lock", "@edit=n")
            syncRlvaRestrictions(app.host.session)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("pathfinding_rebake_confirm_btn").performClick()
        composeRule.waitForIdle()

        val expectedError = app.getString(FeatureWorldToolsR.string.core_notice_rlva_edit_restricted)
        assertEquals(listOf(expectedError), statuses)
        assertFalse(app.host.session.pathfindingState.value.rebaking)
        val _ = composeRule.onNodeWithTag("pathfinding_status_banner")
            .assertIsDisplayed()
            .assert(hasAnyDescendant(hasText(expectedError)))
    }
}
