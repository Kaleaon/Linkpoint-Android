package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.scene.ClickAction
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.feature.worldtools.TestFeatureWorldToolsApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SegStyle
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorldTargetPickerSheetTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun queryNearbyTargetsExcludesSelfAttachmentsAndOutOfRangeAndSortsByDistance() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val friendId = UUID.randomUUID()
        val otherAvatarId = UUID.randomUUID()
        val lampId = UUID.randomUUID()
        val farObjectId = UUID.randomUUID()
        val attachmentId = UUID.randomUUID()
        val refPos = Vec3(100f, 100f, 25f)

        // Local avatar (must be excluded)
        scene.putForTest(
            SimObject(
                localId = 1L,
                fullId = selfId,
                pcode = PCode.AVATAR,
                position = Vec3(100f, 100f, 25f),
            ),
        )
        // Worn attachment on local avatar (must be excluded)
        scene.putForTest(
            SimObject(
                localId = 2L,
                fullId = attachmentId,
                parentId = 1L,
                attachmentPoint = 2,
                pcode = PCode.PRIM,
                position = Vec3(0f, 0f, 0.2f),
            ),
        )
        // Nearby friend avatar at 8m
        scene.putForTest(
            SimObject(
                localId = 10L,
                fullId = friendId,
                pcode = PCode.AVATAR,
                position = Vec3(108f, 100f, 25f),
            ),
        )
        // Nearby non-friend avatar at 17m
        scene.putForTest(
            SimObject(
                localId = 11L,
                fullId = otherAvatarId,
                pcode = PCode.AVATAR,
                position = Vec3(117f, 100f, 25f),
            ),
        )
        // Nearby scripted object at 12m with Sit click action
        scene.putForTest(
            SimObject(
                localId = 20L,
                fullId = lampId,
                pcode = PCode.PRIM,
                position = Vec3(100f, 112f, 25f),
                updateFlags = 0x00000004L,
                clickAction = ClickAction.SIT,
            ),
        )
        // Out-of-range object at 90m (> 64m default radius)
        scene.putForTest(
            SimObject(
                localId = 30L,
                fullId = farObjectId,
                pcode = PCode.PRIM,
                position = Vec3(190f, 100f, 25f),
            ),
        )

        val names = mapOf(
            selfId to "Self Resident",
            friendId to "Nyx Vaher",
            otherAvatarId to "Kit Sandalwood",
            lampId to "Sunset Chair",
        )

        val allEntries = queryNearbyTargetPickerEntries(
            scene = scene,
            referencePos = refPos,
            filter = TargetPickerFilter.ALL,
            selfId = selfId,
            friendIds = setOf(friendId),
            nameLookup = { names[it] },
        )

        assertEquals(listOf(10L, 20L, 11L), allEntries.map { it.localId })
        assertEquals("Nyx Vaher", allEntries[0].displayName)
        assertTrue(allEntries[0].isAvatar)
        assertTrue(allEntries[0].isFriend)
        assertEquals("Sunset Chair", allEntries[1].displayName)
        assertFalse(allEntries[1].isAvatar)
        assertTrue(allEntries[1].isScripted)
        assertEquals(ClickAction.SIT, allEntries[1].clickAction)
        assertFalse(allEntries[2].isFriend)

        val avatarOnly = queryNearbyTargetPickerEntries(
            scene = scene,
            referencePos = refPos,
            filter = TargetPickerFilter.AVATARS,
            selfId = selfId,
            friendIds = setOf(friendId),
            nameLookup = { names[it] },
        )
        assertEquals(listOf(10L, 11L), avatarOnly.map { it.localId })

        val objectOnly = queryNearbyTargetPickerEntries(
            scene = scene,
            referencePos = refPos,
            filter = TargetPickerFilter.OBJECTS,
            selfId = selfId,
            friendIds = setOf(friendId),
            nameLookup = { names[it] },
        )
        assertEquals(listOf(20L), objectOnly.map { it.localId })
    }

    @Test
    fun resolveLiveTargetPickHitReturnsPickHitForLiveObjectAndNullWhenRemoved() {
        val scene = SceneStore()
        val objId = UUID.randomUUID()
        scene.putForTest(
            SimObject(
                localId = 42L,
                fullId = objId,
                pcode = PCode.PRIM,
                position = Vec3(10f, 0f, 0f),
            ),
        )
        val entry = TargetPickerEntry(
            localId = 42L,
            fullId = objId,
            displayName = "Notice Board",
            isAvatar = false,
            distanceMeters = 10f,
            worldPos = Vec3(10f, 0f, 0f),
        )

        val hit = resolveLiveTargetPickHit(scene, entry, Vec3.ZERO)
        assertNotNull(hit)
        assertEquals(42L, hit?.obj?.localId)
        assertEquals(objId, hit?.fullId)
        assertEquals(10f, hit?.distance ?: -1f, 0.01f)

        // Simulate object leaving SceneStore before tap
        val _ = scene.removeObjectLocal(42L)
        assertNull(resolveLiveTargetPickHit(scene, entry, Vec3.ZERO))
    }

    @Test
    fun targetPickerSheetFiltersTargetsEnforcesTouchTargetsAndInvokesCallbacks() {
        val allEntries = listOf(
            TargetPickerEntry(
                localId = 101L,
                fullId = UUID.randomUUID(),
                displayName = "Nyx Vaher",
                isAvatar = true,
                distanceMeters = 8f,
                worldPos = Vec3(8f, 0f, 0f),
                isFriend = true,
            ),
            TargetPickerEntry(
                localId = 202L,
                fullId = UUID.randomUUID(),
                displayName = "Sunset Lamp v3",
                isAvatar = false,
                distanceMeters = 14f,
                worldPos = Vec3(14f, 0f, 0f),
                primCount = 4,
                isScripted = true,
                clickAction = ClickAction.TOUCH,
            ),
        )
        var activeFilter by mutableStateOf(TargetPickerFilter.ALL)
        var selectedEntry: TargetPickerEntry? = null
        var areaSearchClicks = 0
        var closeClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val visible = when (activeFilter) {
                    TargetPickerFilter.ALL -> allEntries
                    TargetPickerFilter.AVATARS -> allEntries.filter { it.isAvatar }
                    TargetPickerFilter.OBJECTS -> allEntries.filterNot { it.isAvatar }
                }
                WorldTargetPickerSheetContent(
                    entries = visible,
                    selectedFilter = activeFilter,
                    onSelectFilter = { activeFilter = it },
                    onSelectEntry = { selectedEntry = it },
                    onOpenAreaSearch = { areaSearchClicks++ },
                    onClose = { closeClicks++ },
                    embeddedInSheet = true,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_target_picker_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_target_picker_filter_all").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("world_target_picker_filter_avatars").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("world_target_picker_filter_objects").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("world_target_picker_close_button").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("world_target_picker_area_search_button").assertHeightIsAtLeast(48.dp)

        val avatarRow = composeRule.onNodeWithTag("world_target_picker_row_101")
        val _ = avatarRow.assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertTextContains("Nyx Vaher")
        val objectRow = composeRule.onNodeWithTag("world_target_picker_row_202")
        val _ = objectRow.assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertTextContains("Sunset Lamp v3")

        // Toggle Objects filter
        val _ = composeRule.onNodeWithTag("world_target_picker_filter_objects").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_target_picker_row_101").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_target_picker_row_202").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(202L, selectedEntry?.localId)

        // Footer Area Search and Close controls
        val _ = composeRule.onNodeWithTag("world_target_picker_area_search_button").performClick()
        val _ = composeRule.onNodeWithTag("world_target_picker_close_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, areaSearchClicks)
        assertEquals(1, closeClicks)
    }

    @Test
    fun targetPickerSheetShowsEmptyStateAndAreaSearchActionWhenNoTargetsNearby() {
        var areaSearchClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldTargetPickerSheetContent(
                    entries = emptyList(),
                    selectedFilter = TargetPickerFilter.ALL,
                    onSelectFilter = {},
                    onSelectEntry = {},
                    onOpenAreaSearch = { areaSearchClicks++ },
                    onClose = {},
                    embeddedInSheet = true,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_target_picker_empty").assertIsDisplayed()
        val emptyBtn = composeRule.onNodeWithTag("world_target_picker_empty_area_search_button")
        val _ = emptyBtn.assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()
        assertEquals(1, areaSearchClicks)
    }

    @Test
    fun longMetadataDoesNotCrushTargetTitleInNarrowPane() {
        val entry = TargetPickerEntry(
            localId = 1042L,
            fullId = UUID.randomUUID(),
            displayName = "Nearby scripted object",
            isAvatar = false,
            distanceMeters = 42f,
            worldPos = Vec3(42f, 0f, 0f),
            primCount = 1042,
            isScripted = true,
            clickAction = ClickAction.OPEN_MEDIA,
        )
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldTargetPickerSheetContent(
                    entries = listOf(entry),
                    selectedFilter = TargetPickerFilter.ALL,
                    onSelectFilter = {},
                    onSelectEntry = {},
                    onOpenAreaSearch = {},
                    modifier = Modifier.width(280.dp),
                    embeddedInSheet = true,
                )
            }
        }
        val _ = composeRule.onNodeWithTag("world_target_picker_title_1042", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
    }

    @Test
    fun queryNearbyTargetPickerEntriesRedactsBlockedHoverTextAndFallbackName() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val blockedId = UUID.randomUUID()
        val allowedId = UUID.randomUUID()
        val refPos = Vec3(100f, 100f, 25f)

        scene.putForTest(
            SimObject(
                localId = 51L,
                fullId = blockedId,
                pcode = PCode.PRIM,
                position = Vec3(105f, 100f, 25f),
                text = "Hidden Door Code 999",
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 52L,
                fullId = allowedId,
                pcode = PCode.PRIM,
                position = Vec3(108f, 100f, 25f),
                text = "Visible Signpost",
            ),
        )

        val entries = queryNearbyTargetPickerEntries(
            scene = scene,
            referencePos = refPos,
            filter = TargetPickerFilter.OBJECTS,
            selfId = selfId,
            canShowHoverText = { id -> id != blockedId },
        )

        val blockedEntry = entries.first { it.localId == 51L }
        val allowedEntry = entries.first { it.localId == 52L }

        assertFalse(blockedEntry.hasHoverText)
        assertEquals("Object #51", blockedEntry.displayName)
        assertTrue(allowedEntry.hasHoverText)
        assertEquals("Visible Signpost", allowedEntry.displayName)
    }

    @Test
    fun swissGridTargetPickerFilterStripRendersSegmentedTabsAndRespectsRlvaShowNearby() {
        var activeFilter by mutableStateOf(TargetPickerFilter.ALL)
        assertEquals(SegStyle.TEXT, LayoutPacks.SWISS.look.seg)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { it.light },
                layout = LayoutPacks.SWISS,
            ) {
                WorldTargetPickerSheetContent(
                    entries = emptyList(),
                    selectedFilter = activeFilter,
                    onSelectFilter = { activeFilter = it },
                    onSelectEntry = {},
                    onOpenAreaSearch = {},
                    onClose = {},
                    embeddedInSheet = true,
                    canShowNearby = false,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_target_picker_filters").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_target_picker_filter_all")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
            .assertIsSelected()
        val _ = composeRule.onNodeWithTag("world_target_picker_filter_avatars")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
            .assertIsNotEnabled()
            .assertIsNotSelected()
        val _ = composeRule.onNodeWithTag("world_target_picker_filter_objects")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
            .assertIsNotSelected()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(TargetPickerFilter.OBJECTS, activeFilter)
        val _ = composeRule.onNodeWithTag("world_target_picker_filter_objects").assertIsSelected()
        val _ = composeRule.onNodeWithTag("world_target_picker_filter_all").assertIsNotSelected()
    }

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
        (field.get(owner) as MutableStateFlow<T>).value = value
    }

    private fun currentRecomposeCount(): Long = Recomposer.runningRecomposers.value.sumOf { it.changeCount }

    @Test
    fun targetPickerPollIntervalMatchesAreaSearchFallbackPoll() {
        assertEquals(AREA_SEARCH_FALLBACK_POLL_MS, TARGET_PICKER_POLL_INTERVAL_MS)
        assertEquals(3_000L, TARGET_PICKER_POLL_INTERVAL_MS)
    }

    @Test
    fun decorateTargetPickerEntriesPreservesFallbackOrderAndFriendScoping() {
        val knownAvatarId = UUID(0L, 1001L)
        val fallbackKnownAvatarId = UUID(0L, 1002L)
        val propsObjId = UUID(0L, 1003L)
        val fallbackPropsObjId = UUID(0L, 1004L)
        val hoverObjId = UUID(0L, 1005L)
        val unrelatedFriendId = UUID(0L, 1099L)

        val baseEntries = listOf(
            TargetPickerEntry(
                localId = 1L,
                fullId = knownAvatarId,
                displayName = "Resident #1",
                isAvatar = true,
                distanceMeters = 3f,
                worldPos = Vec3(3f, 0f, 0f),
            ),
            TargetPickerEntry(
                localId = 2L,
                fullId = fallbackKnownAvatarId,
                displayName = "Resident #2",
                isAvatar = true,
                distanceMeters = 4f,
                worldPos = Vec3(4f, 0f, 0f),
            ),
            TargetPickerEntry(
                localId = 3L,
                fullId = propsObjId,
                displayName = "Hover Label",
                isAvatar = false,
                distanceMeters = 5f,
                worldPos = Vec3(5f, 0f, 0f),
                hasHoverText = true,
            ),
            TargetPickerEntry(
                localId = 4L,
                fullId = null,
                displayName = "Object #4",
                isAvatar = false,
                distanceMeters = 6f,
                worldPos = Vec3(6f, 0f, 0f),
            ),
            TargetPickerEntry(
                localId = 5L,
                fullId = hoverObjId,
                displayName = "Hover Sign",
                isAvatar = false,
                distanceMeters = 7f,
                worldPos = Vec3(7f, 0f, 0f),
                hasHoverText = true,
            ),
        )

        val friends = listOf(
            Friend(id = knownAvatarId, name = "Scoped Friend", online = true, rightsGiven = 0, rightsHas = 0),
            Friend(id = propsObjId, name = "Not An Avatar", online = true, rightsGiven = 0, rightsHas = 0),
            Friend(id = unrelatedFriendId, name = "Far Away Friend", online = true, rightsGiven = 0, rightsHas = 0),
        )
        val visibleAvatarIds = baseEntries.mapNotNullTo(HashSet()) { if (it.isAvatar) it.fullId else null }
        val visibleFriendIds = filterFriendIdsForVisibleAvatars(friends, visibleAvatarIds)
        assertEquals(setOf(knownAvatarId), visibleFriendIds)

        val decorated = decorateTargetPickerEntries(
            baseEntries = baseEntries,
            scopedKnownNames = mapOf(
                knownAvatarId to "Scoped Known Avatar",
                fallbackKnownAvatarId to "   ",
            ),
            scopedObjectProperties = mapOf(
                knownAvatarId to ObjectInspectInfo(objectId = knownAvatarId, name = "Must Not Apply To Avatar"),
                propsObjId to ObjectInspectInfo(objectId = propsObjId, name = "Scoped Prop Chair"),
                hoverObjId to ObjectInspectInfo(objectId = hoverObjId, name = "   "),
            ),
            visibleFriendIds = visibleFriendIds,
            fallbackNameLookup = { id ->
                when (id) {
                    knownAvatarId -> "Fallback Should Lose"
                    fallbackKnownAvatarId -> "Fallback Known Avatar"
                    else -> null
                }
            },
            fallbackInspectLookup = { localId, _ ->
                when (localId) {
                    3L -> ObjectInspectInfo(objectId = propsObjId, name = "Fallback Prop Should Lose")
                    4L -> ObjectInspectInfo(objectId = fallbackPropsObjId, name = "LocalId Cached Object")
                    else -> null
                }
            },
        )

        assertEquals("Scoped Known Avatar", decorated[0].displayName)
        assertTrue(decorated[0].isFriend)
        assertEquals("Fallback Known Avatar", decorated[1].displayName)
        assertFalse(decorated[1].isFriend)
        assertEquals("Scoped Prop Chair", decorated[2].displayName)
        assertFalse(decorated[2].isFriend)
        assertEquals("LocalId Cached Object", decorated[3].displayName)
        assertEquals("Hover Sign", decorated[4].displayName)
    }

    @Test
    fun worldTargetPickerSheetIgnoresUnrelatedMetadataAndReflectsVisibleUpdatesImmediately() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val session = app.host.session
        val visibleAvatarId = UUID(0L, 7101L)
        val visibleObjectId = UUID(0L, 7102L)
        val unrelatedAvatarId = UUID(0L, 7901L)
        val unrelatedObjectId = UUID(0L, 7902L)
        val unrelatedFriendId = UUID(0L, 7903L)

        session.scene.clear()
        setSessionFlow(session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(session, "_agentPosition", Vec3(128f, 128f, 25f))
        setSessionFlow(session, "_knownNames", mapOf(visibleAvatarId to "Initial Avatar"))
        setSessionFlow(
            session,
            "_objectProperties",
            mapOf(visibleObjectId to ObjectInspectInfo(objectId = visibleObjectId, name = "Initial Lamp")),
        )
        setSessionFlow(session, "_friends", emptyList<Friend>())

        session.scene.putForTest(
            SimObject(
                localId = 7101L,
                fullId = visibleAvatarId,
                pcode = PCode.AVATAR,
                position = Vec3(131f, 128f, 25f),
            ),
        )
        session.scene.putForTest(
            SimObject(
                localId = 7102L,
                fullId = visibleObjectId,
                pcode = PCode.PRIM,
                position = Vec3(133f, 128f, 25f),
            ),
        )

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
            composeRule.onAllNodesWithText("Initial Avatar", substring = true).fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithText("Initial Lamp", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()

        val baselineCount = currentRecomposeCount()

        // Unrelated region-wide metadata updates must not recompose WorldTargetPickerSheet or rescan SceneStore.
        setSessionFlow(
            session,
            "_knownNames",
            session.knownNames.value + (unrelatedAvatarId to "Unrelated Resident"),
        )
        setSessionFlow(
            session,
            "_objectProperties",
            session.objectProperties.value + (
                unrelatedObjectId to ObjectInspectInfo(objectId = unrelatedObjectId, name = "Unrelated Tree")
                ),
        )
        setSessionFlow(
            session,
            "_friends",
            listOf(Friend(id = unrelatedFriendId, name = "Unrelated Friend", online = true, rightsGiven = 0, rightsHas = 0)),
        )
        composeRule.waitForIdle()

        assertEquals(
            "Unrelated knownNames, objectProperties, and friends updates must trigger 0 recompositions",
            baselineCount,
            currentRecomposeCount(),
        )

        // Updating metadata for visible entries must reflect immediately.
        setSessionFlow(
            session,
            "_knownNames",
            session.knownNames.value + (visibleAvatarId to "Renamed Avatar"),
        )
        setSessionFlow(
            session,
            "_objectProperties",
            session.objectProperties.value + (
                visibleObjectId to ObjectInspectInfo(objectId = visibleObjectId, name = "Renamed Lamp")
                ),
        )
        setSessionFlow(
            session,
            "_friends",
            session.friends.value + Friend(id = visibleAvatarId, name = "Renamed Avatar", online = true, rightsGiven = 0, rightsHas = 0),
        )

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Renamed Avatar", substring = true).fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithText("Renamed Lamp", substring = true).fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithText("Friend", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("world_target_picker_row_7101").assertTextContains("Renamed Avatar", substring = true)
        val _ = composeRule.onNodeWithTag("world_target_picker_row_7101").assertTextContains("Friend", substring = true)
        val _ = composeRule.onNodeWithTag("world_target_picker_row_7102").assertTextContains("Renamed Lamp", substring = true)
    }

    @Test
    fun worldTargetPickerSheetCoalescesStructuralRevisionBurstsWithin150Ms() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val session = app.host.session
        val initialObjId = UUID(0L, 8101L)

        session.scene.clear()
        setSessionFlow(session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(session, "_agentPosition", Vec3(128f, 128f, 25f))
        setSessionFlow(session, "_knownNames", emptyMap<UUID, String>())
        setSessionFlow(
            session,
            "_objectProperties",
            mapOf(initialObjId to ObjectInspectInfo(objectId = initialObjId, name = "Anchor Bench")),
        )
        setSessionFlow(session, "_friends", emptyList<Friend>())

        session.scene.putForTest(
            SimObject(
                localId = 8101L,
                fullId = initialObjId,
                pcode = PCode.PRIM,
                position = Vec3(129f, 128f, 25f),
            ),
        )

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

        // Initial structuralRevision publishes immediately without waiting for the 150 ms window.
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Anchor Bench", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()

        val recomposeCountBeforeBurst = currentRecomposeCount()

        // Emit a burst of 8 structural additions in rapid succession inside one 150 ms window.
        // Place Burst Crate 8 immediately after Anchor Bench so LazyColumn scroll anchoring keeps it visible.
        val propsUpdate = LinkedHashMap(session.objectProperties.value)
        for (i in 1..8) {
            val burstId = UUID(0L, 8200L + i)
            propsUpdate[burstId] = ObjectInspectInfo(objectId = burstId, name = "Burst Crate $i")
            session.scene.putForTest(
                SimObject(
                    localId = 8200L + i,
                    fullId = burstId,
                    pcode = PCode.PRIM,
                    position = Vec3(130f + (8 - i) * 0.5f, 128f, 25f),
                ),
            )
        }
        setSessionFlow(session, "_objectProperties", propsUpdate)

        // Advance past the 150 ms coalescing window so the trailing structuralRevision flushes.
        composeRule.mainClock.advanceTimeBy(AREA_SEARCH_DEBOUNCE_MS + 50L)
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Burst Crate 8", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()

        val recomposeDelta = currentRecomposeCount() - recomposeCountBeforeBurst
        assertTrue(
            "Expected 8 structuralRevision updates to coalesce into far fewer than 8 recompositions, got $recomposeDelta",
            recomposeDelta <= 4L,
        )
        val _ = composeRule.onNodeWithTag("world_target_picker_row_8208").assertTextContains("Burst Crate 8", substring = true)
    }
}
