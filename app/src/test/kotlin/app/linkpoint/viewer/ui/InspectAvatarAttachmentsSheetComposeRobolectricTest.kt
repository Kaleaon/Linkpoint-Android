package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.AttachmentPoints
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.AttachmentComplexity
import app.linkpoint.core.scene.AvatarComplexity
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarComplexitySeverity
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Behavioral Robolectric Compose & unit tests for [InspectAvatarAttachmentsSheet],
 * [WorldActionSheet] avatar Inspect Attachments chip, and [WorldRadialPieMenu] avatar INSPECT routing.
 */
@RunWith(RobolectricTestRunner::class)
class InspectAvatarAttachmentsSheetComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun tearDown() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.session.scene.clear()
        setSessionObjectProperties(app.host.session, emptyMap())
        setSessionKnownNames(app.host.session, emptyMap())
        val blacklistIds = app.host.assetBlacklist.value.allIds.toList()
        for (id in blacklistIds) {
            val _ = app.host.removeFromAssetBlacklist(id)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionObjectProperties(
        session: ViewerSession,
        props: Map<UUID, ObjectInspectInfo>,
    ) {
        val field = ViewerSession::class.java.getDeclaredField("_objectProperties")
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<Map<UUID, ObjectInspectInfo>>
        flow.value = props
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionKnownNames(
        session: ViewerSession,
        names: Map<UUID, String>,
    ) {
        val field = ViewerSession::class.java.getDeclaredField("_knownNames")
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<Map<UUID, String>>
        flow.value = names
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionSelfIdAndState(
        session: ViewerSession,
        selfId: UUID,
        state: ConnectionState = ConnectionState.CONNECTED,
    ) {
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        val stateFlow = stateField.get(session) as MutableStateFlow<ConnectionState>
        stateFlow.value = state

        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, selfId)
    }

    @Test
    fun resolveInspectedAttachmentsCombinesReportAndSceneRootAndExcludesHudAndRespectsHideNames() {
        val avatarId = UUID.fromString("10000000-0000-4000-8000-000000000001")
        val hairFullId = UUID.fromString("20000000-0000-4000-8000-000000000002")
        val jacketFullId = UUID.fromString("30000000-0000-4000-8000-000000000003")
        val hudFullId = UUID.fromString("40000000-0000-4000-8000-000000000004")
        val creatorId = UUID.fromString("50000000-0000-4000-8000-000000000005")

        val scene = SceneStore()
        scene.putForTest(SimObject(localId = 100L, fullId = avatarId, pcode = 47))
        // Body attachment root from SceneStore only (not in report)
        scene.putForTest(
            SimObject(
                localId = 102L,
                fullId = jacketFullId,
                parentId = 100L,
                attachmentPoint = 9, // Spine
            ),
        )
        // HUD attachment should be excluded
        scene.putForTest(
            SimObject(
                localId = 103L,
                fullId = hudFullId,
                parentId = 100L,
                attachmentPoint = 31, // HUD Center 2
            ),
        )

        val report = AvatarComplexityReport(
            avatarId = avatarId,
            localId = 100L,
            score = 148_400,
            attachmentCount = 2,
            triangleEstimate = 63_300,
            isJellyDoll = false,
            attachments = listOf(
                AttachmentComplexity(
                    localId = 101L,
                    fullId = hairFullId,
                    displayName = "Luxe Waves Mesh Hair",
                    attachmentPoint = 2, // Skull
                    score = 42_800,
                    triangleEstimate = 38_400,
                    isMesh = true,
                ),
            ),
        )
        val propsMap = mapOf(
            hairFullId to ObjectInspectInfo(
                objectId = hairFullId,
                creatorId = creatorId,
                ownerId = avatarId,
                name = "Luxe Waves Mesh Hair",
                description = "Rigged bento hair with HUD colorizer",
            ),
        )
        val knownNames = mapOf(
            creatorId to "Velvet Atelier",
            avatarId to "Elena Vance",
        )

        val visible = resolveInspectedAttachments(
            avatarLocalId = 100L,
            report = report,
            scene = scene,
            propsMap = propsMap,
            propsLookup = { _, _ -> null },
            knownNames = knownNames,
            blacklistedIds = setOf(jacketFullId),
            hideNames = false,
            fallbackUnnamedLabel = "Unnamed object",
            hiddenResidentLabel = "Nearby resident",
        )
        assertEquals(2, visible.size)
        val hair = visible.first { it.localId == 101L }
        assertEquals("Skull", hair.attachmentPointLabel)
        assertEquals("Velvet Atelier", hair.creatorName)
        assertEquals("Elena Vance", hair.ownerName)
        assertEquals("Rigged bento hair with HUD colorizer", hair.description)
        assertFalse(hair.isDerendered)

        val jacket = visible.first { it.localId == 102L }
        assertEquals("Spine", jacket.attachmentPointLabel)
        assertTrue(jacket.isDerendered)

        // When hideNames is enabled, creator & owner names must be masked.
        val masked = resolveInspectedAttachments(
            avatarLocalId = 100L,
            report = report,
            scene = scene,
            propsMap = propsMap,
            propsLookup = { _, _ -> null },
            knownNames = knownNames,
            blacklistedIds = emptySet(),
            hideNames = true,
            fallbackUnnamedLabel = "Unnamed object",
            hiddenResidentLabel = "Nearby resident",
        )
        val maskedHair = masked.first { it.localId == 101L }
        assertEquals("Nearby resident", maskedHair.creatorName)
        assertEquals("Nearby resident", maskedHair.ownerName)
    }

    @Test
    fun filterSortAndPendingPropertySelectionDeduplicateRequests() {
        val itemA = InspectedAttachmentItem(
            localId = 1L,
            fullId = UUID.randomUUID(),
            attachmentPoint = 2,
            attachmentPointLabel = "Skull",
            score = 42_800,
            triangleEstimate = 38_400,
            isMesh = true,
            displayName = "Luxe Waves Mesh Hair",
            description = "Rigged hair",
            creatorId = UUID.randomUUID(),
            ownerId = UUID.randomUUID(),
            creatorName = "Velvet Atelier",
            ownerName = "Elena Vance",
            propertiesLoaded = true,
            isDerendered = false,
        )
        val itemB = InspectedAttachmentItem(
            localId = 2L,
            fullId = UUID.randomUUID(),
            attachmentPoint = 9,
            attachmentPointLabel = "Spine",
            score = 31_200,
            triangleEstimate = 24_900,
            isMesh = true,
            displayName = "Cyberpunk Neon Jacket",
            description = "",
            creatorId = null,
            ownerId = null,
            creatorName = "Kuro Works",
            ownerName = null,
            propertiesLoaded = false,
            isDerendered = false,
        )
        val itemC = InspectedAttachmentItem(
            localId = 3L,
            fullId = UUID.randomUUID(),
            attachmentPoint = 7,
            attachmentPointLabel = "Left Foot",
            score = 14_100,
            triangleEstimate = 11_300,
            isMesh = false,
            displayName = "Classic Leather Boots",
            description = "",
            creatorId = null,
            ownerId = null,
            creatorName = "Solstice Footwear",
            ownerName = null,
            propertiesLoaded = false,
            isDerendered = false,
        )
        val all = listOf(itemC, itemA, itemB)

        // Default Complexity sort: ARC descending
        assertEquals(
            listOf(1L, 2L, 3L),
            filterAndSortInspectedAttachments(all, "", InspectAttachmentSortMode.COMPLEXITY).map { it.localId },
        )
        // Name sort: alphabetical ascending
        assertEquals(
            listOf(3L, 2L, 1L),
            filterAndSortInspectedAttachments(all, "", InspectAttachmentSortMode.NAME).map { it.localId },
        )
        // Attach point sort: Left Foot, Skull, Spine
        assertEquals(
            listOf(3L, 1L, 2L),
            filterAndSortInspectedAttachments(all, "", InspectAttachmentSortMode.ATTACH_POINT).map { it.localId },
        )
        // Search by creator name
        assertEquals(
            listOf(2L),
            filterAndSortInspectedAttachments(all, "kuro", InspectAttachmentSortMode.COMPLEXITY).map { it.localId },
        )

        // Pending property request selection skips already-loaded (1L) and already-requested (2L)
        val byLocal = all.associateBy { it.localId }
        val pending = selectPendingObjectPropertyRequests(
            visibleLocalIds = listOf(1L, 2L, 3L),
            itemsByLocalId = byLocal,
            alreadyRequestedLocalIds = setOf(2L),
        )
        assertEquals(listOf(3L), pending.map { it.localId })
    }

    @Test
    fun worldActionSheetShowsInspectAttachmentsChipForOtherAvatarOnly() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val otherId = UUID.fromString("22222222-2222-4222-8222-222222222222")
        setSessionSelfIdAndState(app.host.session, selfId)

        var inspectCallbackArgs: Triple<UUID, Long, String>? = null
        var activeHit by mutableStateOf(
            PickHit(
                obj = SimObject(localId = 500L, fullId = otherId, pcode = 47),
                distance = 3f,
                worldPoint = Vec3(128f, 128f, 25f),
                localPoint = Vec3.ZERO,
                faceIndex = 0,
                uv = Vec3.ZERO,
                isAvatar = true,
                fullId = otherId,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldActionSheet(
                    host = app.host,
                    hit = activeHit,
                    avatarComplexity = null,
                    onFocusCamera = {},
                    onInspectAttachments = { id, localId, name ->
                        inspectCallbackArgs = Triple(id, localId, name)
                    },
                    onDismiss = {},
                )
            }
        }

        val inspectNode = composeRule.onNodeWithTag("world_action_inspect_attachments")
        val _ = inspectNode.assertIsDisplayed()
        val _ = inspectNode.assertHeightIsAtLeast(48.dp)
        val _ = inspectNode.performClick()
        composeRule.waitForIdle()
        assertEquals(otherId, inspectCallbackArgs?.first)
        assertEquals(500L, inspectCallbackArgs?.second)

        // Switching to self avatar must hide the Inspect Attachments chip.
        activeHit = activeHit.copy(
            obj = SimObject(localId = 501L, fullId = selfId, pcode = 47),
            fullId = selfId,
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_action_inspect_attachments").assertDoesNotExist()
    }

    @Test
    fun radialPieMenuInspectRoutesOtherAvatarToInspectAttachmentsDirectly() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val otherId = UUID.fromString("22222222-2222-4222-8222-222222222222")
        setSessionSelfIdAndState(app.host.session, selfId)

        var inspectedAvatar: Pair<UUID, Long>? = null
        var moreActionsOpened = 0
        val hit = PickHit(
            obj = SimObject(localId = 700L, fullId = otherId, pcode = 47),
            distance = 4f,
            worldPoint = Vec3(128f, 128f, 25f),
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = true,
            fullId = otherId,
            screenX = 200f,
            screenY = 400f,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(400.dp, 800.dp)) {
                    WorldRadialPieMenu(
                        host = app.host,
                        hit = hit,
                        onOpenMoreActions = { moreActionsOpened++ },
                        onOpenProfile = { _, _ -> },
                        onInspectAttachments = { id, localId, _ ->
                            inspectedAvatar = id to localId
                        },
                        onDismiss = {},
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("world_radial_slice_inspect").performClick()
        composeRule.waitForIdle()
        assertEquals(otherId to 700L, inspectedAvatar)
        assertEquals(0, moreActionsOpened)
    }

    @Test
    fun inspectAttachmentsContentRendersActionsTouchTargetsOfflineBannerSearchAndDerenderCallbacks() {
        val creatorId = UUID.fromString("50000000-0000-4000-8000-000000000005")
        val ownerId = UUID.fromString("60000000-0000-4000-8000-000000000006")
        val hairId = UUID.fromString("70000000-0000-4000-8000-000000000007")
        val jacketId = UUID.fromString("80000000-0000-4000-8000-000000000008")

        val items = listOf(
            InspectedAttachmentItem(
                localId = 101L,
                fullId = hairId,
                attachmentPoint = 2,
                attachmentPointLabel = "Skull",
                score = 42_800,
                triangleEstimate = 38_400,
                isMesh = true,
                displayName = "Luxe Waves Mesh Hair",
                description = "Rigged bento hair with HUD colorizer",
                creatorId = creatorId,
                ownerId = ownerId,
                creatorName = "Velvet Atelier",
                ownerName = "Elena Vance",
                propertiesLoaded = true,
                isDerendered = false,
            ),
            InspectedAttachmentItem(
                localId = 102L,
                fullId = jacketId,
                attachmentPoint = 9,
                attachmentPointLabel = "Spine",
                score = 31_200,
                triangleEstimate = 24_900,
                isMesh = true,
                displayName = "Cyberpunk Neon Jacket",
                description = "",
                creatorId = null,
                ownerId = ownerId,
                creatorName = "Kuro Works",
                ownerName = "Elena Vance",
                propertiesLoaded = true,
                isDerendered = false,
            ),
        )

        var searchQuery by mutableStateOf("")
        var sortMode by mutableStateOf(InspectAttachmentSortMode.COMPLEXITY)
        var expandedLocalId by mutableStateOf<Long?>(101L)
        val openedProfiles = mutableListOf<Pair<UUID, String>>()
        val tempDerendered = mutableListOf<UUID>()
        val blacklistRequested = mutableListOf<UUID>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InspectAvatarAttachmentsSheetContent(
                    avatarDisplayName = "Elena Vance",
                    totalArc = 148_400,
                    totalAttachmentCount = 18,
                    severity = AvatarComplexitySeverity.OVER_LIMIT,
                    isConnected = false,
                    searchQuery = searchQuery,
                    onSearchQueryChange = { searchQuery = it },
                    sortMode = sortMode,
                    onSelectSortMode = { sortMode = it },
                    items = filterAndSortInspectedAttachments(items, searchQuery, sortMode),
                    hasAnyAttachments = true,
                    expandedLocalId = expandedLocalId,
                    onToggleExpand = { id -> expandedLocalId = if (expandedLocalId == id) null else id },
                    onOpenProfile = { id, name -> openedProfiles += id to name },
                    onDerenderTemp = { item -> item.fullId?.let { tempDerendered += it } },
                    onRequestBlacklist = { item -> item.fullId?.let { blacklistRequested += it } },
                    onClose = {},
                )
            }
        }

        // Header summary, severity badge, and offline banner
        val _ = composeRule.onNodeWithTag("inspect_attachments_severity_badge").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("inspect_attachments_header_summary")
            .assertIsDisplayed()
            .assertTextContains("Elena Vance", substring = true)
        val _ = composeRule.onNodeWithTag("inspect_attachments_reconnecting_banner").assertIsDisplayed()

        // Sort chips have >= 48dp touch targets
        val _ = composeRule.onNodeWithTag("inspect_attachments_sort_complexity").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("inspect_attachments_sort_name").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("inspect_attachments_sort_attach_point").assertHeightIsAtLeast(48.dp)

        // Expanded card displays mesh badge, creator, description, and 48dp action buttons
        val _ = composeRule.onNodeWithTag("inspect_attachment_mesh_badge_101", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("inspect_attachment_creator_101")
            .assertTextContains("Velvet Atelier", substring = true)
        val _ = composeRule.onNodeWithTag("inspect_attachment_description_101")
            .assertTextContains("Rigged bento hair", substring = true)

        val creatorBtn = composeRule.onNodeWithTag("inspect_attachment_creator_profile_101")
        val _ = creatorBtn.assertIsEnabled().assertHeightIsAtLeast(48.dp).performClick()
        val ownerBtn = composeRule.onNodeWithTag("inspect_attachment_owner_profile_101")
        val _ = ownerBtn.assertIsEnabled().assertHeightIsAtLeast(48.dp).performClick()
        val derenderBtn = composeRule.onNodeWithTag("inspect_attachment_derender_temp_101")
        val _ = derenderBtn.assertIsEnabled().assertHeightIsAtLeast(48.dp).performClick()
        val blacklistBtn = composeRule.onNodeWithTag("inspect_attachment_blacklist_101")
        val _ = blacklistBtn.assertIsEnabled().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(creatorId to "Velvet Atelier", ownerId to "Elena Vance"), openedProfiles)
        assertEquals(listOf(hairId), tempDerendered)
        assertEquals(listOf(hairId), blacklistRequested)

        // Compact row quick-derender button works and meets 48dp target
        val quickDerender = composeRule.onNodeWithTag("inspect_attachment_quick_derender_102")
        val _ = quickDerender.assertIsEnabled().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(hairId, jacketId), tempDerendered)

        // Search filters down to the jacket only
        composeRule.onNodeWithTag("inspect_attachments_search").performTextInput("Cyberpunk")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inspect_attachment_card_101").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("inspect_attachment_card_102").assertIsDisplayed()
    }

    @Test
    fun blacklistConfirmationDialogInvokesDerenderPermanentWithObjectType() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val avatarId = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val hairId = UUID.fromString("90000000-0000-4000-8000-000000000009")
        setSessionSelfIdAndState(app.host.session, selfId, ConnectionState.DISCONNECTED)

        val report = AvatarComplexityReport(
            avatarId = avatarId,
            localId = 800L,
            score = 50_000,
            attachmentCount = 1,
            triangleEstimate = 20_000,
            isJellyDoll = false,
            attachments = listOf(
                AttachmentComplexity(
                    localId = 801L,
                    fullId = hairId,
                    displayName = "Heavy Wings",
                    attachmentPoint = 9,
                    score = 48_500,
                    triangleEstimate = 17_600,
                    isMesh = true,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InspectAvatarAttachmentsSheet(
                    host = app.host,
                    target = InspectAvatarAttachmentsTarget(
                        avatarId = avatarId,
                        avatarLocalId = 800L,
                        fallbackDisplayName = "Elena Vance",
                    ),
                    avatarComplexity = report,
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Tap Blacklist -> confirmation dialog appears before mutating blacklist
        val _ = composeRule.onNodeWithTag("inspect_attachment_blacklist_801").performClick()
        composeRule.waitForIdle()
        assertFalse(app.host.assetBlacklist.value.isPermanent(hairId))

        // Confirm blacklist -> permanent OBJECT blacklist entry is added
        val _ = composeRule.onNodeWithTag("inspect_attachments_blacklist_confirm").performClick()
        composeRule.waitForIdle()
        assertTrue(app.host.assetBlacklist.value.isPermanent(hairId))
        val entry = app.host.assetBlacklist.value.permanentEntries.first { it.id == hairId }
        assertEquals(AssetBlacklistType.OBJECT, entry.type)
        val _ = composeRule.onNodeWithTag("inspect_attachment_derender_temp_801").assertIsNotEnabled()
    }

    private fun dispatchImeInsets(view: View, imeBottomPx: Int) {
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeBottomPx))
            .build()
        val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
    }

    private fun rectsOverlap(a: DpRect, b: DpRect): Boolean {
        val horizontalOverlap = a.left < b.right && b.left < a.right
        val verticalOverlap = a.top < b.bottom && b.top < a.bottom
        return horizontalOverlap && verticalOverlap
    }

    private fun assertActionButtonsWithinViewportWithoutOverlap(
        localId: Long,
        viewportWidth: Dp,
        contextLabel: String,
    ) {
        val tags = listOf(
            "inspect_attachment_creator_profile_$localId",
            "inspect_attachment_owner_profile_$localId",
            "inspect_attachment_derender_temp_$localId",
            "inspect_attachment_blacklist_$localId",
        )
        val boundsByTag = linkedMapOf<String, DpRect>()
        for (tag in tags) {
            val _ = composeRule.onNodeWithTag("inspect_attachments_list")
                .performScrollToNode(hasTestTag(tag))
            composeRule.waitForIdle()
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            val bounds = node.getUnclippedBoundsInRoot()
            assertTrue(
                "Expected $tag left >= 0.dp ($contextLabel), actual=${bounds.left} ($bounds)",
                bounds.left >= -1.dp,
            )
            assertTrue(
                "Expected $tag right <= $viewportWidth ($contextLabel), actual=${bounds.right} ($bounds)",
                bounds.right <= viewportWidth + 1.dp,
            )
            boundsByTag[tag] = bounds
        }
        val entries = boundsByTag.entries.toList()
        for (i in entries.indices) {
            for (j in i + 1 until entries.size) {
                val (tagA, rectA) = entries[i]
                val (tagB, rectB) = entries[j]
                assertFalse(
                    "Expected $tagA ($rectA) and $tagB ($rectB) not to overlap ($contextLabel)",
                    rectsOverlap(rectA, rectB),
                )
            }
        }
    }

    private fun sampleAttachments(count: Int): List<InspectedAttachmentItem> {
        val creatorId = UUID.fromString("50000000-0000-4000-8000-000000000005")
        val ownerId = UUID.fromString("60000000-0000-4000-8000-000000000006")
        return (1..count).map { index ->
            val localId = 900L + index
            InspectedAttachmentItem(
                localId = localId,
                fullId = UUID.fromString("70000000-0000-4000-8000-${index.toString().padStart(12, '0')}"),
                attachmentPoint = 2,
                attachmentPointLabel = "Skull",
                score = 45_000 - (index * 2_000),
                triangleEstimate = 38_000 - (index * 1_500),
                isMesh = true,
                displayName = "Attachment Item $index Mesh",
                description = if (index == 1) "Rigged bento mesh with custom materials" else "",
                creatorId = creatorId,
                ownerId = ownerId,
                creatorName = "Velvet Atelier",
                ownerName = "Elena Vance",
                propertiesLoaded = true,
                isDerendered = false,
            )
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun portrait320dpWrapsExpandedCardActionsWithinViewportWithoutOverlapAndScrollsList() {
        val items = sampleAttachments(count = 6)
        var searchQuery by mutableStateOf("")
        var sortMode by mutableStateOf(InspectAttachmentSortMode.COMPLEXITY)
        var expandedLocalId by mutableStateOf<Long?>(901L)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InspectAvatarAttachmentsSheetContent(
                    avatarDisplayName = "Elena Vance",
                    totalArc = 148_400,
                    totalAttachmentCount = items.size,
                    severity = AvatarComplexitySeverity.OVER_LIMIT,
                    isConnected = false,
                    searchQuery = searchQuery,
                    onSearchQueryChange = { searchQuery = it },
                    sortMode = sortMode,
                    onSelectSortMode = { sortMode = it },
                    items = filterAndSortInspectedAttachments(items, searchQuery, sortMode),
                    hasAnyAttachments = true,
                    expandedLocalId = expandedLocalId,
                    onToggleExpand = { id -> expandedLocalId = if (expandedLocalId == id) null else id },
                    onOpenProfile = { _, _ -> },
                    onDerenderTemp = {},
                    onRequestBlacklist = {},
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        assertActionButtonsWithinViewportWithoutOverlap(
            localId = 901L,
            viewportWidth = 320.dp,
            contextLabel = "320dp portrait",
        )

        // Scrolling down reaches the bottom attachment card.
        val _ = composeRule.onNodeWithTag("inspect_attachments_list")
            .performScrollToNode(hasTestTag("inspect_attachment_card_906"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inspect_attachment_card_906").assertIsDisplayed()
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun landscape360dpKeepsAttachmentListScrollableWithAndWithoutImeInsetsAndPreservesSearchQuery() {
        val items = sampleAttachments(count = 6)
        var searchQuery by mutableStateOf("")
        var sortMode by mutableStateOf(InspectAttachmentSortMode.COMPLEXITY)
        var expandedLocalId by mutableStateOf<Long?>(901L)
        lateinit var sheetView: View

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                ThemedBottomSheet(
                    onDismissRequest = {},
                    paneTitleText = "Inspect Attachments",
                    sheetState = sheetState,
                    accentColor = MaterialTheme.colorScheme.primary,
                    scrollableBody = false,
                    playTransitionSound = false,
                    archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
                    modifier = Modifier.testTag("inspect_avatar_attachments_sheet"),
                ) {
                    sheetView = LocalView.current
                    InspectAvatarAttachmentsSheetContent(
                        avatarDisplayName = "Elena Vance",
                        totalArc = 148_400,
                        totalAttachmentCount = items.size,
                        severity = AvatarComplexitySeverity.OVER_LIMIT,
                        isConnected = false,
                        searchQuery = searchQuery,
                        onSearchQueryChange = { searchQuery = it },
                        sortMode = sortMode,
                        onSelectSortMode = { sortMode = it },
                        items = filterAndSortInspectedAttachments(items, searchQuery, sortMode),
                        hasAnyAttachments = true,
                        expandedLocalId = expandedLocalId,
                        onToggleExpand = { id -> expandedLocalId = if (expandedLocalId == id) null else id },
                        onOpenProfile = { _, _ -> },
                        onDerenderTemp = {},
                        onRequestBlacklist = {},
                        onClose = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Without IME: list is visible with positive height and scrolls to the last attachment.
        val listBeforeIme = composeRule.onNodeWithTag("inspect_attachments_list").assertIsDisplayed()
        assertTrue(
            "Expected inspect_attachments_list height >= 80.dp in 360dp landscape, actual=${listBeforeIme.getUnclippedBoundsInRoot().height}",
            listBeforeIme.getUnclippedBoundsInRoot().height >= 80.dp,
        )
        val _ = listBeforeIme.performScrollToNode(hasTestTag("inspect_attachment_card_906"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inspect_attachment_card_906").assertIsDisplayed()

        // Scroll back to search, enter a query, scroll search offscreen, and verify hoisted query persists.
        val _ = composeRule.onNodeWithTag("inspect_attachments_list")
            .performScrollToNode(hasTestTag("inspect_attachments_search"))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inspect_attachments_search").performTextInput("Attachment")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inspect_attachments_list")
            .performScrollToNode(hasTestTag("inspect_attachment_card_906"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inspect_attachments_list")
            .performScrollToNode(hasTestTag("inspect_attachments_search"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inspect_attachments_search")
            .assertTextContains("Attachment", substring = true)

        // With simulated IME insets: list remains visible and scrollable to attachment rows.
        val imeInsetPx = (140f * sheetView.resources.displayMetrics.density).toInt()
        composeRule.runOnUiThread {
            dispatchImeInsets(sheetView, imeBottomPx = imeInsetPx)
        }
        composeRule.waitForIdle()

        val listWithIme = composeRule.onNodeWithTag("inspect_attachments_list").assertIsDisplayed()
        assertTrue(
            "Expected inspect_attachments_list height > 48.dp with IME open in 360dp landscape, actual=${listWithIme.getUnclippedBoundsInRoot().height}",
            listWithIme.getUnclippedBoundsInRoot().height > 48.dp,
        )
        val _ = listWithIme.performScrollToNode(hasTestTag("inspect_attachment_card_906"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inspect_attachment_card_906").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun expandedCardActionsStayWithin360dpViewportWithoutOverlapUpTo2xFontScale() {
        val items = sampleAttachments(count = 3)
        var activeFontScale by mutableFloatStateOf(1.0f)
        var searchQuery by mutableStateOf("")
        var sortMode by mutableStateOf(InspectAttachmentSortMode.COMPLEXITY)
        var expandedLocalId by mutableStateOf<Long?>(901L)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    InspectAvatarAttachmentsSheetContent(
                        avatarDisplayName = "Elena Vance",
                        totalArc = 148_400,
                        totalAttachmentCount = items.size,
                        severity = AvatarComplexitySeverity.OVER_LIMIT,
                        isConnected = false,
                        searchQuery = searchQuery,
                        onSearchQueryChange = { searchQuery = it },
                        sortMode = sortMode,
                        onSelectSortMode = { sortMode = it },
                        items = filterAndSortInspectedAttachments(items, searchQuery, sortMode),
                        hasAnyAttachments = true,
                        expandedLocalId = expandedLocalId,
                        onToggleExpand = { id -> expandedLocalId = if (expandedLocalId == id) null else id },
                        onOpenProfile = { _, _ -> },
                        onDerenderTemp = {},
                        onRequestBlacklist = {},
                        onClose = {},
                    )
                }
            }
        }

        for (scale in listOf(1.0f, 1.5f, 2.0f)) {
            composeRule.runOnIdle { activeFontScale = scale }
            composeRule.waitForIdle()
            assertActionButtonsWithinViewportWithoutOverlap(
                localId = 901L,
                viewportWidth = 360.dp,
                contextLabel = "360dp fontScale=$scale",
            )
        }
    }

    @Test
    fun resolveInspectedAttachmentRootsSumsNestedLinksetPrimsAndExcludesHudAndMissingAvatar() {
        val avatarId = UUID.fromString("10000000-0000-4000-8000-000000000101")
        val rootFullId = UUID.fromString("20000000-0000-4000-8000-000000000102")
        val childFullId = UUID.fromString("30000000-0000-4000-8000-000000000103")
        val grandChildFullId = UUID.fromString("40000000-0000-4000-8000-000000000104")
        val meshAssetId = UUID.fromString("50000000-0000-4000-8000-000000000105")
        val hudRootId = UUID.fromString("60000000-0000-4000-8000-000000000106")
        val hudChildId = UUID.fromString("70000000-0000-4000-8000-000000000107")
        val worldObjId = UUID.fromString("80000000-0000-4000-8000-000000000108")
        val worldChildId = UUID.fromString("90000000-0000-4000-8000-000000000109")

        val scene = SceneStore()
        scene.putForTest(SimObject(localId = 100L, fullId = avatarId, pcode = 47))

        val attachRoot = SimObject(
            localId = 101L,
            fullId = rootFullId,
            parentId = 100L,
            attachmentPoint = 2, // Skull
        )
        val attachChildMesh = SimObject(
            localId = 102L,
            fullId = childFullId,
            parentId = 101L,
            sculpt = SculptInfo(assetId = meshAssetId, type = 5), // SculptKind.MESH
        )
        val attachGrandChild = SimObject(
            localId = 103L,
            fullId = grandChildFullId,
            parentId = 102L,
        )
        scene.putForTest(attachRoot)
        scene.putForTest(attachChildMesh)
        scene.putForTest(attachGrandChild)

        // HUD attachment root + child prim must stay excluded.
        scene.putForTest(
            SimObject(
                localId = 104L,
                fullId = hudRootId,
                parentId = 100L,
                attachmentPoint = 31, // HUD Center 2
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 105L,
                fullId = hudChildId,
                parentId = 104L,
            ),
        )

        // Unrelated world linkset must stay excluded.
        scene.putForTest(SimObject(localId = 200L, fullId = worldObjId))
        scene.putForTest(SimObject(localId = 201L, fullId = worldChildId, parentId = 200L))

        val roots = resolveInspectedAttachmentRoots(
            avatarLocalId = 100L,
            report = null,
            scene = scene,
        )
        assertEquals(1, roots.size)
        val resolved = roots.single()
        assertEquals(101L, resolved.localId)
        assertEquals(rootFullId, resolved.fullId)
        assertEquals(2, resolved.attachmentPoint)
        assertTrue(resolved.isMesh)

        val parts = listOf(attachRoot, attachChildMesh, attachGrandChild)
        val expectedTris = parts.sumOf { AvatarComplexity.defaultTriangleEstimate(it).coerceAtLeast(12) }
        val expectedScore = parts.sumOf { part ->
            val partTris = AvatarComplexity.defaultTriangleEstimate(part).coerceAtLeast(12)
            if (part.sculpt != null) (partTris * 2.5f).toInt() + 150 else (partTris * 1.4f).toInt() + 80
        }
        assertEquals(expectedTris, resolved.triangleEstimate)
        assertEquals(expectedScore, resolved.score)

        // Missing avatar or non-avatar parent must return empty scene attachments (matching attachmentRoot).
        assertTrue(resolveInspectedAttachmentRoots(avatarLocalId = 9999L, report = null, scene = scene).isEmpty())
        assertTrue(resolveInspectedAttachmentRoots(avatarLocalId = 200L, report = null, scene = scene).isEmpty())

        // Null fullId in report resolves from SceneStore and falls back to propsLookup during hydration.
        val reportWithNullFullId = AvatarComplexityReport(
            avatarId = avatarId,
            localId = 100L,
            score = 5000,
            attachmentCount = 1,
            triangleEstimate = 500,
            isJellyDoll = false,
            attachments = listOf(
                AttachmentComplexity(
                    localId = 101L,
                    fullId = null,
                    displayName = null,
                    attachmentPoint = 2,
                    score = 3000,
                    triangleEstimate = 500,
                    isMesh = true,
                ),
            ),
        )
        val reportRoots = resolveInspectedAttachmentRoots(
            avatarLocalId = 100L,
            report = reportWithNullFullId,
            scene = scene,
        )
        assertEquals(rootFullId, reportRoots.single().fullId)
        val hydrated = hydrateInspectedAttachments(
            roots = reportRoots,
            scene = scene,
            propsMap = emptyMap(),
            propsLookup = { localId, fullId ->
                if (localId == 101L && fullId == rootFullId) {
                    ObjectInspectInfo(objectId = rootFullId, name = "Fallback Hair", description = "Loaded via lookup")
                } else {
                    null
                }
            },
            knownNames = emptyMap(),
            blacklistedIds = emptySet(),
            hideNames = false,
            fallbackUnnamedLabel = "Unnamed object",
            hiddenResidentLabel = "Nearby resident",
        )
        assertEquals("Fallback Hair", hydrated.single().displayName)
        assertTrue(hydrated.single().propertiesLoaded)
    }

    @Test
    fun inspectAvatarAttachmentsSheetScopesMetadataFlowsAndAvoidsFullSceneScanOnUnrelatedUpdates() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val avatarId = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val gogglesFullId = UUID.fromString("33333333-3333-4333-8333-333333333331")
        val gogglesChildId = UUID.fromString("33333333-3333-4333-8333-333333333332")
        val coatFullId = UUID.fromString("33333333-3333-4333-8333-333333333333")
        val hudFullId = UUID.fromString("33333333-3333-4333-8333-333333333334")
        val creatorId = UUID.fromString("44444444-4444-4444-8444-444444444441")
        setSessionSelfIdAndState(session, selfId, ConnectionState.CONNECTED)

        // Populate SceneStore with target avatar, worn attachments, HUD, and 800 unrelated region objects.
        session.scene.putForTest(SimObject(localId = 1000L, fullId = avatarId, pcode = 47))
        session.scene.putForTest(
            SimObject(
                localId = 1001L,
                fullId = gogglesFullId,
                parentId = 1000L,
                attachmentPoint = 2, // Skull
            ),
        )
        session.scene.putForTest(
            SimObject(
                localId = 1002L,
                fullId = gogglesChildId,
                parentId = 1001L,
            ),
        )
        session.scene.putForTest(
            SimObject(
                localId = 1003L,
                fullId = coatFullId,
                parentId = 1000L,
                attachmentPoint = 9, // Spine
            ),
        )
        session.scene.putForTest(
            SimObject(
                localId = 1004L,
                fullId = hudFullId,
                parentId = 1000L,
                attachmentPoint = 31, // HUD Center 2
            ),
        )
        for (i in 0 until 800) {
            val unrelatedId = UUID(0x55555555_0000_4000L, i.toLong() + 1L)
            session.scene.putForTest(SimObject(localId = 10_000L + i, fullId = unrelatedId))
        }

        // Warm up both paths before measuring so cold classloading does not skew timings.
        val fullScanRootLookup: () -> Set<Long> = {
            val found = LinkedHashSet<Long>()
            for (obj in session.scene.snapshot()) {
                if (obj.isAvatar) continue
                val root = session.scene.attachmentRoot(obj) ?: continue
                if (root.parentId == 1000L && !AttachmentPoints.isHud(root.attachmentPoint)) {
                    val _ = found.add(root.localId)
                }
            }
            found
        }
        repeat(10) {
            val _ = resolveInspectedAttachmentRoots(avatarLocalId = 1000L, report = null, scene = session.scene)
            val _ = fullScanRootLookup()
        }

        // Measure scoped resolution vs full-scene snapshot scan on the 800+ object scene.
        val iterations = 50
        val scopedStartNs = System.nanoTime()
        var scopedRoots = emptyList<AttachmentComplexity>()
        repeat(iterations) {
            scopedRoots = resolveInspectedAttachmentRoots(
                avatarLocalId = 1000L,
                report = null,
                scene = session.scene,
            )
        }
        val scopedElapsedNs = System.nanoTime() - scopedStartNs

        val fullScanStartNs = System.nanoTime()
        var fullScanRootIds = emptySet<Long>()
        repeat(iterations) {
            fullScanRootIds = fullScanRootLookup()
        }
        val fullScanElapsedNs = System.nanoTime() - fullScanStartNs
        assertEquals(fullScanRootIds, scopedRoots.map { it.localId }.toSet())
        assertTrue(
            "Expected scoped bodyAttachmentsOf resolution (${scopedElapsedNs}ns) to be faster than full snapshot scan (${fullScanElapsedNs}ns)",
            scopedElapsedNs < fullScanElapsedNs,
        )

        var resolveRootsCalls = 0
        var metadataFetchEffectStarts = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InspectAvatarAttachmentsSheet(
                    host = app.host,
                    target = InspectAvatarAttachmentsTarget(
                        avatarId = avatarId,
                        avatarLocalId = 1000L,
                        fallbackDisplayName = "Elena Vance",
                    ),
                    avatarComplexity = null,
                    onDismiss = {},
                    onResolveAttachmentRoots = { resolveRootsCalls++ },
                    onMetadataFetchEffectStart = { metadataFetchEffectStarts++ },
                )
            }
        }
        composeRule.waitForIdle()

        assertEquals(1, resolveRootsCalls)
        assertEquals(2, metadataFetchEffectStarts)
        val _ = composeRule.onNodeWithTag("inspect_attachment_card_1001").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("inspect_attachment_card_1003").assertIsDisplayed()
        composeRule.onNodeWithTag("inspect_attachment_card_1004").assertDoesNotExist()

        // Emit dozens of unrelated objectProperties and knownNames snapshots; neither structural
        // resolution nor the lazy metadata fetch LaunchedEffects should re-run.
        val unrelatedProps = LinkedHashMap<UUID, ObjectInspectInfo>()
        val unrelatedNames = LinkedHashMap<UUID, String>()
        for (i in 0 until 40) {
            val unrelatedObjId = UUID(0x55555555_0000_4000L, i.toLong() + 1L)
            val unrelatedAgentId = UUID(0x66666666_0000_4000L, i.toLong() + 1L)
            unrelatedProps[unrelatedObjId] = ObjectInspectInfo(
                objectId = unrelatedObjId,
                creatorId = unrelatedAgentId,
                name = "Unrelated Region Prop $i",
            )
            unrelatedNames[unrelatedAgentId] = "Unrelated Resident $i"
            setSessionObjectProperties(session, unrelatedProps.toMap())
            setSessionKnownNames(session, unrelatedNames.toMap())
        }
        composeRule.waitForIdle()

        assertEquals(1, resolveRootsCalls)
        assertEquals(2, metadataFetchEffectStarts)

        // Emit relevant metadata for a worn attachment; UI hydrates without re-running root discovery.
        unrelatedProps[gogglesFullId] = ObjectInspectInfo(
            objectId = gogglesFullId,
            creatorId = creatorId,
            ownerId = avatarId,
            name = "Steampunk Goggles",
            description = "Brass lenses",
        )
        unrelatedNames[creatorId] = "Clockwork Studio"
        setSessionObjectProperties(session, unrelatedProps.toMap())
        setSessionKnownNames(session, unrelatedNames.toMap())
        composeRule.waitForIdle()

        assertEquals(1, resolveRootsCalls)
        val _ = composeRule.onNodeWithText("Steampunk Goggles", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("inspect_attachment_creator_1001")
            .assertTextContains("Clockwork Studio", substring = true)
    }
}
