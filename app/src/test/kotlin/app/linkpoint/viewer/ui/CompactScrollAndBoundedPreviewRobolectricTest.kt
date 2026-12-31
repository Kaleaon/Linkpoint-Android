package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.RecentInteractionSource
import app.linkpoint.core.RecentPerson
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.tools.Contact
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.upsertSavedAccount
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.ViewportBoundedPreviewContainer
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.UUID
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
class CompactScrollAndBoundedPreviewRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: TestLinkpointApp
    private lateinit var host: ViewerHost

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        host = app.host
    }

    private fun hasVerticalScrollAncestor(tag: String): Boolean {
        var current = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().parent
        while (current != null) {
            if (SemanticsProperties.VerticalScrollAxisRange in current.config) {
                return true
            }
            current = current.parent
        }
        return false
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: Any, fieldName: String, value: T) {
        val owner: Any = runCatching {
            val _ = session.javaClass.getDeclaredField(fieldName)
            session
        }.getOrElse {
            session.javaClass.declaredFields
                .filter { it.name.endsWith("State") }
                .firstNotNullOf { delegateField ->
                    delegateField.isAccessible = true
                    val delegate = delegateField.get(session)
                    runCatching { val _ = delegate.javaClass.getDeclaredField(fieldName) }
                        .map { delegate }
                        .getOrNull()
                }
        }
        val field = owner.javaClass.getDeclaredField(fieldName)
        field.isAccessible = true
        val flow = field.get(owner) as MutableStateFlow<T>
        flow.value = value
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun offlineCompanionHubUnifiedScrollCoversAllSixNonStudioTabsAndPreservesState() {
        host.prefs.upsertSavedAccount(
            SavedAccountProfile(
                gridKey = Grid.AGNI.key,
                gridLabel = Grid.AGNI.label,
                residentName = "Compact Tester",
            ),
        )
        val compactLayout = classifyWindowLayout(640f, 360f, WindowPostureState.FLAT)
        val portraitLayout = classifyWindowLayout(412f, 915f, WindowPostureState.FLAT)
        var activeLayout by mutableStateOf(compactLayout)
        var viewportWidth by mutableStateOf(640.dp)
        var viewportHeight by mutableStateOf(360.dp)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalWindowLayoutClass provides activeLayout) {
                    Box(modifier = Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        OfflineCompanionHubScreen(
                            host = host,
                            currentGridKey = Grid.AGNI.key,
                            currentResidentName = "Compact Tester",
                            onConnectAndTeleport = { _, _ -> },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val nonStudioTabs = listOf(
            "offline_hub_tab_chat_logs" to "offline_hub_chat_tab",
            "offline_hub_tab_landmarks" to "offline_hub_landmarks_tab",
            "offline_hub_tab_outfits" to "offline_hub_outfits_tab",
            "offline_hub_tab_inventory" to "offline_hub_inventory_tab",
            "offline_hub_tab_journal" to "offline_hub_journal_tab",
            "offline_hub_tab_outbox" to "offline_hub_outbox_tab",
        )

        for ((tabChipTag, tabRootTag) in nonStudioTabs) {
            val _ = composeRule.onNodeWithTag(tabChipTag).performClick()
            composeRule.waitForIdle()

            assertTrue(
                "Expected hub tab bar to scroll inside unified container for $tabChipTag",
                hasVerticalScrollAncestor("offline_hub_tabs"),
            )
            val _ = composeRule.onNodeWithTag(tabRootTag).assertHeightIsAtLeast(72.dp)
        }

        // Verify state continuity across compact landscape <-> tall portrait via rememberMovableSlot.
        val _ = composeRule.onNodeWithTag("offline_hub_tab_landmarks").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("offline_hub_landmarks_search_input").performTextInput("Sandbox")
        composeRule.waitForIdle()

        activeLayout = portraitLayout
        viewportWidth = 412.dp
        viewportHeight = 915.dp
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("offline_hub_landmarks_search_input")
            .assertTextContains("Sandbox", substring = true)
        assertFalse(
            "Tall portrait should keep hub tab bar pinned outside vertical scroll",
            hasVerticalScrollAncestor("offline_hub_tabs"),
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun recentPeopleScreenFoldsControlsHeaderIntoLazyColumnOnCompactHeightAndIme() {
        val now = System.currentTimeMillis()
        val people = (1..8).map { idx ->
            RecentPerson(
                id = UUID.fromString("00000000-0000-4000-8000-00000000020$idx"),
                name = "Resident $idx",
                source = RecentInteractionSource.LOCAL_CHAT,
                lastSeenAtMs = now - idx * 60_000L,
            )
        }
        host.session.hydrateRecentPeople(people)

        val compactLayout = classifyWindowLayout(640f, 360f, WindowPostureState.FLAT)
        var viewportHeight by mutableStateOf(360.dp)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalWindowLayoutClass provides compactLayout) {
                    Box(modifier = Modifier.size(width = 640.dp, height = viewportHeight)) {
                        RecentPeopleScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertTrue(
            "Compact landscape should fold RecentPeopleControlsHeader into recent_people_list",
            hasVerticalScrollAncestor("recent_people_search_input"),
        )
        val _ = composeRule.onNodeWithTag("recent_people_list")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(72.dp)

        // Simulate 200dp IME shrinking available height on 640x360dp (160dp remaining).
        viewportHeight = 160.dp
        composeRule.waitForIdle()
        assertTrue(
            "Compact landscape with 200dp IME should keep controls header folded into list",
            hasVerticalScrollAncestor("recent_people_search_input"),
        )
        val _ = composeRule.onNodeWithTag("recent_people_list").assertHeightIsAtLeast(72.dp)
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun recentPeopleScreenKeepsControlsHeaderPinnedOnTallPortrait() {
        val now = System.currentTimeMillis()
        host.session.hydrateRecentPeople(
            listOf(
                RecentPerson(
                    id = UUID.fromString("00000000-0000-4000-8000-000000000211"),
                    name = "Portrait Resident",
                    source = RecentInteractionSource.LOCAL_CHAT,
                    lastSeenAtMs = now - 60_000L,
                ),
            ),
        )
        val portraitLayout = classifyWindowLayout(412f, 915f, WindowPostureState.FLAT)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalWindowLayoutClass provides portraitLayout) {
                    Box(modifier = Modifier.size(width = 412.dp, height = 915.dp)) {
                        RecentPeopleScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertFalse(
            "Tall portrait should keep RecentPeopleControlsHeader pinned above recent_people_list",
            hasVerticalScrollAncestor("recent_people_search_input"),
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun contactsScreenFoldsFilterStripAndHeaderIntoAllThreeSubViewLists() {
        val contactId = UUID.fromString("11111111-1111-4111-8111-111111111199")
        val groupId = UUID.fromString("55555555-5555-4555-8555-555555555599")
        val muteId = UUID.fromString("77777777-7777-4777-8777-777777777799")
        host.saveContact(
            Contact(
                id = contactId.toString(),
                name = "Nova Builder",
                note = "Architect",
                savedAt = 1_000L,
                updatedAt = 1_000L,
            ),
        )
        setSessionFlow(
            host.session,
            "_groups",
            listOf(GroupInfo(id = groupId, name = "Builders Guild", acceptNotices = true)),
        )
        setSessionFlow(
            host.session,
            "_muteList",
            listOf(MuteEntry(type = MuteType.AGENT, id = muteId, name = "Spam Bot", flags = 0)),
        )

        val compactLayout = classifyWindowLayout(640f, 360f, WindowPostureState.FLAT)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalWindowLayoutClass provides compactLayout) {
                    Box(modifier = Modifier.size(width = 640.dp, height = 160.dp)) {
                        ContactsScreen(host = host, showSubViewFilterBar = true)
                    }
                }
            }
        }

        val subViews = listOf(
            "friends" to "contacts_friends_list",
            "groups" to "contacts_groups_list",
            "blocked" to "contacts_blocked_list",
        )
        for ((subViewKey, listTag) in subViews) {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_CONTACTS, subViewKey)
            composeRule.waitForIdle()

            assertTrue(
                "ContactsScreen ($subViewKey) should fold ContactsDirectoryHeader into $listTag on compact/IME height",
                hasVerticalScrollAncestor("contacts_search_input"),
            )
            val _ = composeRule.onNodeWithTag(listTag)
                .assertIsDisplayed()
                .assertHeightIsAtLeast(72.dp)
        }
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun contactsScreenKeepsDirectoryHeaderPinnedOnTallPortrait() {
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CONTACTS, "friends")
        val portraitLayout = classifyWindowLayout(412f, 915f, WindowPostureState.FLAT)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalWindowLayoutClass provides portraitLayout) {
                    Box(modifier = Modifier.size(width = 412.dp, height = 915.dp)) {
                        ContactsScreen(host = host, showSubViewFilterBar = true)
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertFalse(
            "Tall portrait should keep ContactsDirectoryHeader pinned above contacts_friends_list",
            hasVerticalScrollAncestor("contacts_search_input"),
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun viewportBoundedPreviewContainerCaps4to5And16to10At640x360() {
        verifyBoundedPreviewGeometry(viewportWidthDp = 640, viewportHeightDp = 360)
    }

    @Test
    fun viewportBoundedPreviewContainerCaps4to5And16to10At800x360() {
        RuntimeEnvironment.setQualifiers("w800dp-h360dp-land")
        verifyBoundedPreviewGeometry(viewportWidthDp = 800, viewportHeightDp = 360)
    }

    private fun verifyBoundedPreviewGeometry(viewportWidthDp: Int, viewportHeightDp: Int) {
        val compactLayout = classifyWindowLayout(
            viewportWidthDp.toFloat(),
            viewportHeightDp.toFloat(),
            WindowPostureState.FLAT,
        )
        var aspectRatio by mutableStateOf(4f / 5f)
        var fraction by mutableFloatStateOf(0.55f)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalWindowLayoutClass provides compactLayout) {
                    Box(modifier = Modifier.size(width = viewportWidthDp.dp, height = viewportHeightDp.dp)) {
                        ViewportBoundedPreviewContainer(
                            aspectRatio = aspectRatio,
                            compactHeightFraction = fraction,
                            minHeight = 140.dp,
                            previewModifier = Modifier.testTag("bounded_preview_box"),
                        ) {
                            Box(modifier = Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 4:5 (DressingRoomViewport)
        val dressingBounds = composeRule.onNodeWithTag("bounded_preview_box").getUnclippedBoundsInRoot()
        val dressingMaxHeight = viewportHeightDp * 0.55f + 4f
        assertTrue(
            "4:5 preview height (${dressingBounds.height}) must be >= 140.dp and <= ${dressingMaxHeight}dp",
            dressingBounds.height >= 140.dp && dressingBounds.height.value <= dressingMaxHeight,
        )
        val dressingRatio = dressingBounds.width.value / dressingBounds.height.value
        assertTrue(
            "4:5 preview must preserve aspect ratio (~0.80), got $dressingRatio",
            abs(dressingRatio - 0.80f) <= 0.05f,
        )

        // 16:10 (MaterialStudioPreviewCard)
        aspectRatio = 16f / 10f
        fraction = 0.50f
        composeRule.waitForIdle()

        val materialBounds = composeRule.onNodeWithTag("bounded_preview_box").getUnclippedBoundsInRoot()
        val materialMaxHeight = viewportHeightDp * 0.50f + 4f
        assertTrue(
            "16:10 preview height (${materialBounds.height}) must be >= 140.dp and <= ${materialMaxHeight}dp",
            materialBounds.height >= 140.dp && materialBounds.height.value <= materialMaxHeight,
        )
        val materialRatio = materialBounds.width.value / materialBounds.height.value
        assertTrue(
            "16:10 preview must preserve aspect ratio (~1.60), got $materialRatio",
            abs(materialRatio - 1.60f) <= 0.05f,
        )
    }
}
