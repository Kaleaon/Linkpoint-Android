package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.core.scene.LinksetRules
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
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
import org.robolectric.annotation.GraphicsMode
import java.net.InetSocketAddress
import java.util.Locale
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BuildStudioLinksetOutlinerComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var activeCircuit: Circuit? = null

    @After
    fun tearDown() {
        activeCircuit?.close()
        activeCircuit = null
        testScope.cancel()
    }

    @Suppress("UNCHECKED_CAST")
    private fun configureConnectedSession(
        session: ViewerSession,
        props: Map<UUID, ObjectPropertiesInfo> = emptyMap(),
    ) {
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        val stateFlow = stateField.get(session) as MutableStateFlow<ConnectionState>
        stateFlow.value = ConnectionState.CONNECTED

        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, UUID.randomUUID())

        val sessionField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
        sessionField.isAccessible = true
        sessionField.set(session, UUID.randomUUID())

        if (props.isNotEmpty()) {
            val propsField = ViewerSession::class.java.getDeclaredField("_objectProperties")
            propsField.isAccessible = true
            val propsFlow = propsField.get(session) as MutableStateFlow<Map<UUID, ObjectPropertiesInfo>>
            propsFlow.value = props
        }

        val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
        circuitField.isAccessible = true
        activeCircuit?.close()
        activeCircuit = Circuit(
            scope = testScope,
            remote = InetSocketAddress("127.0.0.1", 9000),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        circuitField.set(session, activeCircuit)
    }

    private fun prim(
        localId: Long,
        parentId: Long = 0L,
        position: Vec3 = Vec3(128f, 64f, 22f),
        updateFlags: Long = 0L,
    ): SimObject = SimObject(
        localId = localId,
        fullId = UUID(0L, localId),
        parentId = parentId,
        position = position,
        scale = Vec3(1f, 1f, 1f),
        rotation = Quat.IDENTITY,
        updateFlags = updateFlags,
    )

    @Test
    fun liveBuildStudioOutlinerStartsCollapsedFiltersSelectsChildEnablesEditLinkedAndFocuses() {
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.ENGLISH)
            val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
            val root = prim(localId = 400L, position = Vec3(100f, 50f, 25f))
            val door = prim(localId = 401L, parentId = 400L, position = Vec3(1f, 0f, 0f), updateFlags = 0x00000004L)
            val window = prim(localId = 402L, parentId = 400L, position = Vec3(0f, 2f, 1f))
            val lockedBeam = prim(localId = 403L, parentId = 400L, position = Vec3(0f, 0f, 3f))
            val rootId = requireNotNull(root.fullId)
            val doorId = requireNotNull(door.fullId)
            val windowId = requireNotNull(window.fullId)
            val lockedBeamId = requireNotNull(lockedBeam.fullId)

            val lockedMask = InventoryPermissions.PERM_ALL and ObjectPermissionsLogic.PERM_MOVE.inv()
            configureConnectedSession(
                app.host.session,
                props = mapOf(
                    rootId to ObjectPropertiesInfo(objectId = rootId, name = "Main Cabin", ownerMask = InventoryPermissions.PERM_ALL),
                    doorId to ObjectPropertiesInfo(objectId = doorId, name = "Front Door", ownerMask = InventoryPermissions.PERM_ALL),
                    windowId to ObjectPropertiesInfo(objectId = windowId, name = "Window Frame", ownerMask = InventoryPermissions.PERM_ALL),
                    lockedBeamId to ObjectPropertiesInfo(objectId = lockedBeamId, name = "Roof Beam", ownerMask = lockedMask),
                ),
            )
            app.host.session.scene.putForTest(root)
            app.host.session.scene.putForTest(door)
            app.host.session.scene.putForTest(window)
            app.host.session.scene.putForTest(lockedBeam)

            var editLinked by mutableStateOf(false)
            var activeObj by mutableStateOf(root)
            var lastFocused: CameraFocusTarget? = null

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BuildStudioSheet(
                        host = app.host,
                        selectedObject = activeObj,
                        initialTab = BuildStudioTab.TEXTURE,
                        editLinkedEnabled = editLinked,
                        onToggleEditLinked = { editLinked = it },
                        onSelectObject = { activeObj = it },
                        onFocusCamera = { lastFocused = it },
                        onClose = {},
                    )
                }
            }

            // Starts collapsed by default, displays active prim name and role badge
            val _ = composeRule.onNodeWithTag("build_edit_linked_badge")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .assertTextContains("Main Cabin")
            composeRule.onNodeWithTag("build_linkset_outliner").assertDoesNotExist()

            // Expand outliner
            val _ = composeRule.onNodeWithTag("build_edit_linked_badge").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("build_linkset_outliner").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("build_linkset_outliner_filter_all").assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("build_linkset_outliner_filter_scripted").assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("build_linkset_outliner_filter_locked").assertHeightIsAtLeast(48.dp)

            // Filter Scripted -> only Front Door visible
            val _ = composeRule.onNodeWithTag("build_linkset_outliner_filter_scripted").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("build_linkset_outliner_row_401").assertIsDisplayed()
            composeRule.onNodeWithTag("build_linkset_outliner_row_402").assertDoesNotExist()

            // Filter Locked -> only Roof Beam visible, and delink button hidden on locked child
            val _ = composeRule.onNodeWithTag("build_linkset_outliner_filter_locked").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("build_linkset_outliner_row_403").assertIsDisplayed()
            composeRule.onNodeWithTag("build_linkset_outliner_delink_403").assertDoesNotExist()

            // Switch back to All and search "Window"
            val _ = composeRule.onNodeWithTag("build_linkset_outliner_filter_all").performClick()
            composeRule.onNodeWithTag("build_linkset_outliner_search").performTextInput("Window")
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("build_linkset_outliner_row_402").assertIsDisplayed()
            composeRule.onNodeWithTag("build_linkset_outliner_row_401").assertDoesNotExist()

            // Tap Window Frame -> enables Edit linked, selects child, updates summary
            val _ = composeRule.onNodeWithTag("build_linkset_outliner_row_402").performClick()
            composeRule.waitForIdle()
            assertTrue(editLinked)
            assertEquals(402L, activeObj.localId)
            val _ = composeRule.onNodeWithTag("build_edit_linked_badge")
                .assertTextContains("Window Frame")
                .assertTextContains("Child 3 of 4")

            // Tap Focus button on Window Frame -> emits CameraFocusTarget with world position
            val focusBtn = composeRule.onNodeWithTag("build_linkset_outliner_focus_402")
            val _ = focusBtn.assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
            composeRule.waitForIdle()
            assertNotNull(lastFocused)
            assertEquals(402L, lastFocused?.localId)
            assertEquals("Window Frame", lastFocused?.displayName)

            // Tap Delink -> shows confirmation dialog, confirms delink
            val delinkBtn = composeRule.onNodeWithTag("build_linkset_outliner_delink_402")
            val _ = delinkBtn.assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("build_linkset_outliner_delink_confirm").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun outlinerRenders255PartLinksetSmoothlyAndBatchesVisiblePropertyRequestsOnly() {
        val parts = (1..LinksetRules.MAX_LINKSET_PRIMS).map { index ->
            val localId = 2000L + index
            val fullId = UUID(0L, localId)
            val item = LinksetPartInspectorItem(
                linkIndex = index,
                localId = localId,
                fullId = fullId,
                isRoot = index == 1,
                name = "#$localId",
                description = "",
                creatorId = null,
                creatorName = "—",
                ownerId = null,
                ownerName = "—",
                creationDate = 0L,
                isScripted = index % 10 == 0,
                propertiesLoaded = false,
            )
            BuildStudioOutlinerPart(
                localId = localId,
                fullId = fullId,
                linkIndex = index,
                isRoot = index == 1,
                isChildInLinkset = index > 1,
                groupRootLocalId = 2001L,
                groupSize = LinksetRules.MAX_LINKSET_PRIMS,
                name = "#$localId",
                isScripted = item.isScripted,
                isLocked = false,
                propertiesLoaded = false,
                inspectorItem = item,
            )
        }
        val requestedBatches = mutableListOf<List<LinksetPartInspectorItem>>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BuildStudioLinksetOutliner(
                    outlinerKey = 2001L,
                    parts = parts,
                    selectedLocalIds = setOf(2001L),
                    canDelink = true,
                    onSelectPart = {},
                    onFocusPart = {},
                    onDelinkPart = {},
                    onRequestVisiblePartProperties = { visible ->
                        requestedBatches += visible
                    },
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_linkset_outliner_list").assertIsDisplayed()
        assertTrue("Expected visible property request batch", requestedBatches.isNotEmpty())
        val requestedIds = requestedBatches.flatten().map { it.localId }.distinct()
        assertTrue(
            "Expected lazy visible-only batch (< 255), got ${requestedIds.size}",
            requestedIds.size in 1..20,
        )
    }

    @Test
    fun offlineBuildStudioOutlinerGroupsLinksetsFocusesAndDelinksChildPrim() {
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.ENGLISH)
            val state = OfflineBuildStudioState()
            val chairRoot = state.createPrim(preset = OfflinePrimShapePreset.BOX, position = Vec3(128f, 128f, 22f))
            val chairLeg = state.createPrim(preset = OfflinePrimShapePreset.CYLINDER, position = Vec3(129f, 128f, 22f))
            val lamp = state.createPrim(preset = OfflinePrimShapePreset.SPHERE, position = Vec3(132f, 128f, 22f))

            val backend = OfflineSceneBuildBackend(state)
            assertTrue(backend.renameObject(chairRoot.localId, "Oak Chair", "", onError = {}))
            assertTrue(backend.renameObject(chairLeg.localId, "Front Leg", "", onError = {}))
            assertTrue(backend.renameObject(lamp.localId, "Desk Lamp", "", onError = {}))
            assertTrue(backend.linkObjects(listOf(chairLeg.localId, chairRoot.localId), onError = {}))
            state.selectPrim(chairRoot.localId)
            assertFalse(state.editLinkedEnabled)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OfflineBuildStudioScreen(state = state)
                }
            }

            // Starts collapsed by default
            val _ = composeRule.onNodeWithTag("offline_build_outliner_toggle")
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            composeRule.onNodeWithTag("build_linkset_outliner").assertDoesNotExist()

            // Expand outliner -> shows Oak Chair root, indented Front Leg child, and standalone Desk Lamp
            val _ = composeRule.onNodeWithTag("offline_build_outliner_toggle").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("build_linkset_outliner_list").performScrollTo()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("build_linkset_outliner_row_${chairRoot.localId}")
                .performScrollTo()
                .assertIsDisplayed()
                .assertTextContains("Oak Chair")
            val _ = composeRule.onNodeWithTag("build_linkset_outliner_row_${chairLeg.localId}")
                .performScrollTo()
                .assertIsDisplayed()
                .assertTextContains("Front Leg")
            val _ = composeRule.onNodeWithTag("build_linkset_outliner_row_${lamp.localId}")
                .performScrollTo()
                .assertIsDisplayed()
                .assertTextContains("Desk Lamp")

            // Tap Front Leg -> activates Edit linked and selects child prim
            val _ = composeRule.onNodeWithTag("build_linkset_outliner_row_${chairLeg.localId}")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            assertTrue(state.editLinkedEnabled)
            assertEquals(listOf(chairLeg.localId), state.selectedLocalIds)

            // Tap Focus Camera on Front Leg -> executes cleanly without changing selection
            val _ = composeRule.onNodeWithTag("build_linkset_outliner_focus_${chairLeg.localId}")
                .performScrollTo()
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()
            assertEquals(listOf(chairLeg.localId), state.selectedLocalIds)

            // Tap Delink on Front Leg -> confirm -> child becomes unlinked standalone prim
            val _ = composeRule.onNodeWithTag("build_linkset_outliner_delink_${chairLeg.localId}")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("build_linkset_outliner_delink_confirm").performClick()
            composeRule.waitForIdle()
            assertEquals(0L, state.scene.get(chairLeg.localId)?.parentId)
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun narrow320dpComfortableDensityKeepsPartNamesReadableAndBadgesUnclipped() {
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.ENGLISH)
            val comfortableLayout = LayoutPacks.ALL.first { it.densityProfile == DensityProfile.COMFORTABLE }
            val rootLocalId = 501L
            val childLocalId = 502L
            val rootFullId = UUID(0L, rootLocalId)
            val childFullId = UUID(0L, childLocalId)

            val parts = listOf(
                BuildStudioOutlinerPart(
                    localId = rootLocalId,
                    fullId = rootFullId,
                    linkIndex = 1,
                    isRoot = true,
                    isChildInLinkset = false,
                    groupRootLocalId = rootLocalId,
                    groupSize = 2,
                    name = "Observatory Dome Root",
                    isScripted = true,
                    isLocked = true,
                    propertiesLoaded = true,
                    inspectorItem = LinksetPartInspectorItem(
                        linkIndex = 1,
                        localId = rootLocalId,
                        fullId = rootFullId,
                        isRoot = true,
                        name = "Observatory Dome Root",
                        description = "",
                        creatorId = null,
                        creatorName = "—",
                        ownerId = null,
                        ownerName = "—",
                        creationDate = 0L,
                        isScripted = true,
                        propertiesLoaded = true,
                    ),
                ),
                BuildStudioOutlinerPart(
                    localId = childLocalId,
                    fullId = childFullId,
                    linkIndex = 2,
                    isRoot = false,
                    isChildInLinkset = true,
                    groupRootLocalId = rootLocalId,
                    groupSize = 2,
                    name = "Motorized Hatch Panel",
                    isScripted = true,
                    isLocked = false,
                    propertiesLoaded = true,
                    inspectorItem = LinksetPartInspectorItem(
                        linkIndex = 2,
                        localId = childLocalId,
                        fullId = childFullId,
                        isRoot = false,
                        name = "Motorized Hatch Panel",
                        description = "",
                        creatorId = null,
                        creatorName = "—",
                        ownerId = null,
                        ownerName = "—",
                        creationDate = 0L,
                        isScripted = true,
                        propertiesLoaded = true,
                    ),
                ),
            )

            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = comfortableLayout,
                ) {
                    BuildStudioLinksetOutliner(
                        outlinerKey = "narrow_320dp_test",
                        parts = parts,
                        selectedLocalIds = setOf(rootLocalId),
                        canDelink = true,
                        showGroupCollapseToggles = true,
                        onSelectPart = {},
                        onFocusPart = {},
                        onDelinkPart = {},
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            }

            composeRule.waitForIdle()

            // Badged offline root row: Root + Scripted + Locked + group toggle + Focus
            val rootRowBounds = composeRule.onNodeWithTag("build_linkset_outliner_row_$rootLocalId")
                .assertIsDisplayed()
                .getBoundsInRoot()
            val _ = composeRule.onNodeWithTag("build_linkset_outliner_name_$rootLocalId", useUnmergedTree = true)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(64.dp)
            val rootBadgeTags = listOf(
                "build_linkset_outliner_badge_root_$rootLocalId",
                "build_linkset_outliner_badge_scripted_$rootLocalId",
                "build_linkset_outliner_badge_locked_$rootLocalId",
            )
            for (badgeTag in rootBadgeTags) {
                val badgeBounds = composeRule.onNodeWithTag(badgeTag, useUnmergedTree = true)
                    .assertIsDisplayed()
                    .getBoundsInRoot()
                assertTrue("Expected $badgeTag positive width, got ${badgeBounds.width}", badgeBounds.width > 0.dp)
                assertTrue("Expected $badgeTag positive height, got ${badgeBounds.height}", badgeBounds.height > 0.dp)
                assertTrue(
                    "Expected $badgeTag (${badgeBounds.left}..${badgeBounds.right}) within root row (${rootRowBounds.left}..${rootRowBounds.right})",
                    badgeBounds.left >= rootRowBounds.left && badgeBounds.right <= rootRowBounds.right,
                )
            }
            val _ = composeRule.onNodeWithTag("build_linkset_outliner_group_toggle_$rootLocalId")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("build_linkset_outliner_focus_$rootLocalId")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)

            // Unlocked scripted child row: Scripted + Focus + Delink
            val childRowBounds = composeRule.onNodeWithTag("build_linkset_outliner_row_$childLocalId")
                .assertIsDisplayed()
                .getBoundsInRoot()
            val _ = composeRule.onNodeWithTag("build_linkset_outliner_name_$childLocalId", useUnmergedTree = true)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(64.dp)
            val childBadgeBounds = composeRule.onNodeWithTag(
                "build_linkset_outliner_badge_scripted_$childLocalId",
                useUnmergedTree = true,
            )
                .assertIsDisplayed()
                .getBoundsInRoot()
            assertTrue("Expected child scripted badge positive width", childBadgeBounds.width > 0.dp)
            assertTrue("Expected child scripted badge positive height", childBadgeBounds.height > 0.dp)
            assertTrue(
                "Expected child scripted badge (${childBadgeBounds.left}..${childBadgeBounds.right}) within child row (${childRowBounds.left}..${childRowBounds.right})",
                childBadgeBounds.left >= childRowBounds.left && childBadgeBounds.right <= childRowBounds.right,
            )
            val _ = composeRule.onNodeWithTag("build_linkset_outliner_focus_$childLocalId")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("build_linkset_outliner_delink_$childLocalId")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    private fun collectDescendantTags(node: SemanticsNode): Set<String> {
        val tags = mutableSetOf<String>()
        fun walk(current: SemanticsNode) {
            for (child in current.children) {
                child.config.getOrNull(SemanticsProperties.TestTag)?.let { tags += it }
                walk(child)
            }
        }
        walk(node)
        return tags
    }

    private fun textLayoutResultFor(node: SemanticsNode): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        val action = requireNotNull(node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action) {
            "Expected GetTextLayoutResult semantics action on node"
        }
        assertTrue("Expected GetTextLayoutResult to succeed", action(results))
        assertTrue("Expected at least one TextLayoutResult", results.isNotEmpty())
        return results.first()
    }

    private fun sampleOutlinerPart(
        localId: Long,
        linkIndex: Int,
        name: String,
        isRoot: Boolean = linkIndex == 1,
        groupRootLocalId: Long = 901L,
        groupSize: Int = 2,
        isScripted: Boolean = false,
        isLocked: Boolean = false,
    ): BuildStudioOutlinerPart {
        val fullId = UUID(0L, localId)
        return BuildStudioOutlinerPart(
            localId = localId,
            fullId = fullId,
            linkIndex = linkIndex,
            isRoot = isRoot,
            isChildInLinkset = !isRoot,
            groupRootLocalId = groupRootLocalId,
            groupSize = groupSize,
            name = name,
            isScripted = isScripted,
            isLocked = isLocked,
            propertiesLoaded = true,
            inspectorItem = LinksetPartInspectorItem(
                linkIndex = linkIndex,
                localId = localId,
                fullId = fullId,
                isRoot = isRoot,
                name = name,
                description = "",
                creatorId = null,
                creatorName = "—",
                ownerId = null,
                ownerName = "—",
                creationDate = 0L,
                isScripted = isScripted,
                propertiesLoaded = true,
            ),
        )
    }

    @Test
    fun outlinerExposesUnnestedRowFocusButtonFilterGroupAndPoliteEmptySemantics() {
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.ENGLISH)
            val rootPart = sampleOutlinerPart(localId = 901L, linkIndex = 1, name = "Observatory Root", isRoot = true)
            val childPart = sampleOutlinerPart(localId = 902L, linkIndex = 2, name = "Sliding Shutter", isRoot = false)
            var selectedPartId: Long? = null
            var focusedPartId: Long? = null
            var delinkedPartId: Long? = null

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BuildStudioLinksetOutliner(
                        outlinerKey = "a11y_semantics_test",
                        parts = listOf(rootPart, childPart),
                        selectedLocalIds = setOf(rootPart.localId),
                        canDelink = true,
                        showGroupCollapseToggles = true,
                        onSelectPart = { selectedPartId = it.localId },
                        onFocusPart = { focusedPartId = it.localId },
                        onDelinkPart = { delinkedPartId = it.localId },
                    )
                }
            }
            composeRule.waitForIdle()

            // Filter chip FlowRow exposes SelectableGroup semantics (WCAG 1.3.1)
            val filtersNode = composeRule.onNodeWithTag("build_linkset_outliner_filters").fetchSemanticsNode()
            assertTrue(
                "Expected SelectableGroup semantics on filter chip FlowRow",
                SemanticsProperties.SelectableGroup in filtersNode.config,
            )

            // Root row: prim-info Column is a button with Selected=true and does NOT nest group toggle or Focus button
            val rootRowNode = composeRule.onNodeWithTag("build_linkset_outliner_row_901", useUnmergedTree = true)
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .fetchSemanticsNode()
            assertEquals(Role.Button, rootRowNode.config.getOrNull(SemanticsProperties.Role))
            assertEquals(true, rootRowNode.config.getOrNull(SemanticsProperties.Selected))
            assertNotNull(rootRowNode.config.getOrNull(SemanticsActions.OnClick))
            val rootDescendants = collectDescendantTags(rootRowNode)
            assertFalse("Group toggle must not be nested inside clickable row", "build_linkset_outliner_group_toggle_901" in rootDescendants)
            assertFalse("Focus button must not be nested inside clickable row", "build_linkset_outliner_focus_901" in rootDescendants)

            // Child row: prim-info Column does NOT nest Focus or Delink buttons
            val childRowNode = composeRule.onNodeWithTag("build_linkset_outliner_row_902", useUnmergedTree = true)
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .fetchSemanticsNode()
            assertEquals(Role.Button, childRowNode.config.getOrNull(SemanticsProperties.Role))
            assertEquals(false, childRowNode.config.getOrNull(SemanticsProperties.Selected))
            val childDescendants = collectDescendantTags(childRowNode)
            assertFalse("Focus button must not be nested inside child row", "build_linkset_outliner_focus_902" in childDescendants)
            assertFalse("Delink button must not be nested inside child row", "build_linkset_outliner_delink_902" in childDescendants)

            // Focus camera button on selected row is a standard Button (not a checked IconToggleButton)
            val focusSelectedNode = composeRule.onNodeWithTag("build_linkset_outliner_focus_901")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .fetchSemanticsNode()
            assertEquals(Role.Button, focusSelectedNode.config.getOrNull(SemanticsProperties.Role))
            assertNull(
                "Focus camera button must not expose ToggleableState when row is selected",
                focusSelectedNode.config.getOrNull(SemanticsProperties.ToggleableState),
            )

            // Sibling actions invoke their own callbacks independently
            val _ = composeRule.onNodeWithTag("build_linkset_outliner_focus_901").performClick()
            composeRule.waitForIdle()
            assertEquals(901L, focusedPartId)
            assertNull(selectedPartId)

            val _ = composeRule.onNodeWithTag("build_linkset_outliner_row_902").performClick()
            composeRule.waitForIdle()
            assertEquals(902L, selectedPartId)

            val _ = composeRule.onNodeWithTag("build_linkset_outliner_delink_902").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("build_linkset_outliner_delink_confirm").performClick()
            composeRule.waitForIdle()
            assertEquals(902L, delinkedPartId)

            // Empty search result exposes LiveRegionMode.Polite (WCAG 4.1.3)
            composeRule.onNodeWithTag("build_linkset_outliner_search").performTextInput("NoSuchPrim")
            composeRule.waitForIdle()
            val emptyNode = composeRule.onNodeWithTag("build_linkset_outliner_empty")
                .assertIsDisplayed()
                .fetchSemanticsNode()
            assertEquals(
                LiveRegionMode.Polite,
                emptyNode.config.getOrNull(SemanticsProperties.LiveRegion),
            )
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun offlineOutlinerToggleExposesLocalizedExpandedAndCollapsedStateDescription() {
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.ENGLISH)
            val state = OfflineBuildStudioState()
            val root = state.createPrim(preset = OfflinePrimShapePreset.BOX, position = Vec3(128f, 128f, 22f))
            val backend = OfflineSceneBuildBackend(state)
            assertTrue(backend.renameObject(root.localId, "Studio Workbench", "", onError = {}))
            state.selectPrim(root.localId)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OfflineBuildStudioLinksetOutlinerSection(
                        state = state,
                        prims = listOf(root),
                        onSelectPart = {},
                        onFocusPart = {},
                        onDelinkPart = {},
                    )
                }
            }
            composeRule.waitForIdle()

            val collapsedNode = composeRule.onNodeWithTag("offline_build_outliner_toggle")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .fetchSemanticsNode()
            assertEquals(Role.Button, collapsedNode.config.getOrNull(SemanticsProperties.Role))
            assertEquals("Collapsed", collapsedNode.config.getOrNull(SemanticsProperties.StateDescription))

            val _ = composeRule.onNodeWithTag("offline_build_outliner_toggle").performClick()
            composeRule.waitForIdle()

            val expandedNode = composeRule.onNodeWithTag("offline_build_outliner_toggle")
                .assertIsDisplayed()
                .fetchSemanticsNode()
            assertEquals(Role.Button, expandedNode.config.getOrNull(SemanticsProperties.Role))
            assertEquals("Expanded", expandedNode.config.getOrNull(SemanticsProperties.StateDescription))
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun fontScale2xWrapsLongNamesAndSummaryWithoutClippingAndScalesListHeight() {
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.ENGLISH)
            val state = OfflineBuildStudioState()
            val longPrims = (1..6).map { index ->
                val prim = state.createPrim(
                    preset = OfflinePrimShapePreset.BOX,
                    position = Vec3(128f + index, 128f, 22f),
                )
                val backend = OfflineSceneBuildBackend(state)
                assertTrue(
                    backend.renameObject(
                        prim.localId,
                        "Observatory Equatorial Mount Assembly Section $index",
                        "",
                        onError = {},
                    ),
                )
                prim
            }
            state.selectPrim(longPrims.first().localId)

            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        OfflineBuildStudioLinksetOutlinerSection(
                            state = state,
                            prims = longPrims,
                            onSelectPart = {},
                            onFocusPart = {},
                            onDelinkPart = {},
                            modifier = Modifier.width(320.dp),
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            // Offline summary text wraps cleanly without visual overflow at 2.0f font scale
            val toggleNode = composeRule.onNodeWithTag("offline_build_outliner_toggle", useUnmergedTree = true)
                .assertIsDisplayed()
                .fetchSemanticsNode()
            val summaryTextNode = toggleNode.children.first { child ->
                child.config.getOrNull(SemanticsActions.GetTextLayoutResult) != null
            }
            val summaryLayout = textLayoutResultFor(summaryTextNode)
            assertEquals(Int.MAX_VALUE, summaryLayout.layoutInput.maxLines)
            assertFalse(
                "Summary text '${summaryLayout.layoutInput.text}' must not clip at 2.0f font scale",
                summaryLayout.hasVisualOverflow,
            )

            // Expand outliner and verify long prim name wraps without visual overflow and list scales > 220.dp
            val _ = composeRule.onNodeWithTag("offline_build_outliner_toggle").performClick()
            composeRule.waitForIdle()

            val firstNameNode = composeRule.onNodeWithTag(
                "build_linkset_outliner_name_${longPrims.first().localId}",
                useUnmergedTree = true,
            )
                .assertIsDisplayed()
                .fetchSemanticsNode()
            val nameLayout = textLayoutResultFor(firstNameNode)
            assertEquals(Int.MAX_VALUE, nameLayout.layoutInput.maxLines)
            assertFalse(
                "Part name '${nameLayout.layoutInput.text}' must not clip at 2.0f font scale",
                nameLayout.hasVisualOverflow,
            )

            val listBounds = composeRule.onNodeWithTag("build_linkset_outliner_list")
                .assertIsDisplayed()
                .getBoundsInRoot()
            assertTrue(
                "Expected outliner LazyColumn height (${listBounds.height}) to scale beyond 220.dp at 2.0f font scale",
                listBounds.height > 220.dp,
            )
        } finally {
            Locale.setDefault(previousLocale)
        }
    }
}
