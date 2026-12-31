package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class OutfitsScopingRegressionRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val selfId = UUID.fromString("00000000-0000-4000-8000-000000000811")
    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000812")
    private val cofId = UUID.fromString("00000000-0000-4000-8000-000000000813")
    private val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000814")
    private val outfitAId = UUID.fromString("00000000-0000-4000-8000-000000000815")
    private val unrelatedFolderId = UUID.fromString("00000000-0000-4000-8000-000000000816")

    private fun setAgentId(session: ViewerSession, id: UUID) {
        val field = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        field.isAccessible = true
        field.set(session, id)
    }

    private fun emitObjectProperties(session: ViewerSession, props: Map<UUID, ObjectPropertiesInfo>) {
        val field = ViewerSession::class.java.getDeclaredField("_objectProperties")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(session) as MutableStateFlow<Map<UUID, ObjectPropertiesInfo>>
        flow.value = props
    }

    private fun setInventory(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(session) as MutableStateFlow<InventoryState>
        flow.value = state
    }

    private fun setConnectionState(session: ViewerSession, state: ConnectionState) {
        val field = ViewerSession::class.java.getDeclaredField("_state")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(session) as MutableStateFlow<ConnectionState>
        flow.value = state
    }

    private fun seedInventory(session: ViewerSession) {
        val root = InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1)
        val cof = InventoryFolder(cofId, rootId, "Current Outfit", 46, 1)
        val myOutfits = InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1)
        val outfitA = InventoryFolder(outfitAId, myOutfitsId, "Cyber Streetwear", 47, 1)
        val unrelated = InventoryFolder(unrelatedFolderId, rootId, "Textures", 0, 1)
        val cofLink = InventoryItem(
            id = UUID.fromString("00000000-0000-4000-8000-000000000820"),
            parentId = cofId,
            name = "Cyber Streetwear",
            description = "",
            assetType = InventoryActionLogic.ASSET_LINK_FOLDER,
            invType = 8,
            assetId = outfitAId,
        )
        setInventory(
            session,
            InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to root,
                    cofId to cof,
                    myOutfitsId to myOutfits,
                    outfitAId to outfitA,
                    unrelatedFolderId to unrelated,
                ),
                items = mapOf(cofId to listOf(cofLink)),
                loaded = setOf(rootId, cofId, myOutfitsId, outfitAId),
            ),
        )
    }

    private class CountingObserver : OutfitsRecompositionObserver {
        var tabCount = 0
        var heroCount = 0
        var wornCount = 0
        var savedCount = 0

        override fun onOutfitsTabComposed() {
            tabCount++
        }

        override fun onHeroHeaderComposed() {
            heroCount++
        }

        override fun onWornSubViewComposed() {
            wornCount++
        }

        override fun onSavedSubViewComposed() {
            savedCount++
        }
    }

    @Test
    fun unrelatedRegionAndInventoryChurnTriggerZeroRecompositionsOnWornAndSavedSubViews() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val session = host.session
        session.scene.clear()
        setAgentId(session, selfId)
        seedInventory(session)

        val selfLocalId = 500L
        session.scene.putObject(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))
        host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "outfits")

        val observer = CountingObserver()
        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalOutfitsRecompositionObserver provides observer,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OutfitsAppearanceScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val initialTab = observer.tabCount
        val initialHero = observer.heroCount
        val initialWorn = observer.wornCount
        val initialSelfRev = session.scene.selfAttachmentRevision.value
        val initialStructRev = session.scene.structuralRevision.value
        val initialSnapshot = session.outfitsInventorySnapshot.value

        // 1. Unrelated region object churn + unrelated objectProperties flushes on WORN sub-view.
        val unrelatedProps = LinkedHashMap<UUID, ObjectPropertiesInfo>()
        for (i in 1..10) {
            val id = UUID.randomUUID()
            val localId = 10_000L + i
            session.scene.putObject(SimObject(localId = localId, fullId = id, position = Vec3(i.toFloat(), 0f, 20f)))
            session.scene.updateObjectLocal(localId) { it.copy(scale = Vec3(1f, 2f, 1f)) }
            unrelatedProps[id] = ObjectPropertiesInfo(objectId = id, name = "Region Prim $i")
        }
        emitObjectProperties(session, unrelatedProps)

        // 2. Unrelated inventory folder update.
        val textureItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = unrelatedFolderId,
            name = "Cobblestone Albedo",
            description = "",
            assetType = 0,
            invType = 0,
            assetId = UUID.randomUUID(),
        )
        val currentInv = session.inventory.value
        setInventory(
            session,
            currentInv.copy(
                items = currentInv.items + (unrelatedFolderId to listOf(textureItem)),
                loaded = currentInv.loaded + unrelatedFolderId,
            ),
        )
        composeRule.waitForIdle()

        assertTrue("Expected structuralRevision to advance on region churn", session.scene.structuralRevision.value > initialStructRev)
        assertEquals("Unrelated region churn must not increment selfAttachmentRevision", initialSelfRev, session.scene.selfAttachmentRevision.value)
        assertSame("Unrelated folder update must leave outfitsInventorySnapshot reference-equal", initialSnapshot, session.outfitsInventorySnapshot.value)
        assertEquals("Unrelated churn must trigger zero OutfitsAndWornTab recompositions", initialTab, observer.tabCount)
        assertEquals("Unrelated churn must trigger zero Hero recompositions", initialHero, observer.heroCount)
        assertEquals("Unrelated churn must trigger zero WORN sub-view recompositions", initialWorn, observer.wornCount)

        // 3. Local avatar attachment attach + point change + detach MUST increment selfAttachmentRevision
        //    and update wornAttachments / wornHudCount / selfComplexity immediately.
        val hudFullId = UUID.randomUUID()
        val hudItemId = UUID.randomUUID()
        val hudLocalId = 501L
        emitObjectProperties(
            session,
            unrelatedProps + (hudFullId to ObjectPropertiesInfo(objectId = hudFullId, name = "Tactical Radar HUD")),
        )
        session.scene.putObject(
            SimObject(
                localId = hudLocalId,
                fullId = hudFullId,
                parentId = selfLocalId,
                attachmentPoint = AttachmentPoint.HUD_TOP_RIGHT,
                attachItemId = hudItemId,
            ),
        )
        composeRule.waitForIdle()

        assertTrue(session.scene.selfAttachmentRevision.value > initialSelfRev)
        assertTrue(observer.wornCount > initialWorn)
        assertTrue(observer.heroCount > initialHero)
        assertEquals(initialTab, observer.tabCount)
        composeRule.onNodeWithTag("outfits_content_grid")
            .performScrollToNode(hasText("Tactical Radar HUD", substring = true))
        val _ = composeRule.onNodeWithText("Tactical Radar HUD", substring = true).assertExists()

        // Filter check: only the local attachment property is kept, none of the 10 unrelated region props.
        val filteredLocalProps = host.filterLocalAttachmentObjectProperties()
        assertEquals(setOf(hudFullId), filteredLocalProps.keys)

        // Move attachment from HUD to Chest (body attachment) -> selfComplexity reflects it.
        val revBeforeMove = session.scene.selfAttachmentRevision.value
        session.scene.updateObjectLocal(hudLocalId) { it.copy(attachmentPoint = 1) } // Chest
        composeRule.waitForIdle()
        assertTrue(session.scene.selfAttachmentRevision.value > revBeforeMove)
        val complexityAfterMove = host.resolveSelfAvatarComplexity(rendererReport = null)
        assertNotNull(complexityAfterMove)
        assertEquals(1, complexityAfterMove!!.attachmentCount)

        // 4. Switch to SAVED sub-view and verify unrelated region churn, unrelated inventory updates,
        //    AND selfAvatarComplexity updates trigger zero SAVED sub-view recompositions.
        host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "saved")
        composeRule.waitForIdle()

        val savedTabBefore = observer.tabCount
        val savedHeroBefore = observer.heroCount
        val savedSubViewBefore = observer.savedCount

        session.scene.putObject(SimObject(localId = 20_001L, fullId = UUID.randomUUID()))
        emitObjectProperties(
            session,
            unrelatedProps + (UUID.randomUUID() to ObjectPropertiesInfo(objectId = UUID.randomUUID(), name = "Unrelated Prop")),
        )
        host.updateSelfAvatarComplexity(
            AvatarComplexityReport(
                avatarId = selfId,
                localId = selfLocalId,
                score = 42_000,
                attachmentCount = 1,
                triangleEstimate = 10_000,
                isJellyDoll = false,
                attachments = emptyList(),
            ),
        )
        val invBeforeSavedChurn = session.inventory.value
        setInventory(
            session,
            invBeforeSavedChurn.copy(
                items = invBeforeSavedChurn.items + (
                    unrelatedFolderId to listOf(
                        textureItem,
                        textureItem.copy(id = UUID.randomUUID(), name = "Sand Normal"),
                    )
                    ),
                loaded = invBeforeSavedChurn.loaded + unrelatedFolderId,
            ),
        )
        composeRule.waitForIdle()

        assertEquals(savedTabBefore, observer.tabCount)
        assertTrue(observer.heroCount > savedHeroBefore)
        assertEquals(savedSubViewBefore, observer.savedCount)
    }

    @Test
    fun cofLinkTargetLoadAndRenameRefreshHeroAndWornViews() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val session = host.session
        session.scene.clear()
        setAgentId(session, selfId)

        val objectsFolderId = UUID.fromString("00000000-0000-4000-8000-000000000831")
        val cofAttachmentLinkId = UUID.fromString("00000000-0000-4000-8000-000000000832")
        val targetAttachmentId = UUID.fromString("00000000-0000-4000-8000-000000000833")

        val root = InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1)
        val cof = InventoryFolder(cofId, rootId, "Current Outfit", 46, 1)
        val myOutfits = InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1)
        val objectsFolder = InventoryFolder(objectsFolderId, rootId, "Objects", 6, 1)
        val cofLink = InventoryItem(
            id = cofAttachmentLinkId,
            parentId = cofId,
            name = "Unresolved Link Placeholder",
            description = "",
            assetType = 24,
            invType = 0,
            assetId = targetAttachmentId,
        )
        setInventory(
            session,
            InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to root,
                    cofId to cof,
                    myOutfitsId to myOutfits,
                    objectsFolderId to objectsFolder,
                ),
                items = mapOf(cofId to listOf(cofLink)),
                loaded = setOf(rootId, cofId, myOutfitsId),
            ),
        )

        val selfLocalId = 510L
        session.scene.putObject(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))
        host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "outfits")

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OutfitsAppearanceScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val initialRev = session.outfitsInventorySnapshot.value.linkTargetRevision
        composeRule.onNodeWithText("Plasma Visor", substring = true).assertDoesNotExist()

        // 1. Asynchronously load the COF AT_LINK target in Objects folder -> worn view & hero recompute.
        val resolvedAttachment = InventoryItem(
            id = targetAttachmentId,
            parentId = objectsFolderId,
            name = "Plasma Visor",
            description = "",
            assetType = 6,
            invType = 6,
            assetId = UUID.randomUUID(),
        )
        setInventory(
            session,
            session.inventory.value.copy(
                items = session.inventory.value.items + (objectsFolderId to listOf(resolvedAttachment)),
                loaded = session.inventory.value.loaded + objectsFolderId,
            ),
        )
        composeRule.waitForIdle()

        val revAfterLoad = session.outfitsInventorySnapshot.value.linkTargetRevision
        assertTrue("Expected linkTargetRevision to advance when COF link target loads", revAfterLoad > initialRev)
        composeRule.onNodeWithTag("outfits_content_grid")
            .performScrollToNode(hasText("Plasma Visor", substring = true))
        val _ = composeRule.onNodeWithText("Plasma Visor", substring = true).assertExists()

        // 2. Rename the COF link target -> worn view reflects the updated name immediately.
        setInventory(
            session,
            session.inventory.value.copy(
                items = session.inventory.value.items + (
                    objectsFolderId to listOf(resolvedAttachment.copy(name = "Plasma Visor Mk II"))
                    ),
            ),
        )
        composeRule.waitForIdle()

        assertTrue(
            "Expected linkTargetRevision to advance when COF link target renames",
            session.outfitsInventorySnapshot.value.linkTargetRevision > revAfterLoad,
        )
        composeRule.onNodeWithTag("outfits_content_grid")
            .performScrollToNode(hasText("Plasma Visor Mk II", substring = true))
        val _ = composeRule.onNodeWithText("Plasma Visor Mk II", substring = true).assertExists()
    }

    @Test
    fun ancestorFolderTrashAndRestoreRefreshSavedOutfitTrashBadgeAndControls() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val session = host.session
        session.scene.clear()
        setAgentId(session, selfId)

        val trashId = UUID.fromString("00000000-0000-4000-8000-000000000841")
        val wardrobeId = UUID.fromString("00000000-0000-4000-8000-000000000842")
        val jacketsId = UUID.fromString("00000000-0000-4000-8000-000000000843")
        val outfitLinkId = UUID.fromString("00000000-0000-4000-8000-000000000844")
        val jacketTargetId = UUID.fromString("00000000-0000-4000-8000-000000000845")

        val root = InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1)
        val cof = InventoryFolder(cofId, rootId, "Current Outfit", 46, 1)
        val myOutfits = InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1)
        val outfitA = InventoryFolder(outfitAId, myOutfitsId, "Cyber Streetwear", 47, 1)
        val trash = InventoryFolder(trashId, rootId, "Trash", 14, 1)
        val wardrobe = InventoryFolder(wardrobeId, rootId, "Wardrobe", 5, 1)
        val jackets = InventoryFolder(jacketsId, wardrobeId, "Jackets", 5, 1)

        val outfitLink = InventoryItem(
            id = outfitLinkId,
            parentId = outfitAId,
            name = "Neon Trench Link",
            description = "",
            assetType = 24,
            invType = 18,
            flags = 11,
            assetId = jacketTargetId,
        )
        val jacketTarget = InventoryItem(
            id = jacketTargetId,
            parentId = jacketsId,
            name = "Neon Trench Coat",
            description = "",
            assetType = 5,
            invType = 18,
            flags = 11,
            assetId = UUID.randomUUID(),
        )
        setInventory(
            session,
            InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to root,
                    cofId to cof,
                    myOutfitsId to myOutfits,
                    outfitAId to outfitA,
                    trashId to trash,
                    wardrobeId to wardrobe,
                    jacketsId to jackets,
                ),
                items = mapOf(
                    outfitAId to listOf(outfitLink),
                    jacketsId to listOf(jacketTarget),
                ),
                loaded = setOf(rootId, cofId, myOutfitsId, outfitAId, jacketsId),
            ),
        )

        host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "saved")

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OutfitsAppearanceScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        // Expand saved outfit card to inspect item row trash badge and Wear/Add controls.
        val _ = composeRule.onNodeWithTag("outfit_expand_$outfitAId").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("outfit_item_trash_badge_$outfitLinkId").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("outfit_item_primary_$outfitLinkId").assertExists()

        // 1. Move ancestor folder (Wardrobe) into Trash -> In Trash badge appears and Wear/Add is hidden.
        val revBeforeTrash = session.outfitsInventorySnapshot.value.linkTargetRevision
        setInventory(
            session,
            session.inventory.value.copy(
                folders = session.inventory.value.folders + (wardrobeId to wardrobe.copy(parentId = trashId)),
            ),
        )
        composeRule.waitForIdle()

        val revAfterTrash = session.outfitsInventorySnapshot.value.linkTargetRevision
        assertTrue("Expected linkTargetRevision to advance when ancestor folder moves to Trash", revAfterTrash > revBeforeTrash)
        val _ = composeRule.onNodeWithTag("outfit_item_trash_badge_$outfitLinkId").assertExists()
        composeRule.onNodeWithTag("outfit_item_primary_$outfitLinkId").assertDoesNotExist()

        // 2. Restore ancestor folder (Wardrobe) from Trash -> In Trash badge disappears and Wear/Add returns.
        setInventory(
            session,
            session.inventory.value.copy(
                folders = session.inventory.value.folders + (wardrobeId to wardrobe.copy(parentId = rootId)),
            ),
        )
        composeRule.waitForIdle()

        assertTrue(
            "Expected linkTargetRevision to advance when ancestor folder is restored from Trash",
            session.outfitsInventorySnapshot.value.linkTargetRevision > revAfterTrash,
        )
        composeRule.onNodeWithTag("outfit_item_trash_badge_$outfitLinkId").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("outfit_item_primary_$outfitLinkId").assertExists()
    }

    @Test
    fun protectedActiveBaseOutfitDisablesInPlaceUpdateChip() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val session = host.session
        session.scene.clear()
        setAgentId(session, selfId)
        setConnectionState(session, ConnectionState.CONNECTED)
        seedInventory(session)
        session.setUserProtectedFolderIds(emptySet())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "outfits")

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        OutfitsAppearanceScreen(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("outfits_save_in_place_button").assertIsEnabled()

            // Protecting the active base outfit disables the Update chip immediately.
            session.setUserProtectedFolderIds(setOf(outfitAId))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("outfits_save_in_place_button").assertIsNotEnabled()

            // Unprotecting re-enables the Update chip.
            session.setUserProtectedFolderIds(emptySet())
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("outfits_save_in_place_button").assertIsEnabled()
        } finally {
            session.setUserProtectedFolderIds(emptySet())
            setConnectionState(session, ConnectionState.DISCONNECTED)
        }
    }
}
