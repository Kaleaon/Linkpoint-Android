package app.linkpoint.viewer.ui

import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

@RunWith(RobolectricTestRunner::class)
class InspectorScopedSelectorsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    @Suppress("UNCHECKED_CAST")
    private fun setKnownGroupNames(session: ViewerSession, value: Map<UUID, String>) {
        val socialStateField = ViewerSession::class.java.getDeclaredField("socialState")
        socialStateField.isAccessible = true
        val socialState = socialStateField.get(session)
        val groupNamesField = socialState.javaClass.getDeclaredField("_knownGroupNames")
        groupNamesField.isAccessible = true
        (groupNamesField.get(socialState) as MutableStateFlow<Map<UUID, String>>).value = value
    }

    private fun setSessionField(session: ViewerSession, fieldName: String, value: Any?) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        field.set(session, value)
    }

    private fun attachTestCircuit(session: ViewerSession, selfId: UUID = UUID.randomUUID()): Pair<CoroutineScope, Circuit> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val circuit = Circuit(
            scope = scope,
            remote = InetSocketAddress("127.0.0.1", 9000),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        setSessionField(session, "agentIdBacking", selfId)
        setSessionField(session, "sessionIdBacking", UUID.randomUUID())
        setSessionField(session, "circuit", circuit)
        setSessionFlow(session, "_state", ConnectionState.CONNECTED)
        return scope to circuit
    }

    private fun detachTestCircuit(session: ViewerSession, scope: CoroutineScope, circuit: Circuit) {
        setSessionFlow(session, "_state", ConnectionState.DISCONNECTED)
        setSessionField(session, "circuit", null)
        circuit.close()
        scope.cancel()
    }

    /**
     * Simulates a terse motion update in [SceneStore] that replaces a [SimObject]'s position and
     * increments [SceneStore.version] without bumping `structuralRevision`.
     */
    @Suppress("UNCHECKED_CAST")
    private fun applyMotionOnlyUpdate(scene: SceneStore, localId: Long, newPosition: Vec3) {
        val objectsField = SceneStore::class.java.getDeclaredField("objects")
        objectsField.isAccessible = true
        val objects = objectsField.get(scene) as ConcurrentHashMap<Long, SimObject>
        val existing = requireNotNull(objects[localId]) { "Missing SimObject $localId in SceneStore" }
        objects[localId] = existing.copy(position = newPosition)
        val versionField = SceneStore::class.java.getDeclaredField("version")
        versionField.isAccessible = true
        versionField.setLong(scene, scene.version + 1L)
    }

    private fun currentRecomposeCount(): Long = Recomposer.runningRecomposers.value.sumOf { it.changeCount }

    @Test
    fun objectsDetailInspectorIgnoresUnrelatedMapsAndMotionAndReactsToSelectedUpdates() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val (circuitScope, circuit) = attachTestCircuit(session)
        val selectionState = NonWorldSplitSelectionState()
        val selectedFullId = UUID.fromString("10000000-0000-4000-8000-000000000001")
        val ownerId = UUID.fromString("10000000-0000-4000-8000-000000000002")
        val unrelatedFullId = UUID.fromString("10000000-0000-4000-8000-000000000099")
        val unrelatedAgentId = UUID.fromString("10000000-0000-4000-8000-000000000098")

        session.scene.clear()
        session.scene.putForTest(
            SimObject(
                localId = 42L,
                fullId = selectedFullId,
                ownerId = ownerId,
                position = Vec3(100f, 110f, 25f),
            ),
        )
        session.scene.putForTest(
            SimObject(
                localId = 99L,
                fullId = unrelatedFullId,
                ownerId = unrelatedAgentId,
                position = Vec3(20f, 30f, 40f),
            ),
        )
        setSessionFlow(
            session,
            "_objectProperties",
            mapOf(
                selectedFullId to ObjectPropertiesInfo(
                    objectId = selectedFullId,
                    ownerId = ownerId,
                    name = "Selected Fountain",
                    description = "Initial description",
                ),
            ),
        )
        setSessionFlow(session, "_knownNames", mapOf(ownerId to "Alice Builder"))
        setSessionFlow(session, "_taskInventoryStates", emptyMap<UUID, TaskInventoryLoadState>())

        selectionState.selectObject(
            AreaSearchItem(
                localId = 42L,
                fullId = selectedFullId,
                name = "Selected Fountain",
                hoverText = null,
                ownerName = "Alice Builder",
                isAvatar = false,
                isAttachment = false,
                isScripted = true,
                isLight = false,
                worldPos = Vec3(100f, 110f, 25f),
                distanceMeters = 5.0f,
                description = "Initial description",
                creatorName = null,
                primCount = 1,
                landImpact = 2,
            ),
        )

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ObjectsDetailInspector(
                        host = app.host,
                        selectionState = selectionState,
                    )
                }
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_object_name").assertTextContains("Selected Fountain")
            val _ = composeRule.onNodeWithText("100, 110, 25").assertIsDisplayed()

            val baselineCount = currentRecomposeCount()

            // Unrelated objectProperties, knownNames, and taskInventoryStates updates must trigger 0 recompositions.
            setSessionFlow(
                session,
                "_objectProperties",
                session.objectProperties.value + (
                    unrelatedFullId to ObjectPropertiesInfo(
                        objectId = unrelatedFullId,
                        ownerId = unrelatedAgentId,
                        name = "Unrelated Tree",
                    )
                    ),
            )
            setSessionFlow(
                session,
                "_knownNames",
                session.knownNames.value + (unrelatedAgentId to "Unrelated Resident"),
            )
            setSessionFlow(
                session,
                "_taskInventoryStates",
                session.taskInventoryStates.value + (
                    unrelatedFullId to TaskInventoryLoadState.Loaded(
                        items = listOf(
                            TaskInventoryItem(
                                itemId = UUID.randomUUID(),
                                parentId = unrelatedFullId,
                                assetId = UUID.randomUUID(),
                                name = "UnrelatedScript",
                                description = "",
                                assetType = 10,
                                invType = 10,
                            ),
                        ),
                    )
                    ),
            )
            composeRule.waitForIdle()
            assertEquals(
                "Unrelated objectProperties, knownNames, and taskInventoryStates must trigger 0 recompositions",
                baselineCount,
                currentRecomposeCount(),
            )

            // Moving an unrelated object bumps scene.version without bumping structuralRevision.
            // Advancing past AREA_SEARCH_FALLBACK_POLL_MS must still trigger 0 recompositions.
            val versionBefore = session.scene.version
            applyMotionOnlyUpdate(session.scene, localId = 99L, newPosition = Vec3(25f, 35f, 45f))
            assertTrue("Expected scene.version to advance on unrelated motion", session.scene.version > versionBefore)
            composeRule.mainClock.advanceTimeBy(AREA_SEARCH_FALLBACK_POLL_MS + 100L)
            composeRule.waitForIdle()
            assertEquals(
                "Unrelated motion updating scene.version must trigger 0 recompositions in ObjectsDetailInspector",
                baselineCount,
                currentRecomposeCount(),
            )

            // Updating taskInventoryStates for the selected object must recompose and display the script.
            setSessionFlow(
                session,
                "_taskInventoryStates",
                session.taskInventoryStates.value + (
                    selectedFullId to TaskInventoryLoadState.Loaded(
                        items = listOf(
                            TaskInventoryItem(
                                itemId = UUID.randomUUID(),
                                parentId = selectedFullId,
                                assetId = UUID.randomUUID(),
                                name = "FountainController.lsl",
                                description = "",
                                assetType = 10,
                                invType = 10,
                            ),
                        ),
                    )
                    ),
            )
            composeRule.waitForIdle()
            assertTrue(
                "Selected object's taskInventoryStates update must trigger recomposition",
                currentRecomposeCount() > baselineCount,
            )

            val countBeforeSelectedMotion = currentRecomposeCount()
            // Moving the selected object itself must be picked up on the next poll tick.
            applyMotionOnlyUpdate(session.scene, localId = 42L, newPosition = Vec3(145f, 160f, 32f))
            composeRule.mainClock.advanceTimeBy(AREA_SEARCH_FALLBACK_POLL_MS + 100L)
            composeRule.waitForIdle()
            assertTrue(
                "Selected object motion must trigger recomposition on poll tick",
                currentRecomposeCount() > countBeforeSelectedMotion,
            )
            val _ = composeRule.onNodeWithText("145, 160, 32").assertIsDisplayed()
        } finally {
            setSessionFlow(session, "_objectProperties", emptyMap<UUID, ObjectPropertiesInfo>())
            setSessionFlow(session, "_knownNames", emptyMap<UUID, String>())
            setSessionFlow(session, "_taskInventoryStates", emptyMap<UUID, TaskInventoryLoadState>())
            session.scene.clear()
            detachTestCircuit(session, circuitScope, circuit)
        }
    }

    @Test
    fun objectDetailsDialogIgnoresUnrelatedMetadataAndUpdatesOnInspectedLinksetChanges() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val (circuitScope, circuit) = attachTestCircuit(session)
        val rootId = UUID.fromString("20000000-0000-4000-8000-000000000001")
        val childId = UUID.fromString("20000000-0000-4000-8000-000000000002")
        val ownerId = UUID.fromString("20000000-0000-4000-8000-000000000003")
        val unrelatedId = UUID.fromString("20000000-0000-4000-8000-000000000099")
        val unrelatedGroupId = UUID.fromString("20000000-0000-4000-8000-000000000098")

        val rootPrim = SimObject(
            localId = 100L,
            fullId = rootId,
            parentId = 0L,
            ownerId = ownerId,
            position = Vec3(128f, 128f, 25f),
        )
        val childPrim = SimObject(
            localId = 101L,
            fullId = childId,
            parentId = rootPrim.localId,
            ownerId = ownerId,
            position = Vec3(0f, 0f, 1f),
        )
        session.scene.clear()
        session.scene.putForTest(rootPrim)
        session.scene.putForTest(childPrim)
        setSessionFlow(
            session,
            "_objectProperties",
            mapOf(
                rootId to ObjectPropertiesInfo(objectId = rootId, ownerId = ownerId, name = "Harbor Lantern"),
            ),
        )
        setSessionFlow(session, "_knownNames", mapOf(ownerId to "Captain Mae"))
        setKnownGroupNames(session, emptyMap())

        val hit = PickHit(
            obj = rootPrim,
            distance = 4.0f,
            worldPoint = Vec3(128f, 128f, 25f),
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = rootId,
        )

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ObjectDetailsDialog(
                        host = app.host,
                        hit = hit,
                        onDismiss = {},
                    )
                }
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText("Harbor Lantern").assertIsDisplayed()

            val baselineCount = currentRecomposeCount()

            // Mutating unrelated keys across objectProperties, knownNames, and knownGroupNames must cause 0 recompositions.
            setSessionFlow(
                session,
                "_objectProperties",
                session.objectProperties.value + (
                    unrelatedId to ObjectPropertiesInfo(objectId = unrelatedId, name = "Unrelated Crate")
                    ),
            )
            setSessionFlow(
                session,
                "_knownNames",
                session.knownNames.value + (unrelatedId to "Unrelated Avatar"),
            )
            setKnownGroupNames(
                session,
                mapOf(unrelatedGroupId to "Unrelated Group"),
            )
            composeRule.waitForIdle()
            assertEquals(
                "Unrelated objectProperties, knownNames, and knownGroupNames must trigger 0 recompositions in ObjectDetailsDialog",
                baselineCount,
                currentRecomposeCount(),
            )

            // Updating a linkset child prim's metadata must recompose the dialog.
            setSessionFlow(
                session,
                "_objectProperties",
                session.objectProperties.value + (
                    childId to ObjectPropertiesInfo(objectId = childId, ownerId = ownerId, name = "Lantern Glass")
                    ),
            )
            composeRule.waitForIdle()
            assertTrue(
                "Inspected linkset member update must trigger recomposition in ObjectDetailsDialog",
                currentRecomposeCount() > baselineCount,
            )
        } finally {
            setSessionFlow(session, "_objectProperties", emptyMap<UUID, ObjectPropertiesInfo>())
            setSessionFlow(session, "_knownNames", emptyMap<UUID, String>())
            setKnownGroupNames(session, emptyMap())
            session.scene.clear()
            detachTestCircuit(session, circuitScope, circuit)
        }
    }

    @Test
    fun worldActionSheetScopesRootAndDefersLinksetSubscriptionsUntilDetailsExpanded() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val selfId = UUID.fromString("30000000-0000-4000-8000-000000000001")
        val (circuitScope, circuit) = attachTestCircuit(session, selfId = selfId)
        val rootId = UUID.fromString("30000000-0000-4000-8000-000000000002")
        val tappedChildId = UUID.fromString("30000000-0000-4000-8000-000000000003")
        val siblingChildId = UUID.fromString("30000000-0000-4000-8000-000000000004")
        val unrelatedId = UUID.fromString("30000000-0000-4000-8000-000000000099")
        val unrelatedGroupId = UUID.fromString("30000000-0000-4000-8000-000000000098")

        val rootPrim = SimObject(
            localId = 200L,
            fullId = rootId,
            parentId = 0L,
            ownerId = selfId,
            position = Vec3(128f, 128f, 25f),
        )
        val tappedChild = SimObject(
            localId = 201L,
            fullId = tappedChildId,
            parentId = rootPrim.localId,
            ownerId = selfId,
            position = Vec3(0f, 0f, 0.5f),
        )
        val siblingChild = SimObject(
            localId = 202L,
            fullId = siblingChildId,
            parentId = rootPrim.localId,
            ownerId = selfId,
            position = Vec3(0f, 0f, 1.0f),
        )
        session.scene.clear()
        session.scene.putForTest(rootPrim)
        session.scene.putForTest(tappedChild)
        session.scene.putForTest(siblingChild)
        setSessionFlow(
            session,
            "_objectProperties",
            mapOf(
                rootId to ObjectPropertiesInfo(objectId = rootId, ownerId = selfId, name = "Workshop Table"),
                tappedChildId to ObjectPropertiesInfo(objectId = tappedChildId, ownerId = selfId, name = "Table Drawer"),
            ),
        )
        setSessionFlow(session, "_knownNames", mapOf(selfId to "Resident Maker"))
        setKnownGroupNames(session, emptyMap())

        val childHit = PickHit(
            obj = tappedChild,
            distance = 3.0f,
            worldPoint = Vec3(128f, 128f, 25.5f),
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = tappedChildId,
        )

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    WorldActionSheet(
                        host = app.host,
                        hit = childHit,
                        avatarComplexity = null,
                        onFocusCamera = {},
                        onDismiss = {},
                    )
                }
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText("Table Drawer").assertIsDisplayed()

            val collapsedBaseline = currentRecomposeCount()

            // Unrelated metadata AND sibling linkset child metadata must cause 0 recompositions while Details is collapsed.
            setSessionFlow(
                session,
                "_objectProperties",
                session.objectProperties.value + mapOf(
                    unrelatedId to ObjectPropertiesInfo(objectId = unrelatedId, name = "Distant Rock"),
                    siblingChildId to ObjectPropertiesInfo(objectId = siblingChildId, ownerId = selfId, name = "Table Leg"),
                ),
            )
            setSessionFlow(
                session,
                "_knownNames",
                session.knownNames.value + (unrelatedId to "Distant Resident"),
            )
            setKnownGroupNames(
                session,
                mapOf(unrelatedGroupId to "Distant Group"),
            )
            composeRule.waitForIdle()
            assertEquals(
                "Collapsed WorldActionSheet must trigger 0 recompositions for unrelated or non-root sibling metadata",
                collapsedBaseline,
                currentRecomposeCount(),
            )

            // Expand Details accordion: linkset subscriptions become active inside WorldActionObjectDetailsSection.
            val detailsAccordion = composeRule.onNodeWithTag("world_action_accordion_details")
            val _ = detailsAccordion.performScrollTo().assertIsDisplayed()
            val _ = detailsAccordion.performClick()
            composeRule.waitForIdle()

            val expandedBaseline = currentRecomposeCount()

            // Unrelated updates must still trigger 0 recompositions while Details is expanded.
            val anotherUnrelatedId = UUID.fromString("30000000-0000-4000-8000-000000000097")
            setSessionFlow(
                session,
                "_objectProperties",
                session.objectProperties.value + (
                    anotherUnrelatedId to ObjectPropertiesInfo(objectId = anotherUnrelatedId, name = "Another Rock")
                    ),
            )
            setSessionFlow(
                session,
                "_knownNames",
                session.knownNames.value + (anotherUnrelatedId to "Another Resident"),
            )
            setKnownGroupNames(
                session,
                session.knownGroupNames.value + (anotherUnrelatedId to "Another Group"),
            )
            composeRule.waitForIdle()
            assertEquals(
                "Expanded WorldActionObjectDetailsSection must trigger 0 recompositions on unrelated metadata",
                expandedBaseline,
                currentRecomposeCount(),
            )

            // Updating the sibling linkset prim while Details is expanded must trigger recomposition.
            setSessionFlow(
                session,
                "_objectProperties",
                session.objectProperties.value + (
                    siblingChildId to ObjectPropertiesInfo(objectId = siblingChildId, ownerId = selfId, name = "Renamed Table Leg")
                    ),
            )
            composeRule.waitForIdle()
            assertTrue(
                "Expanded WorldActionObjectDetailsSection must react to linkset member metadata updates",
                currentRecomposeCount() > expandedBaseline,
            )
        } finally {
            setSessionFlow(session, "_objectProperties", emptyMap<UUID, ObjectPropertiesInfo>())
            setSessionFlow(session, "_knownNames", emptyMap<UUID, String>())
            setKnownGroupNames(session, emptyMap())
            session.scene.clear()
            detachTestCircuit(session, circuitScope, circuit)
        }
    }

    @Test
    fun rememberLinksetInspectorPartsSkipsRebuildOnUnrelatedMetadata() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val rootId = UUID.fromString("40000000-0000-4000-8000-000000000001")
        val childId = UUID.fromString("40000000-0000-4000-8000-000000000002")
        val unrelatedId = UUID.fromString("40000000-0000-4000-8000-000000000099")
        val rootPrim = SimObject(localId = 300L, fullId = rootId, parentId = 0L, position = Vec3.ZERO)
        val childPrim = SimObject(localId = 301L, fullId = childId, parentId = rootPrim.localId, position = Vec3.ZERO)

        session.scene.clear()
        session.scene.putForTest(rootPrim)
        session.scene.putForTest(childPrim)
        setSessionFlow(
            session,
            "_objectProperties",
            mapOf(rootId to ObjectPropertiesInfo(objectId = rootId, name = "Root")),
        )
        setSessionFlow(session, "_knownNames", emptyMap<UUID, String>())
        setKnownGroupNames(session, emptyMap())

        var linksetBuilderRuns = 0
        var lastPartNames: List<String> = emptyList()

        try {
            composeRule.setContent {
                val members = remember(rootPrim) { session.scene.linksetMembers(rootPrim) }
                val ids = remember(rootId, members) { collectInspectedObjectIds(rootId, members) }
                val scopedProps by rememberScopedMapState(session.objectProperties, ids)
                val scopedNames by rememberScopedMapState(session.knownNames, ids)
                val scopedGroups by rememberScopedMapState(session.knownGroupNames, emptySet())
                val parts = rememberLinksetInspectorParts(
                    session = session,
                    liveObj = rootPrim,
                    isAvatar = false,
                    propsMap = scopedProps,
                    knownNames = scopedNames,
                    knownGroupNames = scopedGroups,
                    unnamedLabel = "Unnamed",
                )
                remember(parts) {
                    linksetBuilderRuns++
                    lastPartNames = parts.map { it.name }
                }
            }
            composeRule.waitForIdle()
            assertEquals(1, linksetBuilderRuns)
            assertEquals(listOf("Root", "Unnamed"), lastPartNames)

            setSessionFlow(
                session,
                "_objectProperties",
                session.objectProperties.value + (
                    unrelatedId to ObjectPropertiesInfo(objectId = unrelatedId, name = "Unrelated")
                    ),
            )
            setSessionFlow(session, "_knownNames", mapOf(unrelatedId to "Unrelated Name"))
            setKnownGroupNames(session, mapOf(unrelatedId to "Unrelated Group"))
            composeRule.waitForIdle()
            assertEquals(
                "rememberLinksetInspectorParts must run 0 extra times for unrelated metadata",
                1,
                linksetBuilderRuns,
            )

            setSessionFlow(
                session,
                "_objectProperties",
                session.objectProperties.value + (
                    childId to ObjectPropertiesInfo(objectId = childId, name = "Child")
                    ),
            )
            composeRule.waitForIdle()
            assertEquals(2, linksetBuilderRuns)
            assertEquals(listOf("Root", "Child"), lastPartNames)
        } finally {
            setSessionFlow(session, "_objectProperties", emptyMap<UUID, ObjectPropertiesInfo>())
            setSessionFlow(session, "_knownNames", emptyMap<UUID, String>())
            setKnownGroupNames(session, emptyMap())
            session.scene.clear()
        }
    }
}
