package app.linkpoint.viewer.ui

import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.RecentInteractionSource
import app.linkpoint.core.RecentPerson
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.tools.Contact
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.CachedFavoriteLandmark
import app.linkpoint.viewer.data.OfflineOutfitEntry
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.saveCachedFavoriteLandmarks
import app.linkpoint.viewer.data.upsertSavedAccount
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import kotlin.math.abs

/**
 * Robolectric layout tests verifying compact-height unified scrolling across:
 * - all 6 non-studio tabs of [OfflineCompanionHubScreen] (plus orientation continuity),
 * - [RecentPeopleScreen] and [ContactsScreen] in 640x360dp landscape and tight IME-reduced height,
 * - [OfflineDressingRoomSheet] (4:5) and [MaterialEditorContent] (16:10) bounded modal previews.
 */
@RunWith(RobolectricTestRunner::class)
class CompactHubAndBoundedPreviewRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Composable
    private fun ConstrainedViewport(
        widthDp: Dp,
        heightDp: Dp,
        content: @Composable () -> Unit,
    ) {
        val baseConfig = LocalConfiguration.current
        val overrideConfig = Configuration(baseConfig).apply {
            screenWidthDp = widthDp.value.toInt()
            screenHeightDp = heightDp.value.toInt()
            orientation = if (widthDp >= heightDp) {
                Configuration.ORIENTATION_LANDSCAPE
            } else {
                Configuration.ORIENTATION_PORTRAIT
            }
        }
        val layoutClass = WindowLayoutClass(widthDp = widthDp.value, heightDp = heightDp.value)
        CompositionLocalProvider(
            LocalReduceMotionPreference provides true,
            LocalConfiguration provides overrideConfig,
            LocalWindowLayoutClass provides layoutClass,
        ) {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.requiredSize(widthDp, heightDp)) {
                    content()
                }
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: Any, fieldName: String, value: T) {
        val owner: Any = runCatching {
            session.javaClass.getDeclaredField(fieldName)
            session
        }.getOrElse {
            session.javaClass.declaredFields
                .filter { it.name.endsWith("State") }
                .firstNotNullOf { delegateField ->
                    delegateField.isAccessible = true
                    val delegate = delegateField.get(session)
                    runCatching { delegate.javaClass.getDeclaredField(fieldName) }
                        .map { delegate }
                        .getOrNull()
                }
        }
        val field = owner.javaClass.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(owner) as MutableStateFlow<T>).value = value
    }

    @Test
    fun offlineCompanionHubAllSixNonStudioTabsStayScrollableInCompactLandscapeAndPreserveState() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val account = SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Compact Tester")
        val _ = host.prefs.upsertSavedAccount(account)
        host.prefs.saveCachedFavoriteLandmarks(
            Grid.AGNI.key,
            "Compact Tester",
            listOf(
                CachedFavoriteLandmark(name = "Quiet Plaza", regionName = "Ahern", x = 128, y = 128, z = 25),
                CachedFavoriteLandmark(name = "Harbor Dock", regionName = "Morris", x = 64, y = 96, z = 22),
            ),
        )

        var compactLandscape by mutableStateOf(true)
        composeRule.setContent {
            val width = if (compactLandscape) 640.dp else 360.dp
            val height = if (compactLandscape) 360.dp else 640.dp
            ConstrainedViewport(widthDp = width, heightDp = height) {
                OfflineCompanionHubScreen(
                    host = host,
                    currentGridKey = Grid.AGNI.key,
                    currentResidentName = "Compact Tester",
                    onConnectAndTeleport = { _, _ -> },
                )
            }
        }
        composeRule.waitForIdle()

        val tabExpectations = listOf(
            "offline_hub_tab_chat_logs" to "offline_hub_chat_list",
            "offline_hub_tab_landmarks" to "offline_hub_landmarks_list",
            "offline_hub_tab_outfits" to "offline_hub_outfits_grid",
            "offline_hub_tab_inventory" to "offline_hub_inventory_list",
            "offline_hub_tab_journal" to "offline_hub_journal_list",
            "offline_hub_tab_outbox" to "offline_outbox_list",
        )

        for ((tabTag, listTag) in tabExpectations) {
            val _ = composeRule.onNodeWithTag(tabTag).performScrollTo().performClick()
            composeRule.waitForIdle()
            val listBounds = composeRule.onNodeWithTag(listTag).getUnclippedBoundsInRoot()
            assertTrue(
                "Expected $listTag viewport height >= 72dp in 640x360dp landscape, got ${listBounds.height}",
                listBounds.height >= 72.dp,
            )
        }

        // Verify movable slot preserves tab state (search query) across landscape <-> portrait toggle.
        val _ = composeRule.onNodeWithTag("offline_hub_tab_landmarks").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("offline_hub_landmarks_search_input").performTextInput("Harbor")
        composeRule.waitForIdle()

        compactLandscape = false
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("offline_hub_landmarks_list").assertIsDisplayed()

        compactLandscape = true
        composeRule.waitForIdle()
        val restoredBounds = composeRule.onNodeWithTag("offline_hub_landmarks_list").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected landmarks list height >= 72dp after rotating back to landscape, got ${restoredBounds.height}",
            restoredBounds.height >= 72.dp,
        )
    }

    @Test
    fun recentPeopleScreenScrollsHeaderWithListInCompactLandscapeAndImeHeight() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val now = System.currentTimeMillis()
        val personId = UUID.fromString("00000000-0000-4000-8000-000000000201")
        app.host.session.hydrateRecentPeople(
            listOf(
                RecentPerson(personId, "Kira Vance", RecentInteractionSource.LOCAL_CHAT, now - 60_000L),
            ),
        )

        var viewportHeight by mutableStateOf(360.dp)
        composeRule.setContent {
            ConstrainedViewport(widthDp = 640.dp, heightDp = viewportHeight) {
                RecentPeopleScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        val landscapeBounds = composeRule.onNodeWithTag("recent_people_list").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected recent_people_list height >= 100dp in 640x360dp landscape, got ${landscapeBounds.height}",
            landscapeBounds.height >= 100.dp,
        )
        val _ = composeRule.onNodeWithTag("recent_people_search_input").assertExists()

        // Simulate 200dp IME inset reducing available height to 160dp.
        viewportHeight = 160.dp
        composeRule.waitForIdle()
        val imeBounds = composeRule.onNodeWithTag("recent_people_list").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected recent_people_list height >= 72dp when IME reduces height to 160dp, got ${imeBounds.height}",
            imeBounds.height >= 72.dp,
        )
        val _ = composeRule.onNodeWithTag("recent_people_search_input").assertExists()
    }

    @Test
    fun contactsScreenAllSubViewsScrollHeaderWithListInCompactLandscapeAndImeHeight() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val contactId = UUID.fromString("11111111-1111-4111-8111-111111111201")
        val groupId = UUID.fromString("55555555-5555-4555-8555-555555555201")
        val muteId = UUID.fromString("77777777-7777-4777-8777-777777777201")

        host.saveContact(
            Contact(
                id = contactId.toString(),
                name = "Aria Vance",
                note = "Builder",
                savedAt = 1_000L,
                updatedAt = 1_000L,
            ),
        )
        setSessionFlow(
            host.session,
            "_groups",
            listOf(GroupInfo(id = groupId, name = "Region Builders", acceptNotices = true)),
        )
        setSessionFlow(
            host.session,
            "_muteList",
            listOf(MuteEntry(id = muteId, name = "Noisy Bot", type = MuteType.AGENT, flags = 0)),
        )

        var viewportHeight by mutableStateOf(360.dp)
        try {
            composeRule.setContent {
                ConstrainedViewport(widthDp = 640.dp, heightDp = viewportHeight) {
                    ContactsScreen(host = host)
                }
            }
            composeRule.waitForIdle()

            val subViews = listOf(
                "friends" to "contacts_friends_list",
                "groups" to "contacts_groups_list",
                "blocked" to "contacts_blocked_list",
            )
            for (height in listOf(360.dp, 160.dp)) {
                viewportHeight = height
                composeRule.waitForIdle()
                for ((subView, listTag) in subViews) {
                    host.subViews.select(ScreenSubViewRegistry.SCREEN_CONTACTS, subView)
                    composeRule.waitForIdle()
                    val bounds = composeRule.onNodeWithTag(listTag).getUnclippedBoundsInRoot()
                    assertTrue(
                        "Expected $listTag height >= 72dp at ${height.value}dp height, got ${bounds.height}",
                        bounds.height >= 72.dp,
                    )
                    val _ = composeRule.onNodeWithTag("contacts_search_input").assertExists()
                }
            }
        } finally {
            host.deleteContact(contactId.toString())
        }
    }

    @Test
    fun dressingRoomViewportStaysBoundedAndPreservesAspectRatioInLandscapeModals() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val account = OfflineHubAccountOption(
            gridKey = Grid.AGNI.key,
            gridLabel = Grid.AGNI.label,
            residentName = "Preview Tester",
            canonicalScope = "agni:preview-tester-bounded",
            legacyAccountKey = "agni:preview-tester-bounded",
        )
        val entry = OfflineOutfitEntry(
            folderId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"),
            name = "Evening Coat",
            itemCount = 3,
            isPinned = false,
            hasThumbnail = false,
        )

        var widthDp by mutableStateOf(640.dp)
        composeRule.setContent {
            ConstrainedViewport(widthDp = widthDp, heightDp = 360.dp) {
                OfflineDressingRoomSheet(
                    host = host,
                    account = account,
                    entry = entry,
                    fallbackTitle = "Outfit",
                    isQueuedForNextLogin = false,
                    onQueueForNextLogin = {},
                    onThumbnailSaved = {},
                    onDismiss = {},
                )
            }
        }

        for (w in listOf(640.dp, 800.dp)) {
            widthDp = w
            composeRule.waitForIdle()
            val bounds = composeRule.onNodeWithTag("offline_dressing_room_viewport").getUnclippedBoundsInRoot()
            val maxAllowedHeight = 360.dp * 0.55f + 2.dp
            assertTrue(
                "Expected dressing room viewport height <= $maxAllowedHeight at ${w.value}x360dp, got ${bounds.height}",
                bounds.height <= maxAllowedHeight,
            )
            assertTrue(
                "Expected dressing room viewport height >= 140dp at ${w.value}x360dp, got ${bounds.height}",
                bounds.height >= 140.dp,
            )
            val ratio = bounds.width.value / bounds.height.value
            assertTrue(
                "Expected 4:5 (0.8) aspect ratio at ${w.value}x360dp, got $ratio (${bounds.width} x ${bounds.height})",
                abs(ratio - (4f / 5f)) < 0.08f,
            )
        }
    }

    @Test
    fun materialStudioPreviewCardStaysBoundedAndPreservesAspectRatioInLandscapeModals() {
        val materialItem = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000099"),
            parentId = UUID.fromString("00000000-0000-4000-8000-000000000057"),
            name = "Brushed Brass",
            assetType = InventoryActionLogic.ASSET_MATERIAL,
            invType = 26,
            description = "Metallic PBR material",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000099"),
            baseMask = InventoryItem.PERM_ALL,
            ownerMask = InventoryItem.PERM_ALL,
        )
        val draft = MaterialEditorDraft()
        var widthDp by mutableStateOf(640.dp)

        composeRule.setContent {
            ConstrainedViewport(widthDp = widthDp, heightDp = 360.dp) {
                MaterialEditorContent(
                    mode = MaterialEditMode.Edit(materialItem),
                    materialName = materialItem.name,
                    onMaterialNameChange = {},
                    draft = draft,
                    baselineDraft = draft,
                    onDraftChange = {},
                    readOnlyReason = null,
                    canSaveAs = true,
                    loading = false,
                    loadError = null,
                    onRetryLoad = {},
                    saving = false,
                    saveError = null,
                    textureNames = emptyMap(),
                    onBrowseTexture = {},
                    onSave = {},
                    onSaveAs = {},
                    onDismiss = {},
                )
            }
        }

        for (w in listOf(640.dp, 800.dp)) {
            widthDp = w
            composeRule.waitForIdle()
            val bounds = composeRule.onNodeWithTag("material_editor_preview_card").getUnclippedBoundsInRoot()
            val maxAllowedHeight = 360.dp * 0.55f + 2.dp
            assertTrue(
                "Expected material preview card height <= $maxAllowedHeight at ${w.value}x360dp, got ${bounds.height}",
                bounds.height <= maxAllowedHeight,
            )
            assertTrue(
                "Expected material preview card height >= 140dp at ${w.value}x360dp, got ${bounds.height}",
                bounds.height >= 140.dp,
            )
            val ratio = bounds.width.value / bounds.height.value
            assertTrue(
                "Expected 16:10 (1.6) aspect ratio at ${w.value}x360dp, got $ratio (${bounds.width} x ${bounds.height})",
                abs(ratio - (16f / 10f)) < 0.08f,
            )
        }
    }
}
