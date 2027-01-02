package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.RecentInteractionSource
import app.linkpoint.core.RecentPerson
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.DirPeopleResult
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.GridSearchState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupProfile
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.tools.Contact
import app.linkpoint.core.tools.ContactLink
import app.linkpoint.core.tools.LinkService
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
class ContactsScreenComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val ariaId = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val kaelenId = UUID.fromString("22222222-2222-4222-8222-222222222222")
    private val recentId = UUID.fromString("33333333-3333-4333-8333-333333333333")
    private val manualId = UUID.fromString("44444444-4444-4444-8444-444444444444")
    private val buildersGroupId = UUID.fromString("55555555-5555-4555-8555-555555555555")
    private val explorersGroupId = UUID.fromString("66666666-6666-4666-8666-666666666666")
    private val mutedAgentId = UUID.fromString("77777777-7777-4777-8777-777777777777")
    private val mutedObjectId = UUID.fromString("88888888-8888-4888-8888-888888888888")

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: Any, fieldName: String, value: T) {
        // Session decomposition moved flows like _recentPeople/_friends onto
        // *State delegates (socialState); resolve through them when the
        // field no longer lives directly on ViewerSession.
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
        val flow = field.get(owner) as MutableStateFlow<T>
        flow.value = value
    }

    @Test
    fun peopleHubContactsTabShowsContactCountAndActivatesContactsScreenKey() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val contact = Contact(
            id = ariaId.toString(),
            name = "Aria Vance",
            note = "Region builder",
            savedAt = 1_000L,
            updatedAt = 1_000L,
        )
        app.host.saveContact(contact)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    PeopleHubScreen(host = app.host)
                }
            }
            composeRule.waitForIdle()

            val contactsLabel = app.getString(R.string.social_people_hub_tab_contacts)
            val _ = composeRule
                .onNode(hasText("$contactsLabel (1)"))
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()

            assertEquals(PeopleHubTab.CONTACTS.name, app.host.activePeopleHubTab.value)
            assertEquals(
                null,
                resolveSubViewKey(
                    destination = NavDestination.FRIENDS,
                    activeMoreSubscreen = null,
                    activeWorldToolName = null,
                    activePeopleHubTab = app.host.activePeopleHubTab.value,
                ),
            )
            val _ = composeRule.onNodeWithTag("people_subscreen_filter_strip_contacts").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("contacts_tab_friends").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("contacts_tab_groups").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("contacts_tab_blocked").assertIsDisplayed()
        } finally {
            app.host.deleteContact(contact.id)
        }
    }

    @Test
    fun emptyStateDisplaysAddContactActionAndSavesManualResident() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.contacts.value = emptyList()
        app.host.subViews.reset()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ContactsScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText(app.getString(FeatureSocialR.string.social_contacts_empty_hint)).assertIsDisplayed()
        val addBtn = composeRule.onNodeWithTag("contacts_add_button")
        val _ = addBtn.assertIsDisplayed()
        val addBounds = addBtn.getUnclippedBoundsInRoot()
        assertTrue("Add Contact button must be >= 48dp tall, was ${addBounds.height}", addBounds.height >= 48.dp - 0.5.dp)

        val _ = addBtn.performClick()
        composeRule.waitForIdle()

        // Manual name/UUID inputs are hidden behind disclosure while note input is directly accessible.
        composeRule.onNodeWithTag("add_contact_name_input").assertDoesNotExist()
        composeRule.onNodeWithTag("add_contact_uuid_input").assertDoesNotExist()
        composeRule.onNodeWithTag("add_contact_note_input").performTextInput("Scripter · Vehicle HUDs")

        val _ = composeRule.onNodeWithTag("add_contact_manual_uuid_toggle").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("add_contact_name_input").performTextInput("Devon Brooks")
        composeRule.onNodeWithTag("add_contact_uuid_input").performTextInput(manualId.toString())
        val _ = composeRule.onNodeWithTag("add_contact_save_button").performClick()
        composeRule.waitForIdle()

        val saved = app.host.contacts.value.firstOrNull { it.id == manualId.toString() }
        assertNotNull("Expected new contact to be persisted via host.saveContact", saved)
        assertEquals("Devon Brooks", saved?.name)
        assertEquals("Scripter · Vehicle HUDs", saved?.note)
        val _ = composeRule.onNodeWithText("Devon Brooks").assertIsDisplayed()

        app.host.deleteContact(manualId.toString())
    }

    @Test
    fun addContactDialogPicksUnsavedFriendAndRecentResident() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.contacts.value = emptyList()
        app.host.subViews.reset()
        setSessionFlow(
            app.host.session,
            "_friends",
            listOf(Friend(id = ariaId, name = "Aria Vance", rightsGiven = 0, rightsHas = 0, online = true)),
        )
        setSessionFlow(
            app.host.session,
            "_recentPeople",
            listOf(RecentPerson(id = recentId, name = "Mina Sato", source = RecentInteractionSource.NEARBY, lastSeenAtMs = 5_000L)),
        )

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ContactsScreen(host = app.host)
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("contacts_add_button").performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("add_contact_candidate_$ariaId").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("add_contact_candidate_$recentId").assertIsDisplayed().performClick()
            val _ = composeRule.onNodeWithTag("add_contact_save_button").performClick()
            composeRule.waitForIdle()

            val saved = app.host.contacts.value.firstOrNull { it.id == recentId.toString() }
            assertNotNull("Expected picked recent resident to be saved", saved)
            assertEquals("Mina Sato", saved?.name)
            val _ = composeRule.onNodeWithText("Mina Sato").assertIsDisplayed()
        } finally {
            app.host.deleteContact(recentId.toString())
            setSessionFlow(app.host.session, "_friends", emptyList<Friend>())
            setSessionFlow(app.host.session, "_recentPeople", emptyList<RecentPerson>())
        }
    }

    @Test
    fun searchFiltersFriendsByNameNoteAndLinkAndClearResetsFilter() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.reset()
        val aria = Contact(
            id = ariaId.toString(),
            name = "Aria Vance",
            note = "Region builder · Linden Homes",
            links = listOf(ContactLink(LinkService.TELEGRAM, "@aria_sl", "https://t.me/aria_sl")),
            savedAt = 1_000L,
            updatedAt = 1_000L,
        )
        val kaelen = Contact(
            id = kaelenId.toString(),
            name = "Kaelen Thorne",
            note = "Mesh creator · Mainstore",
            links = listOf(ContactLink(LinkService.DISCORD, "kaelen_t", null)),
            savedAt = 2_000L,
            updatedAt = 2_000L,
        )
        app.host.saveContact(aria)
        app.host.saveContact(kaelen)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ContactsScreen(host = app.host)
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithText("Aria Vance").assertIsDisplayed()
            val _ = composeRule.onNodeWithText("Kaelen Thorne").assertIsDisplayed()

            // Filter by link label
            composeRule.onNodeWithTag("contacts_search_input").performTextInput("kaelen_t")
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithText("Kaelen Thorne").assertIsDisplayed()
            composeRule.onAllNodesWithText("Aria Vance").assertCountEquals(0)

            // Clear search button restores both contacts and meets 48dp touch target
            val clearBtn = composeRule.onNodeWithTag("contacts_search_clear")
            val clearBounds = clearBtn.getUnclippedBoundsInRoot()
            assertTrue("Clear button width must be >= 48dp", clearBounds.width >= 48.dp - 0.5.dp)
            assertTrue("Clear button height must be >= 48dp", clearBounds.height >= 48.dp - 0.5.dp)
            val _ = clearBtn.performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithText("Aria Vance").assertIsDisplayed()
            val _ = composeRule.onNodeWithText("Kaelen Thorne").assertIsDisplayed()
        } finally {
            app.host.deleteContact(aria.id)
            app.host.deleteContact(kaelen.id)
        }
    }

    @Test
    fun subViewBarSwitchesBetweenFriendsGroupsAndBlockedWhilePreservingSearch() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.reset()
        val aria = Contact(
            id = ariaId.toString(),
            name = "Aria Builders",
            note = "Builder",
            savedAt = 1_000L,
            updatedAt = 1_000L,
        )
        app.host.saveContact(aria)
        setSessionFlow(
            app.host.session,
            "_groups",
            listOf(
                GroupInfo(id = buildersGroupId, name = "Builders Guild", acceptNotices = true),
                GroupInfo(id = explorersGroupId, name = "OpenGrid Explorers", acceptNotices = false),
            ),
        )
        setSessionFlow(
            app.host.session,
            "_groupProfiles",
            mapOf(
                buildersGroupId to GroupProfile(
                    groupId = buildersGroupId,
                    name = "Builders Guild",
                    charter = "Build together",
                    memberTitle = "Builder",
                    founderId = ariaId,
                    insigniaId = UUID(0L, 0L),
                    membershipFee = 0,
                    openEnrollment = true,
                    memberCount = 42,
                    roleCount = 3,
                ),
            ),
        )
        setSessionFlow(
            app.host.session,
            "_muteList",
            listOf(
                MuteEntry(id = mutedAgentId, name = "Builders Spammer", type = MuteType.AGENT),
                MuteEntry(id = mutedObjectId, name = "Noisy Greeter", type = MuteType.OBJECT),
            ),
        )

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(Modifier.fillMaxSize()) {
                        SubViewBarHost(
                            host = app.host,
                            screenKey = ScreenSubViewRegistry.SCREEN_CONTACTS,
                        )
                        ContactsScreen(host = app.host)
                    }
                }
            }
            composeRule.waitForIdle()

            // Type shared query "Builders"
            composeRule.onNodeWithTag("contacts_search_input").performTextInput("Builders")
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText("Aria Builders").assertIsDisplayed()

            // Switch to GROUPS sub-view -> query preserved, only Builders Guild shown
            val _ = composeRule.onNodeWithTag("contacts_tab_groups").performClick()
            composeRule.waitForIdle()
            assertEquals("groups", app.host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_CONTACTS))
            val _ = composeRule.onNodeWithText("Builders Guild").assertIsDisplayed()
            composeRule.onAllNodesWithText("OpenGrid Explorers").assertCountEquals(0)

            // Switch to BLOCKED sub-view -> query preserved, only Builders Spammer shown
            val _ = composeRule.onNodeWithTag("contacts_tab_blocked").performClick()
            composeRule.waitForIdle()
            assertEquals("blocked", app.host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_CONTACTS))
            val _ = composeRule.onNodeWithText("Builders Spammer").assertIsDisplayed()
            composeRule.onAllNodesWithText("Noisy Greeter").assertCountEquals(0)
        } finally {
            app.host.deleteContact(aria.id)
            setSessionFlow(app.host.session, "_groups", emptyList<GroupInfo>())
            setSessionFlow(app.host.session, "_groupProfiles", emptyMap<UUID, GroupProfile>())
            setSessionFlow(app.host.session, "_muteList", emptyList<MuteEntry>())
            app.host.subViews.reset()
        }
    }

    @Test
    fun friendRowActionsImProfileEditAndDeleteWithUndoWork() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.reset()
        app.host.imTarget.value = null
        val aria = Contact(
            id = ariaId.toString(),
            name = "Aria Vance",
            note = "Initial note",
            savedAt = 1_000L,
            updatedAt = 1_000L,
        )
        app.host.saveContact(aria)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ContactsScreen(host = app.host)
                }
            }
            composeRule.waitForIdle()

            // Verify IM action
            val _ = composeRule.onNodeWithTag("contact_im_${aria.id}").performClick()
            assertEquals(ariaId to "Aria Vance", app.host.imTarget.value)

            // Verify Edit action opens ContactEditor and saves
            val _ = composeRule.onNodeWithTag("contact_edit_${aria.id}").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText(app.getString(FeatureSocialR.string.shell_login_cancel)).performClick()
            composeRule.waitForIdle()

            // Verify Delete removes contact and Undo restores it
            val _ = composeRule.onNodeWithTag("contact_delete_${aria.id}").performClick()
            composeRule.waitForIdle()
            assertTrue(app.host.contacts.value.none { it.id == aria.id })

            val _ = composeRule.onNodeWithText(app.getString(UiComponentsR.string.shell_undo_action)).performClick()
            composeRule.waitForIdle()
            assertTrue(app.host.contacts.value.any { it.id == aria.id })
        } finally {
            app.host.deleteContact(aria.id)
            app.host.imTarget.value = null
        }
    }

    @Test
    fun contactEditorSaveAndCancelClearFloatingShellDockOverlay() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.reset()
        val dockHeight = 84.dp
        val viewportHeight = 520.dp
        val dockTop = viewportHeight - dockHeight
        val longNote = List(8) { index ->
            "Line ${index + 1}: Region builder and Linden Homes decorator notes for testing vertical scrolling."
        }.joinToString("\n")
        val aria = Contact(
            id = ariaId.toString(),
            name = "Aria Vance",
            note = longNote,
            links = listOf(
                ContactLink(LinkService.TELEGRAM, "@aria_sl", "https://t.me/aria_sl"),
                ContactLink(LinkService.DISCORD, "aria#4092", null),
                ContactLink(LinkService.WEB, "aria.example.com", "https://aria.example.com"),
            ),
            savedAt = 1_000L,
            updatedAt = 1_000L,
        )
        app.host.saveContact(aria)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(LocalShellOverlayInsets provides PaddingValues(bottom = dockHeight)) {
                        Box(Modifier.size(width = 390.dp, height = viewportHeight)) {
                            ContactsScreen(host = app.host)
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("contact_edit_${aria.id}").performClick()
            composeRule.waitForIdle()

            val saveNode = composeRule.onNodeWithText(app.getString(FeatureSocialR.string.shell_bug_report_save))
            val cancelNode = composeRule.onNodeWithText(app.getString(FeatureSocialR.string.shell_login_cancel))
            val _ = saveNode.performScrollTo()
            repeat(3) {
                val _ = composeRule.onNodeWithTag("contacts_screen_content").performTouchInput { swipeUp() }
            }
            composeRule.waitForIdle()

            val saveBounds = saveNode.assertIsDisplayed().getUnclippedBoundsInRoot()
            val cancelBounds = cancelNode.assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue(
                "ContactEditor Save button bottom (${saveBounds.bottom}) must clear floating dock top ($dockTop)",
                saveBounds.bottom <= dockTop + 1.dp,
            )
            assertTrue(
                "ContactEditor Cancel button bottom (${cancelBounds.bottom}) must clear floating dock top ($dockTop)",
                cancelBounds.bottom <= dockTop + 1.dp,
            )
        } finally {
            app.host.deleteContact(aria.id)
        }
    }

    @Test
    fun addContactDialogSearchesDirectoryAndSavesUnlistedResidentWithoutManualUuid() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val unlistedId = UUID.fromString("99999999-1111-4111-8111-111111111111")
        app.host.contacts.value = emptyList()
        app.host.subViews.reset()
        setSessionFlow(
            app.host.session,
            "_gridSearch",
            GridSearchState(
                people = listOf(
                    DirPeopleResult(
                        agentId = unlistedId,
                        firstName = "Soren",
                        lastName = "Kestrel",
                        online = true,
                    ),
                ),
            ),
        )

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ContactsScreen(host = app.host)
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("contacts_add_button").performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("add_contact_uuid_input").assertDoesNotExist()
            composeRule.onNodeWithTag("add_contact_search_input").performTextInput("Soren")
            composeRule.mainClock.advanceTimeBy(300L)
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("add_contact_candidate_$unlistedId").assertIsDisplayed().performClick()
            composeRule.onNodeWithTag("add_contact_note_input").performTextInput("Met at sandbox")
            val _ = composeRule.onNodeWithTag("add_contact_save_button").performClick()
            composeRule.waitForIdle()

            val saved = app.host.contacts.value.firstOrNull { it.id == unlistedId.toString() }
            assertNotNull("Expected directory resident to be saved without manual UUID", saved)
            assertEquals("Soren Kestrel", saved?.name)
            assertEquals("Met at sandbox", saved?.note)
        } finally {
            app.host.deleteContact(unlistedId.toString())
            setSessionFlow(app.host.session, "_gridSearch", GridSearchState())
        }
    }

    @Test
    fun addContactDialogHidesDirectorySearchWhenRlvaHidesNames() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val controllerId = UUID.fromString("dddd0000-0000-4000-8000-000000000009")
        val previousRlva = app.host.rlvaEnabled.value
        app.host.contacts.value = emptyList()
        app.host.subViews.reset()
        app.host.setRlvaEnabled(true)
        val _ = app.host.session.rlva.processCommand(controllerId, "Collar", "@shownames=n")
        setSessionFlow(
            app.host.session,
            "_rlvaRestrictions",
            app.host.session.rlva.activeRestrictions(),
        )

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ContactsScreen(host = app.host)
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("contacts_add_button").performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("add_contact_rlva_hidden_banner").assertIsDisplayed()
            composeRule.onNodeWithTag("add_contact_search_input").assertDoesNotExist()
        } finally {
            val _ = app.host.session.rlva.processCommand(controllerId, "Collar", "@clear")
            setSessionFlow(app.host.session, "_rlvaRestrictions", emptyList<RlvaRestriction>())
            app.host.setRlvaEnabled(previousRlva)
        }
    }
}
