package app.linkpoint.viewer.ui

import android.content.ClipboardManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.AvatarName
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.SnapshotJournalEntry
import app.linkpoint.viewer.data.SnapshotJournalStore
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.SnapshotOutfitCredit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w480dp-h1400dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SnapshotOutfitCreditsTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun collectSnapshotOutfitCreditsFiltersHudsByDefaultAndHandlesUncachedCreators() {
        val folderId = UUID.randomUUID()
        val hairCreatorId = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val jacketCreatorId = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val uncachedCreatorId = UUID.fromString("33333333-3333-3333-3333-333333333333")
        val hudCreatorId = UUID.fromString("44444444-4444-4444-4444-444444444444")

        val jacketItemId = UUID.randomUUID()
        val hairAttachId = UUID.randomUUID()
        val ringAttachId = UUID.randomUUID()
        val hudAttachId = UUID.randomUUID()

        val inventory = InventoryState(
            items = mapOf(
                folderId to listOf(
                    InventoryItem(
                        id = jacketItemId,
                        parentId = folderId,
                        name = "Velvet Moto Jacket",
                        assetType = 5,
                        invType = 18,
                        description = "",
                        assetId = UUID.randomUUID(),
                        creatorId = jacketCreatorId,
                    ),
                    InventoryItem(
                        id = hairAttachId,
                        parentId = folderId,
                        name = "Cascading Waves Hair",
                        assetType = 6,
                        invType = 6,
                        description = "",
                        assetId = UUID.randomUUID(),
                        creatorId = hairCreatorId,
                    ),
                    InventoryItem(
                        id = ringAttachId,
                        parentId = folderId,
                        name = "Signet Ring",
                        assetType = 6,
                        invType = 6,
                        description = "",
                        assetId = UUID.randomUUID(),
                        creatorId = uncachedCreatorId,
                    ),
                    InventoryItem(
                        id = hudAttachId,
                        parentId = folderId,
                        name = "Private AO HUD",
                        assetType = 6,
                        invType = 6,
                        description = "",
                        assetId = UUID.randomUUID(),
                        creatorId = hudCreatorId,
                    ),
                ),
            ),
        )
        val wornWearables = mapOf(
            WearableType.JACKET to listOf(
                WornWearable(
                    wearableType = WearableType.JACKET,
                    itemId = jacketItemId,
                    name = "Velvet Moto Jacket",
                ),
            ),
        )
        val liveSceneAttachments = listOf(
            SimObject(
                localId = 101L,
                parentId = 1L,
                attachmentPoint = 2, // Skull (non-HUD)
                attachItemId = hairAttachId,
            ),
            SimObject(
                localId = 102L,
                parentId = 1L,
                attachmentPoint = AttachmentPoint.HUD_CENTER, // HUD
                attachItemId = hudAttachId,
            ),
        )
        val avatarNames = mapOf(
            hairCreatorId to AvatarName(
                agentId = hairCreatorId,
                username = "luna.studio",
                displayName = "Luna Studio",
                legacyFirstName = "Luna",
                legacyLastName = "Resident",
                isDisplayNameDefault = false,
            ),
        )
        val knownNames = mapOf(
            jacketCreatorId to "Vespera Designs",
            hudCreatorId to "HudCorp",
        )

        val captured = collectSnapshotOutfitCredits(
            wornWearables = wornWearables,
            wornAttachmentIds = setOf(ringAttachId, hairAttachId),
            inventory = inventory,
            avatarNames = avatarNames,
            knownNames = knownNames,
            resolveAttachmentPointId = { id -> if (id == ringAttachId) 41 else null },
            liveSceneAttachments = liveSceneAttachments,
        )

        assertEquals(4, captured.size)
        val jacket = captured.first { it.itemName == "Velvet Moto Jacket" }
        assertEquals("Jacket", jacket.slot)
        assertEquals("Vespera Designs", jacket.creatorName)
        assertFalse(jacket.isHud)
        assertTrue(jacket.included)

        val hair = captured.first { it.itemName == "Cascading Waves Hair" }
        assertEquals("Skull", hair.slot)
        assertEquals("Luna Studio", hair.creatorName)
        assertFalse(hair.isHud)
        assertTrue(hair.included)

        val ring = captured.first { it.itemName == "Signet Ring" }
        assertEquals("Left Ring Finger", ring.slot)
        assertNull("Uncached creator must safely fall back to null without blocking", ring.creatorName)
        assertEquals(uncachedCreatorId.toString(), ring.creatorId)
        assertTrue(ring.included)

        val hud = captured.first { it.itemName == "Private AO HUD" }
        assertTrue(hud.isHud)
        assertFalse("HUD attachments must be excluded by default", hud.included)

        // When uncached creator name later arrives, refresh preserves user selection flags
        val toggled = captured.map { if (it.itemName == "Velvet Moto Jacket") it.copy(included = false) else it }
        val refreshed = refreshCachedCreatorNames(
            credits = toggled,
            avatarNames = avatarNames,
            knownNames = knownNames + (uncachedCreatorId to "Silvercraft"),
        )
        assertEquals("Silvercraft", refreshed.first { it.itemName == "Signet Ring" }.creatorName)
        assertFalse(refreshed.first { it.itemName == "Velvet Moto Jacket" }.included)
    }

    @Test
    fun outfitCreditsEditorExcludesHudsByDefaultAndCopiesSelectedStyleCard() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var includeOutfitCredits by mutableStateOf(false)
        var credits by mutableStateOf(
            listOf(
                SnapshotOutfitCredit(
                    itemName = "Starlight Hair",
                    slot = "Skull",
                    creatorName = "Luna Studio",
                    isHud = false,
                    included = true,
                ),
                SnapshotOutfitCredit(
                    itemName = "Denim Jacket",
                    slot = "Jacket",
                    creatorName = "Vespera",
                    isHud = false,
                    included = true,
                ),
                SnapshotOutfitCredit(
                    itemName = "Private HUD",
                    slot = "HUD · Top",
                    creatorName = "HudCorp",
                    isHud = true,
                    included = false,
                ),
            ),
        )
        var feedback: String? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    SnapshotPreviewOutfitCreditsSection(
                        includeOutfitCredits = includeOutfitCredits,
                        onIncludeOutfitCreditsChange = { includeOutfitCredits = it },
                        outfitCredits = credits,
                        onToggleCreditIncluded = { idx, checked ->
                            credits = credits.toMutableList().apply {
                                this[idx] = this[idx].copy(included = checked)
                            }
                        },
                        enabled = true,
                        onCopyStyleCardFeedback = { feedback = it },
                        performHaptic = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Editor hidden until opted in
        composeRule.onNodeWithTag("snapshot_preview_outfit_credits_editor").assertDoesNotExist()

        // Opt in
        val _ = composeRule.onNodeWithTag("snapshot_preview_include_outfit_credits_toggle")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("snapshot_preview_outfit_credits_editor").assertIsDisplayed()

        // HUD item is hidden by default
        composeRule.onNodeWithTag("snapshot_preview_outfit_credit_item_2").assertDoesNotExist()

        // Uncheck Denim Jacket and copy style card
        val _ = composeRule.onNodeWithTag("snapshot_preview_outfit_credit_item_1")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("snapshot_preview_copy_style_card")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val clipboard = app.getSystemService(ClipboardManager::class.java)
        val copied = clipboard?.primaryClip?.getItemAt(0)?.text?.toString()
        assertNotNull(copied)
        assertTrue(copied!!.contains("Skull: Starlight Hair by Luna Studio"))
        assertFalse(copied.contains("Denim Jacket"))
        assertFalse(copied.contains("Private HUD"))
        assertNotNull(feedback)

        // Expand HUDs and opt in HUD item explicitly
        val _ = composeRule.onNodeWithTag("snapshot_preview_outfit_credits_toggle_huds")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("snapshot_preview_outfit_credit_item_2")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("snapshot_preview_copy_style_card")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val copiedWithHud = clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
        assertTrue(copiedWithHud.contains("HUD · Top: Private HUD by HudCorp"))
    }

    @Test
    fun worldMapPhotoMemorySheetDisplaysAndCopiesPreservedStyleCard() {
        val journalStore = SnapshotJournalStore(tempFolder.newFolder("photo_memory_style_card"))
        val entry = SnapshotJournalEntry(
            id = UUID.randomUUID(),
            contentUri = "content://media/external/images/media/900",
            fileName = "lookbook.jpg",
            format = "JPEG",
            is360Panorama = false,
            capturedAtEpochMs = 1_700_010_000_000L,
            regionName = "Ahern",
            parcelName = "Gallery",
            x = 128,
            y = 128,
            z = 25,
            gridX = 1000,
            gridY = 1000,
            slurl = "https://maps.secondlife.com/secondlife/Ahern/128/128/25",
            outfitCredits = listOf(
                SnapshotOutfitCredit(
                    itemName = "Starlight Hair",
                    slot = "Skull",
                    creatorName = "Luna Studio",
                    included = true,
                ),
            ),
        )
        val pin = WorldMapPhotoMemoryLogic.groupByRegion(listOf(entry)).single()
        var copiedCard: String? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldMapPhotoMemorySheet(
                    pin = pin,
                    accountScope = "agni_test",
                    journalStore = journalStore,
                    onTeleport = {},
                    onCopySlurl = {},
                    onRemoveEntry = {},
                    onDismiss = {},
                    onCopyStyleCard = { copiedCard = it },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_map_photo_memory_outfit_credits")
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_map_photo_memory_copy_style_card")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val card = checkNotNull(copiedCard)
        assertTrue(card.contains("Outfit Credits:"))
        assertTrue(card.contains("Skull: Starlight Hair by Luna Studio"))
    }
}
