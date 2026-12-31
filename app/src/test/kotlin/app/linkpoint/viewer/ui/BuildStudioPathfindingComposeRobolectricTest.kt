package app.linkpoint.viewer.ui

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.PathfindingLinkset
import app.linkpoint.core.model.PathfindingLinksetUseType
import app.linkpoint.core.model.PathfindingWalkability
import app.linkpoint.core.net.Caps
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class BuildStudioPathfindingComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val selfId = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val objectId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")

    private fun fullCaps(): Map<String, String> = mapOf(
        Caps.CAP_RETRIEVE_NAV_MESH_SRC to "https://sim.example.org/cap/retrieve-src",
        Caps.CAP_OBJECT_NAV_MESH_PROPERTIES to "https://sim.example.org/cap/obj-nav",
        Caps.CAP_AGENT_STATE to "https://sim.example.org/cap/agent-state",
    )

    @Test
    fun featuresTabDisplaysAndSavesPathfindingLinksetTypeForModifiableRootObject() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selected = SimObject(localId = 42L, fullId = objectId, parentId = 0L)
        val inspectInfo = ObjectInspectInfo(
            objectId = objectId,
            ownerId = selfId,
            ownerMask = ObjectPermissionsLogic.PERM_MODIFY,
        )
        var savedType: PathfindingLinksetUseType? = null
        val statuses = mutableListOf<String>()
        val delegate = LiveSessionBuildBackend(app.host.session, "Disconnected")
        val backend = object : BuildMutationBackend by delegate {
            override val isLiveSession: Boolean = true
            override val canMutate: Boolean = true
            override val selfId: UUID = this@BuildStudioPathfindingComposeRobolectricTest.selfId
            override val supportsPathfinding: Boolean = true
            override suspend fun requestPathfindingCanModifyNavMesh(): Boolean = true
            override suspend fun requestObjectPathfinding(objectId: UUID): PathfindingLinkset = PathfindingLinkset(
                objectId = objectId,
                useType = PathfindingLinksetUseType.STATIC_OBSTACLE,
            )

            override suspend fun updateObjectPathfinding(
                objectId: UUID,
                useType: PathfindingLinksetUseType,
                walkability: PathfindingWalkability?,
                onError: (String) -> Unit,
            ): Boolean {
                savedType = useType
                return true
            }
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                androidx.compose.foundation.layout.Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioFeaturesTab(
                        backend = backend,
                        selectedObject = selected,
                        inspectInfo = inspectInfo,
                        inventoryState = InventoryState(),
                        capabilities = fullCaps(),
                        isConnected = true,
                        host = app.host,
                        onStatus = { msg, _ -> statuses.add(msg) },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val card = composeRule.onNodeWithTag("features_pathfinding_card")
        val _ = card.performScrollTo()
        val _ = card.assertExists()

        val _ = composeRule
            .onNodeWithTag(BuildStudioAccordionSections.headerTestTag(BuildStudioAccordionSections.FEATURES_PATHFINDING))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val staticChip = composeRule.onNodeWithTag("features_pathfinding_type_static_obstacle")
        val _ = staticChip.performScrollTo()
        val _ = staticChip.assertIsSelected()

        val walkableChip = composeRule.onNodeWithTag("features_pathfinding_type_walkable")
        val _ = walkableChip.performScrollTo()
        val _ = walkableChip.assertHeightIsAtLeast(48.dp)
        val _ = walkableChip.assertIsEnabled()
        val _ = walkableChip.performClick()
        composeRule.waitForIdle()

        assertEquals(PathfindingLinksetUseType.WALKABLE, savedType)
        assertTrue(statuses.any { it.contains("rebake pending", ignoreCase = true) })
    }

    @Test
    fun featuresTabShowsUnavailableWhenPathfindingCapabilityMissing() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selected = SimObject(localId = 42L, fullId = objectId, parentId = 0L)
        val backend = LiveSessionBuildBackend(app.host.session, "Disconnected")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                androidx.compose.foundation.layout.Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioFeaturesTab(
                        backend = backend,
                        selectedObject = selected,
                        inspectInfo = null,
                        inventoryState = InventoryState(),
                        capabilities = emptyMap(),
                        isConnected = true,
                        host = app.host,
                        onStatus = { _, _ -> },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule
            .onNodeWithTag(BuildStudioAccordionSections.headerTestTag(BuildStudioAccordionSections.FEATURES_PATHFINDING))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val note = composeRule.onNodeWithTag("features_pathfinding_unavailable_note")
        val _ = note.performScrollTo()
        val _ = note.assertExists()
    }

    @Test
    fun featuresTabShowsReadOnlyStateWhenNavMeshPermissionMissing() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selected = SimObject(localId = 42L, fullId = objectId, parentId = 0L)
        val inspectInfo = ObjectInspectInfo(
            objectId = objectId,
            ownerId = selfId,
            ownerMask = ObjectPermissionsLogic.PERM_MODIFY,
        )
        val delegate = LiveSessionBuildBackend(app.host.session, "Disconnected")
        val backend = object : BuildMutationBackend by delegate {
            override val isLiveSession: Boolean = true
            override val canMutate: Boolean = true
            override val selfId: UUID = this@BuildStudioPathfindingComposeRobolectricTest.selfId
            override val supportsPathfinding: Boolean = true
            override suspend fun requestPathfindingCanModifyNavMesh(): Boolean = false
            override suspend fun requestObjectPathfinding(objectId: UUID): PathfindingLinkset = PathfindingLinkset(
                objectId = objectId,
                useType = PathfindingLinksetUseType.WALKABLE,
            )
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                androidx.compose.foundation.layout.Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioFeaturesTab(
                        backend = backend,
                        selectedObject = selected,
                        inspectInfo = inspectInfo,
                        inventoryState = InventoryState(),
                        capabilities = fullCaps(),
                        isConnected = true,
                        host = app.host,
                        onStatus = { _, _ -> },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule
            .onNodeWithTag(BuildStudioAccordionSections.headerTestTag(BuildStudioAccordionSections.FEATURES_PATHFINDING))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val readOnly = composeRule.onNodeWithTag("features_pathfinding_readonly_note")
        val _ = readOnly.performScrollTo()
        val _ = readOnly.assertExists()

        val walkableChip = composeRule.onNodeWithTag("features_pathfinding_type_walkable")
        val _ = walkableChip.performScrollTo()
        val _ = walkableChip.assertIsNotEnabled()
    }
}
