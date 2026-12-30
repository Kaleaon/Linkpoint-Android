package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.AvatarGroupEntry
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupMember
import app.linkpoint.core.model.GroupPowers
import app.linkpoint.core.model.GroupProfile
import app.linkpoint.core.model.GroupRoleData
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.ShoppingWishlistBudgetRollup
import app.linkpoint.viewer.data.ShoppingWishlistItem
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Robolectric Compose regression tests verifying [Modifier.compactChromeAdaptiveVerticalScroll]
 * and all ten phone sheets/dialogs that previously nested unguarded `verticalScroll` inside
 * adaptive `ThemedBottomSheet`, `ThemedToolPanel`, and `ThemedDialog` hosts.
 */
@OptIn(
    kotlinx.coroutines.ExperimentalCoroutinesApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class,
)
@RunWith(RobolectricTestRunner::class)
class CompactChromeAdaptiveVerticalScrollRobolectricTest {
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

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun adaptiveVerticalScrollModifier_omitsInnerScrollWhenUnifiedScrollActive() {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalCompactChromeUnifiedScroll provides true,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        Text("Outer Header", modifier = Modifier.testTag("outer_header"))
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .compactChromeAdaptiveVerticalScroll(columnScope = this),
                        ) {
                            repeat(12) { idx ->
                                Text(
                                    text = "Unified Row $idx",
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(40.dp)
                                        .testTag("unified_row_$idx"),
                                )
                            }
                        }
                        Text("Outer Footer", modifier = Modifier.testTag("outer_footer"))
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("outer_header").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("unified_row_11").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("outer_footer").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun adaptiveVerticalScrollModifier_keepsPinnedHeaderFooterAndInnerScrollOnPortrait() {
        var observedUnifiedScroll = true
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(modifier = Modifier.size(width = 411.dp, height = 400.dp)) {
                        observedUnifiedScroll = LocalCompactChromeUnifiedScroll.current
                        Text("Pinned Header", modifier = Modifier.testTag("pinned_header"))
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .compactChromeAdaptiveVerticalScroll(columnScope = this),
                        ) {
                            repeat(20) { idx ->
                                Text(
                                    text = "Scrollable Row $idx",
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(40.dp)
                                        .testTag("portrait_row_$idx"),
                                )
                            }
                        }
                        Text("Pinned Footer", modifier = Modifier.testTag("pinned_footer"))
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertFalse("Expected portrait layout to keep unified scroll disabled", observedUnifiedScroll)
        val _ = composeRule.onNodeWithTag("pinned_header").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("pinned_footer").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("portrait_row_19").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("pinned_header").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("pinned_footer").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun alphaBodyMapSheet_rendersWithoutCrashInCompactLandscapeAndUnifiedScroll() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalCompactChromeUnifiedScroll provides true,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AlphaBodyMapSheet(
                        host = host,
                        onDismiss = {},
                        previewDispatcher = UnconfinedTestDispatcher(),
                        onPushAlphaPreviewMasks = {},
                        onClearAlphaPreviewMasks = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("alpha_body_map_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("alpha_body_map_presets").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun shoppingWishlistDrawerContent_rendersWithoutCrashInCompactLandscapeAndUnifiedScroll() {
        val sampleItem = ShoppingWishlistItem(
            id = "wish-1",
            title = "Cyber Jacket",
            category = "Outerwear",
            priceLinden = 450,
            regionName = "Sandbox",
            x = 128,
            y = 128,
            z = 25,
            createdAtMs = 1_000L,
        )
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ThemedBottomSheet(
                        onDismissRequest = {},
                        title = "Shopping Wishlist",
                        scrollableBody = false,
                        archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
                        modifier = Modifier.testTag("shopping_wishlist_drawer"),
                    ) {
                        ShoppingWishlistDrawerContent(
                            items = listOf(sampleItem),
                            budgetRollup = ShoppingWishlistBudgetRollup(
                                plannedBuyLinden = 450,
                                buyCount = 1,
                            ),
                            onWearDemo = {},
                            onOpenDemoPicker = {},
                            onTeleport = {},
                            onToggleDecision = { _, _ -> },
                            onRemoveItem = {},
                            onLaunchBuyTour = {},
                            onRequestTrashSkipped = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("shopping_wishlist_content").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Cyber Jacket", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun profileInventoryTexturePickerDialog_loadingAndEmptyStates_renderCleanlyUnderUnifiedScroll() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        val rootId = UUID.randomUUID()
        val texturesId = UUID.randomUUID()
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                texturesId to InventoryFolder(texturesId, rootId, "Textures", 0, 1),
            ),
            loaded = setOf(rootId),
        )
        setSessionFlow(host.session, "_inventory", inv)
        host.setRlvaEnabled(false)

        // Loading state: never-completing fetch keeps loading skeleton branch mounted.
        val neverComplete = CompletableDeferred<Unit>()
        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalCompactChromeUnifiedScroll provides true,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(width = 640.dp, height = 200.dp)) {
                        InventoryTexturePickerDialog(
                            host = host,
                            slot = ProfilePortraitSlot.SECOND_LIFE,
                            onSelectTexture = {},
                            onDismiss = {},
                            filterDispatcher = UnconfinedTestDispatcher(),
                            onFetchFolders = { neverComplete.await() },
                            onFetchFolder = { _, _ -> neverComplete.await() },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("profile_texture_picker_dialog").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun profileInventoryTexturePickerDialog_emptyState_rendersCleanlyUnderUnifiedScroll() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        val rootId = UUID.randomUUID()
        val texturesId = UUID.randomUUID()
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                texturesId to InventoryFolder(texturesId, rootId, "Textures", 0, 1),
            ),
            loaded = setOf(rootId, texturesId),
        )
        setSessionFlow(host.session, "_inventory", inv)
        host.setRlvaEnabled(false)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalCompactChromeUnifiedScroll provides true,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(width = 640.dp, height = 200.dp)) {
                        InventoryTexturePickerDialog(
                            host = host,
                            slot = ProfilePortraitSlot.SECOND_LIFE,
                            onSelectTexture = {},
                            onDismiss = {},
                            filterDispatcher = UnconfinedTestDispatcher(),
                            onFetchFolders = {},
                            onFetchFolder = { _, _ -> },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("profile_texture_picker_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("profile_texture_picker_load_btn").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun profileGroupInspectorDialog_loadingState_rendersCleanlyUnderUnifiedScroll() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        val groupId = UUID.randomUUID()
        val neverLoaded = CompletableDeferred<GroupProfile?>()

        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalCompactChromeUnifiedScroll provides true,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(width = 640.dp, height = 200.dp)) {
                        ProfileGroupInspectorDialog(
                            host = host,
                            group = AvatarGroupEntry(groupId = groupId, groupName = "Builders Guild"),
                            onDismiss = {},
                            loadGroupProfile = { neverLoaded.await() },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("profile_group_inspector_dialog").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun profileGroupInspectorDialog_loadedCharterState_rendersCleanlyUnderUnifiedScroll() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        val groupId = UUID.randomUUID()
        val loadedProfile = GroupProfile(
            groupId = groupId,
            name = "Builders Guild",
            charter = "Weekly mesh workshops and sandbox critiques for residents across all regions.",
            memberTitle = "Builder",
            founderId = UUID.randomUUID(),
            insigniaId = UUID(0L, 0L),
            membershipFee = 0,
            openEnrollment = true,
            memberCount = 42,
            roleCount = 3,
        )

        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalCompactChromeUnifiedScroll provides true,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(width = 640.dp, height = 200.dp)) {
                        ProfileGroupInspectorDialog(
                            host = host,
                            group = AvatarGroupEntry(groupId = groupId, groupName = "Builders Guild"),
                            onDismiss = {},
                            loadGroupProfile = { loadedProfile },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("profile_group_inspector_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Weekly mesh workshops", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun presenceSettingsDialog_rendersCleanlyInCompactLandscapeAndUnifiedScroll() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalCompactChromeUnifiedScroll provides true,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(width = 640.dp, height = 200.dp)) {
                        PresenceSettingsDialog(
                            host = host,
                            onDismiss = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("presence_settings_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("presence_settings_close").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun roleEditorDialog_rendersCleanlyInCompactLandscapeAndUnifiedScroll() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        val groupId = UUID.randomUUID()

        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalCompactChromeUnifiedScroll provides true,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(width = 640.dp, height = 200.dp)) {
                        RoleEditorDialog(
                            host = host,
                            groupId = groupId,
                            existingRole = null,
                            isOwnersRole = false,
                            effectivePowers = GroupPowers.ROLE_CREATE or GroupPowers.ROLE_PROPERTIES or GroupPowers.ROLE_CHANGE_ACTIONS,
                            onDismiss = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("group_role_save_button").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun banResidentDialog_rendersCleanlyInCompactLandscapeAndUnifiedScroll() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        val memberId = UUID.randomUUID()
        val selfId = UUID.randomUUID()

        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalCompactChromeUnifiedScroll provides true,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(width = 640.dp, height = 200.dp)) {
                        BanResidentDialog(
                            host = host,
                            knownNames = mapOf(memberId to "Alex Resident"),
                            protectedIds = setOf(selfId),
                            onSelectResident = { _, _ -> },
                            onDismiss = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("group_ban_resident_input").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun assignMemberRolesDialog_rendersCleanlyInCompactLandscapeAndUnifiedScroll() {
        val ownerRoleId = UUID.randomUUID()
        val memberId = UUID.randomUUID()
        val selfId = UUID.randomUUID()

        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalCompactChromeUnifiedScroll provides true,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(width = 640.dp, height = 200.dp)) {
                        AssignMemberRolesDialog(
                            member = GroupMember(
                                agentId = memberId,
                                contribution = 0,
                                onlineStatus = "Online",
                                agentPowers = 0L,
                                title = "Member",
                                isOwner = false,
                            ),
                            memberName = "Alex Resident",
                            roles = listOf(
                                GroupRoleData(
                                    roleId = ownerRoleId,
                                    name = "Officers",
                                    title = "Officer",
                                    description = "Group officers",
                                    powers = GroupPowers.ROLE_ASSIGN_MEMBER,
                                    memberCount = 2,
                                ),
                            ),
                            initialAssignedRoleIds = emptySet(),
                            ownerRoleId = ownerRoleId,
                            selfId = selfId,
                            effectivePowers = GroupPowers.ROLE_ASSIGN_MEMBER or GroupPowers.ROLE_REMOVE_MEMBER,
                            onSave = { _, _ -> null },
                            onDismiss = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("group_assign_roles_save_button").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun editGroupInfoDialog_rendersCleanlyInCompactLandscapeAndUnifiedScroll() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        val groupId = UUID.randomUUID()

        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalCompactChromeUnifiedScroll provides true,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(width = 640.dp, height = 200.dp)) {
                        EditGroupInfoDialog(
                            host = host,
                            group = GroupInfo(id = groupId, name = "Builders Guild", acceptNotices = true),
                            profile = null,
                            onDismiss = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("group_edit_charter_input").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun createGroupDialog_rendersCleanlyInCompactLandscapeAndUnifiedScroll() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalCompactChromeUnifiedScroll provides true,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(width = 640.dp, height = 200.dp)) {
                        CreateGroupDialog(
                            host = host,
                            onDismiss = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("group_create_submit_button").assertIsDisplayed()
    }
}
