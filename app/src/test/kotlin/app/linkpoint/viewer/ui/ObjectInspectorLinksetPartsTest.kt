package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocaleFormatters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class ObjectInspectorLinksetPartsTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleHit(
        localId: Long = 100L,
        fullId: UUID = UUID(100L, 1L),
        isAvatar: Boolean = false,
    ): PickHit {
        val obj = SimObject(
            localId = localId,
            fullId = fullId,
            pcode = if (isAvatar) PCode.AVATAR else PCode.PRIM,
            position = Vec3(128f, 128f, 30f),
        )
        return PickHit(
            obj = obj,
            distance = 3.5f,
            worldPoint = Vec3(128f, 128f, 30f),
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = isAvatar,
            fullId = fullId,
        )
    }

    @Test
    fun buildLinksetPartInspectorItemsMapsRootChildrenScriptedNamesAndCreationDate() {
        val rootId = UUID(1L, 1L)
        val child1Id = UUID(1L, 2L)
        val child2Id = UUID(1L, 3L)
        val creator1 = UUID(2L, 1L)
        val creator2 = UUID(2L, 2L)
        val owner1 = UUID(3L, 1L)
        val group1 = UUID(4L, 1L)

        val root = SimObject(
            localId = 10L,
            fullId = rootId,
            pcode = PCode.PRIM,
            ownerId = owner1,
            updateFlags = 0L,
        )
        val child1 = SimObject(
            localId = 11L,
            fullId = child1Id,
            parentId = 10L,
            pcode = PCode.PRIM,
            updateFlags = 0x00000004L, // FLAG_SCRIPTED_MASK
        )
        val child2 = SimObject(
            localId = 12L,
            fullId = child2Id,
            parentId = 10L,
            pcode = PCode.PRIM,
            text = "Hover fallback",
        )

        val creationUs = 1_741_910_400_000_000L
        val propsMap = mapOf(
            rootId to ObjectPropertiesInfo(
                objectId = rootId,
                creatorId = creator1,
                ownerId = owner1,
                name = "Oak Lounge Chair",
                description = "Main hardwood frame",
                creationDate = creationUs,
            ),
            child1Id to ObjectPropertiesInfo(
                objectId = child1Id,
                creatorId = creator2,
                groupId = group1,
                name = "Sit Engine Prim",
                description = "AVsitter2 pose controller",
                creationDate = 0L,
            ),
        )
        val knownNames = mapOf(
            creator1 to "Maya Thorne",
            creator2 to "Kaelen Voss",
            owner1 to "Alex Rivera",
        )
        val knownGroupNames = mapOf(group1 to "Builders Guild")

        val items = buildLinksetPartInspectorItems(
            members = listOf(root, child1, child2),
            propsMap = propsMap,
            propsLookup = { _, _ -> null },
            knownNames = knownNames,
            knownGroupNames = knownGroupNames,
            unnamedLabel = "Unnamed object",
        )

        assertEquals(3, items.size)

        val first = items[0]
        assertEquals(1, first.linkIndex)
        assertTrue(first.isRoot)
        assertFalse(first.isScripted)
        assertEquals("Oak Lounge Chair", first.name)
        assertEquals("Main hardwood frame", first.description)
        assertEquals("Maya Thorne", first.creatorName)
        assertEquals("Alex Rivera", first.ownerName)
        assertEquals(creationUs, first.creationDate)
        assertTrue(first.propertiesLoaded)

        val second = items[1]
        assertEquals(2, second.linkIndex)
        assertFalse(second.isRoot)
        assertTrue(second.isScripted)
        assertEquals("Sit Engine Prim", second.name)
        assertEquals("Kaelen Voss", second.creatorName)
        assertEquals("Builders Guild", second.ownerName)
        assertEquals(0L, second.creationDate)
        assertTrue(second.propertiesLoaded)

        val third = items[2]
        assertEquals(3, third.linkIndex)
        assertFalse(third.isRoot)
        assertFalse(third.isScripted)
        assertEquals("Hover fallback", third.name)
        assertEquals("—", third.creatorName)
        assertEquals("—", third.ownerName)
        assertFalse(third.propertiesLoaded)
    }

    @Test
    fun singlePrimAndAvatarHideLinksetPartsCard() {
        val singlePart = listOf(
            LinksetPartInspectorItem(
                linkIndex = 1,
                localId = 100L,
                fullId = UUID(100L, 1L),
                isRoot = true,
                name = "Solo Box",
                description = "",
                creatorId = UUID(10L, 1L),
                creatorName = "Alice",
                ownerId = UUID(10L, 2L),
                ownerName = "Bob",
                creationDate = 0L,
                isScripted = false,
                propertiesLoaded = true,
            ),
        )
        val multiParts = singlePart + singlePart.first().copy(linkIndex = 2, localId = 101L, isRoot = false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column {
                    ObjectDetailsSummary(
                        hit = sampleHit(isAvatar = false),
                        props = null,
                        ownerName = "Bob",
                        creatorName = "Alice",
                        linksetParts = singlePart,
                    )
                    ObjectDetailsSummary(
                        hit = sampleHit(localId = 200L, fullId = UUID(200L, 1L), isAvatar = true),
                        props = null,
                        ownerName = "Resident",
                        creatorName = "—",
                        linksetParts = multiParts,
                    )
                }
            }
        }

        composeRule.onNodeWithTag("object_inspector_card_linkset_parts").assertDoesNotExist()
    }

    @Test
    fun multiPrimLinksetExpandsShowsBadgesMetadataAndTriggersProfileAndBatchCallbacks() {
        val creator1 = UUID(10L, 1L)
        val creator2 = UUID(10L, 2L)
        val owner1 = UUID(20L, 1L)
        val creationUs = 1_741_910_400_000_000L
        val expectedFormattedDate = LocaleFormatters.formatLocalizedDateTime(creationUs / 1000L)

        val parts = listOf(
            LinksetPartInspectorItem(
                linkIndex = 1,
                localId = 100L,
                fullId = UUID(100L, 1L),
                isRoot = true,
                name = "Oak Lounge Chair",
                description = "Main hardwood frame",
                creatorId = creator1,
                creatorName = "Maya Thorne",
                ownerId = owner1,
                ownerName = "Alex Rivera",
                creationDate = creationUs,
                isScripted = false,
                propertiesLoaded = true,
            ),
            LinksetPartInspectorItem(
                linkIndex = 2,
                localId = 101L,
                fullId = UUID(100L, 2L),
                isRoot = false,
                name = "Sit Engine Prim",
                description = "AVsitter2 pose controller",
                creatorId = creator2,
                creatorName = "Kaelen Voss",
                ownerId = owner1,
                ownerName = "Alex Rivera",
                creationDate = 0L,
                isScripted = true,
                propertiesLoaded = false,
            ),
        )

        val openedProfiles = mutableListOf<Pair<UUID, String>>()
        val requestedBatches = mutableListOf<List<Long>>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(
                    modifier = Modifier
                        .requiredWidth(400.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    ObjectDetailsSummary(
                        hit = sampleHit(),
                        props = null,
                        ownerName = "Alex Rivera",
                        creatorName = "Maya Thorne",
                        linksetParts = parts,
                        onOpenProfile = { id, name -> openedProfiles += id to name },
                        onRequestLinksetPartProperties = { requested ->
                            requestedBatches += requested.map { it.localId }
                        },
                    )
                }
            }
        }

        // Card is collapsed by default
        val _ = composeRule.onNodeWithTag("object_inspector_card_linkset_parts").assertExists()
        val _ = composeRule.onNodeWithTag("object_inspector_linkset_parts_toggle")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("object_inspector_linkset_part_1").assertDoesNotExist()
        assertTrue(requestedBatches.isEmpty())

        // Expand card
        val _ = composeRule.onNodeWithTag("object_inspector_linkset_parts_toggle").performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(listOf(100L, 101L)), requestedBatches)
        val _ = composeRule.onNodeWithTag("object_inspector_linkset_part_1").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("object_inspector_linkset_part_root_1").assertExists()
        val _ = composeRule.onNodeWithText("Created: $expectedFormattedDate").assertExists()
        val _ = composeRule.onNodeWithTag("object_inspector_linkset_part_2").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("object_inspector_linkset_part_scripted_2").assertExists()
        val _ = composeRule.onNodeWithText("Created: —").assertExists()

        // Tap Creator Profile on part 2 and Owner Profile on part 1
        val _ = composeRule.onNodeWithTag("object_inspector_linkset_part_creator_profile_2")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("object_inspector_linkset_part_owner_profile_1")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertEquals(
            listOf(
                creator2 to "Kaelen Voss",
                owner1 to "Alex Rivera",
            ),
            openedProfiles,
        )
    }

    @Test
    fun largeLinksetCapsInitialRowsAndRevealsMoreOnShowMoreClick() {
        val parts = (1..30).map { idx ->
            LinksetPartInspectorItem(
                linkIndex = idx,
                localId = 1000L + idx,
                fullId = UUID(1000L, idx.toLong()),
                isRoot = idx == 1,
                name = "Prim $idx",
                description = "",
                creatorId = null,
                creatorName = "—",
                ownerId = null,
                ownerName = "—",
                creationDate = 0L,
                isScripted = false,
                propertiesLoaded = true,
            )
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(
                    modifier = Modifier
                        .requiredWidth(400.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    ObjectInspectorLinksetPartsCard(
                        objectKey = "large-linkset",
                        parts = parts,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("object_inspector_linkset_parts_toggle").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("object_inspector_linkset_part_25").assertExists()
        composeRule.onNodeWithTag("object_inspector_linkset_part_26").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("object_inspector_linkset_parts_show_more")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("object_inspector_linkset_part_30").assertExists()
        composeRule.onNodeWithTag("object_inspector_linkset_parts_show_more").assertDoesNotExist()
    }

    @Test
    fun collapsingCardCancelsInFlightBatchPropertyRequest() {
        val parts = (1..3).map { idx ->
            LinksetPartInspectorItem(
                linkIndex = idx,
                localId = 500L + idx,
                fullId = UUID(500L, idx.toLong()),
                isRoot = idx == 1,
                name = "Part $idx",
                description = "",
                creatorId = null,
                creatorName = "—",
                ownerId = null,
                ownerName = "—",
                creationDate = 0L,
                isScripted = false,
                propertiesLoaded = false,
            )
        }

        val started = CompletableDeferred<Unit>()
        var cancelled = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ObjectInspectorLinksetPartsCard(
                    objectKey = "cancel-test",
                    parts = parts,
                    onRequestPartProperties = {
                        val _ = started.complete(Unit)
                        try {
                            CompletableDeferred<Unit>().await()
                        } catch (e: CancellationException) {
                            cancelled = true
                            throw e
                        }
                    },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("object_inspector_linkset_parts_toggle").performClick()
        composeRule.waitForIdle()
        assertTrue("In-flight property batch coroutine must start on expand", started.isCompleted)

        // Collapse the card while the request is suspended
        val _ = composeRule.onNodeWithTag("object_inspector_linkset_parts_toggle").performClick()
        composeRule.waitForIdle()

        assertTrue("In-flight property batch coroutine must cancel on collapse", cancelled)
    }

    @Test
    fun propertyRequestsRejectRecycledMissingAndUnknownPrimIdentities() {
        val original = UUID(100L, 1L)
        val recycled = UUID(100L, 2L)
        val part = LinksetPartInspectorItem(
            linkIndex = 1,
            localId = 100L,
            fullId = original,
            isRoot = true,
            name = "Prim",
            description = "",
            creatorId = null,
            creatorName = "—",
            ownerId = null,
            ownerName = "—",
            creationDate = 0L,
            isScripted = false,
            propertiesLoaded = false,
        )
        assertEquals(100L to original, currentLinksetPartRequestIdentity(part, original))
        assertEquals(null, currentLinksetPartRequestIdentity(part, recycled))
        assertEquals(null, currentLinksetPartRequestIdentity(part, null))
        assertEquals(null, currentLinksetPartRequestIdentity(part.copy(fullId = null), recycled))
        assertEquals(null, currentLinksetPartRequestIdentity(part.copy(fullId = UUID(0L, 0L)), UUID(0L, 0L)))
        val replacement = part.copy(fullId = recycled)
        assertEquals(100L to recycled, currentLinksetPartRequestIdentity(replacement, recycled))
        assertFalse(currentLinksetPartRequestIdentity(replacement, recycled) == currentLinksetPartRequestIdentity(part, original))
    }
}
