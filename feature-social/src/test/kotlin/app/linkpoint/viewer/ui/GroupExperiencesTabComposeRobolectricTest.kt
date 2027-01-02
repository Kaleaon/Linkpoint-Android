package app.linkpoint.viewer.ui

import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ExperienceSummary
import app.linkpoint.core.model.GroupExperiencesState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.feature.social.TestFeatureSocialApp
import app.linkpoint.viewer.UriExperienceInspectorState
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GroupExperiencesTabComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val groupId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
    private val expCombat = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val expPortal = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val expArena = UUID.fromString("33333333-3333-3333-3333-333333333333")

    @Suppress("UNCHECKED_CAST")
    private fun setField(session: ViewerSession, name: String, value: Any?) {
        val field = ViewerSession::class.java.getDeclaredField(name)
        field.isAccessible = true
        val current = field.get(session)
        if (current is MutableStateFlow<*>) {
            (current as MutableStateFlow<Any?>).value = value
        } else {
            field.set(session, value)
        }
    }

    private fun testGroup(): GroupInfo = GroupInfo(
        id = groupId,
        name = "Arcadia Roleplay Guild",
        acceptNotices = true,
        powers = 0L,
        listInProfile = true,
    )

    private fun setGroupDetailContent(
        app: TestFeatureSocialApp,
        isConnected: Boolean,
        initialTab: GroupDetailTab = GroupDetailTab.OVERVIEW,
    ) {
        composeRule.setContent {
            val uiScope = rememberCoroutineScope()
            val ctx = LocalContext.current
            val modals = remember { GroupsModalState() }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                GroupDetailView(
                    host = app.host,
                    current = testGroup(),
                    activeGroupId = groupId,
                    profiles = emptyMap(),
                    titlesMap = emptyMap(),
                    rolesMap = emptyMap(),
                    roleMembersMap = emptyMap(),
                    membersMap = emptyMap(),
                    banListsMap = emptyMap(),
                    parcelsMap = emptyMap(),
                    accountingMap = emptyMap(),
                    knownNames = emptyMap(),
                    friendIds = emptySet(),
                    noticesMap = emptyMap(),
                    liveNotices = emptyList(),
                    isConnected = isConnected,
                    disconnectedMsg = "Disconnected",
                    titleUpdateFailedMsg = "Failed",
                    prefUpdateFailedMsg = "Failed",
                    roleTitleLoadFailedMsg = "Failed",
                    roleTitleLoadTimeoutMsg = "Timeout",
                    rolesLoadFailedMsg = "Failed",
                    rolesLoadTimeoutMsg = "Timeout",
                    runGroupInlineSessionAction = { _, _ -> },
                    showMemberSnackbar = {},
                    uiScope = uiScope,
                    ctx = ctx,
                    modals = modals,
                    initialTab = initialTab,
                    onBack = {},
                )
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun experiencesTabDisplaysCachedCardsAndOpensExperienceInspectorOnTap() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        val session = app.host.session
        setField(session, "_state", ConnectionState.CONNECTED)
        setField(session, "_capabilities", mapOf("GroupExperiences" to "https://caps.test/group-exps"))
        setField(
            session,
            "_groupExperiences",
            mapOf(
                groupId to GroupExperiencesState(
                    groupId = groupId,
                    experienceIds = listOf(expCombat, expPortal, expArena),
                    summaries = mapOf(
                        expCombat to ExperienceSummary(
                            experienceId = expCombat,
                            name = "Arcadia HUD & Combat System",
                            description = "Shared HUD telemetry, teleporters, and quest checkpoints across Arcadia sims.",
                            ownerName = "Lira Vance",
                            maturity = 21,
                        ),
                        expPortal to ExperienceSummary(
                            experienceId = expPortal,
                            name = "Arcadia Portal Network",
                            description = "Fast-travel portal pads linking guild venues and docks.",
                            ownerName = "Toren Hale",
                            maturity = 13,
                        ),
                        expArena to ExperienceSummary(
                            experienceId = expArena,
                            name = "Guild Arena Scoring",
                            description = "Automated duel scoring and spectator camera controls.",
                            ownerName = "Lira Vance",
                            maturity = 21,
                        ),
                    ),
                    loaded = true,
                    capabilitiesAvailable = true,
                ),
            ),
        )

        setGroupDetailContent(app = app, isConnected = true, initialTab = GroupDetailTab.OVERVIEW)

        val expTab = composeRule.onNodeWithTag("group_tab_experiences")
        val _ = expTab.performScrollTo()
        val _ = expTab.assertHeightIsAtLeast(48.dp)
        val _ = expTab.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("group_experiences_header").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(FeatureSocialR.string.group_experiences_header_count, 3)).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_experiences_refresh_button")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)

        val _ = composeRule.onNodeWithTag("group_detail_list")
            .performScrollToNode(hasTestTag("group_experience_card_$expCombat"))
        val combatCard = composeRule.onNodeWithTag("group_experience_card_$expCombat")
        val _ = combatCard.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithText("Arcadia HUD & Combat System", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNode(
            hasText(app.getString(FeatureSocialR.string.group_experiences_owner_label, "Lira Vance")) and
                hasAnyAncestor(hasTestTag("group_experience_card_$expCombat")),
            useUnmergedTree = true,
        ).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_experience_maturity_$expCombat", useUnmergedTree = true).assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("group_detail_list")
            .performScrollToNode(hasTestTag("group_experience_card_$expPortal"))
        val _ = composeRule.onNodeWithTag("group_experience_card_$expPortal").performClick()
        composeRule.waitForIdle()

        val inspectorState = app.host.experienceInspectorState.value
        assertTrue(
            "Expected experience inspector to open for tapped experience, got $inspectorState",
            inspectorState is UriExperienceInspectorState.Loading ||
                inspectorState is UriExperienceInspectorState.Loaded ||
                inspectorState is UriExperienceInspectorState.Error,
        )
        val openedId = when (inspectorState) {
            is UriExperienceInspectorState.Loading -> inspectorState.experienceId
            is UriExperienceInspectorState.Loaded -> inspectorState.summary.experienceId
            is UriExperienceInspectorState.Error -> inspectorState.experienceId
            null -> null
        }
        assertEquals(expPortal, openedId)
    }

    @Test
    fun capabilityUnavailableStateShowsTechnicalDisclosureWithoutFetch() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        val session = app.host.session
        setField(session, "_state", ConnectionState.CONNECTED)
        setField(session, "_capabilities", emptyMap<String, String>())
        setField(
            session,
            "_groupExperiences",
            mapOf(
                groupId to GroupExperiencesState(
                    groupId = groupId,
                    capabilitiesAvailable = false,
                ),
            ),
        )

        setGroupDetailContent(app = app, isConnected = true, initialTab = GroupDetailTab.EXPERIENCES)

        val _ = composeRule.onNodeWithTag("group_experiences_cap_unavailable").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_experiences_capability_details_toggle").assertIsDisplayed()
    }

    @Test
    fun reconnectingStateDisablesRefreshAndShowsReconnectingBanner() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        val session = app.host.session
        setField(session, "_state", ConnectionState.CONNECTING)
        setField(session, "_capabilities", mapOf("GroupExperiences" to "https://caps.test/group-exps"))
        setField(
            session,
            "_groupExperiences",
            mapOf(
                groupId to GroupExperiencesState(
                    groupId = groupId,
                    capabilitiesAvailable = true,
                ),
            ),
        )

        setGroupDetailContent(app = app, isConnected = false, initialTab = GroupDetailTab.EXPERIENCES)

        val _ = composeRule.onNodeWithTag("group_experiences_reconnecting").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_experiences_refresh_button").assertIsNotEnabled()
    }

    @Test
    fun errorStateShowsLocalizedCopyWithoutRawExceptionText() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        val session = app.host.session
        val rawExceptionMessage = "java.io.IOException: raw-secret-stacktrace-token"
        setField(session, "_state", ConnectionState.CONNECTED)
        setField(session, "_capabilities", mapOf("GroupExperiences" to "https://caps.test/group-exps"))
        setField(
            session,
            "_groupExperiences",
            mapOf(
                groupId to GroupExperiencesState(
                    groupId = groupId,
                    error = rawExceptionMessage,
                    capabilitiesAvailable = true,
                ),
            ),
        )

        setGroupDetailContent(app = app, isConnected = true, initialTab = GroupDetailTab.EXPERIENCES)

        val _ = composeRule.onNodeWithTag("group_experiences_error").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(FeatureSocialR.string.group_experiences_load_error)).assertIsDisplayed()
        composeRule.onNodeWithText(rawExceptionMessage, substring = true).assertDoesNotExist()
    }

    @Test
    fun loadingAndEmptyStatesRenderAppropriately() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        val session = app.host.session
        setField(session, "_state", ConnectionState.CONNECTED)
        setField(session, "_capabilities", mapOf("GroupExperiences" to "https://caps.test/group-exps"))
        setField(
            session,
            "_groupExperiences",
            mapOf(
                groupId to GroupExperiencesState(
                    groupId = groupId,
                    loading = true,
                    loaded = true,
                    capabilitiesAvailable = true,
                ),
            ),
        )

        setGroupDetailContent(app = app, isConnected = true, initialTab = GroupDetailTab.EXPERIENCES)

        val _ = composeRule.onNodeWithTag("group_experiences_loading").assertIsDisplayed()

        setField(
            session,
            "_groupExperiences",
            mapOf(
                groupId to GroupExperiencesState(
                    groupId = groupId,
                    loading = false,
                    loaded = true,
                    experienceIds = emptyList(),
                    capabilitiesAvailable = true,
                ),
            ),
        )
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("group_experiences_empty").assertIsDisplayed()
    }
}
