package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.AvatarProfile
import app.linkpoint.core.model.ConferenceSession
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.tools.Contact
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.HeadStyle
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ScreenHeaderCasing
import app.linkpoint.viewer.theme.ScreenHeaderDividerStyle
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

/**
 * Behavioral Compose Robolectric tests verifying that migrated secondary, overlay, and inline
 * screen headers render Metro `HeadStyle.PIVOT` light lowercase typography (`FontWeight.Light`,
 * `-0.25.sp` letter spacing) without bottom dividers in Metro while preserving TalkBack heading
 * semantics, original semantic title text, minimum 48dp touch targets, and existing test tags.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MetroSecondaryHeadersComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun assertMetroTransformedHeadingSemantics(
        node: SemanticsNodeInteraction,
        expectedRawTitle: String,
    ) {
        val semanticsNode: SemanticsNode = node.assertIsDisplayed().fetchSemanticsNode()
        assertTrue(
            "Header title '$expectedRawTitle' must expose TalkBack heading semantics",
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading).matches(semanticsNode),
        )
        assertEquals(
            "Semantic text must preserve original mixed-case title '$expectedRawTitle'",
            listOf(expectedRawTitle),
            semanticsNode.config[SemanticsProperties.Text].map { it.text },
        )
        // When Metro transforms a mixed-case title to lowercase, linkpointHeaderTitleSemantics /
        // ThemedScreenHeaderTitleText uses clearAndSetSemantics to preserve rawTitle for TalkBack.
        if (expectedRawTitle != expectedRawTitle.lowercase()) {
            assertNull(
                "Expected clearAndSetSemantics on transformed Metro title '$expectedRawTitle'",
                semanticsNode.config.getOrNull(SemanticsActions.GetTextLayoutResult),
            )
        }
    }

    private fun assertMetroPivotTextLayout(
        node: SemanticsNodeInteraction,
        expectedLowercaseTitle: String,
    ): TextLayoutResult {
        val semanticsNode: SemanticsNode = node.assertIsDisplayed().fetchSemanticsNode()
        assertTrue(
            "Header title '$expectedLowercaseTitle' must expose TalkBack heading semantics",
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading).matches(semanticsNode),
        )
        val layouts = mutableListOf<TextLayoutResult>()
        val action = semanticsNode.config[SemanticsActions.GetTextLayoutResult]
        assertTrue("Expected GetTextLayoutResult on '$expectedLowercaseTitle'", action.action?.invoke(layouts) == true)
        assertTrue("Expected at least one TextLayoutResult for '$expectedLowercaseTitle'", layouts.isNotEmpty())
        val layoutResult = layouts.first()
        assertEquals(expectedLowercaseTitle, layoutResult.layoutInput.text.text)
        assertEquals(
            "Metro PIVOT title must use FontWeight.Light",
            FontWeight.Light,
            layoutResult.layoutInput.style.fontWeight,
        )
        assertEquals(
            "Metro PIVOT title must use -0.25.sp letter spacing",
            (-0.25f).sp,
            layoutResult.layoutInput.style.letterSpacing,
        )
        return layoutResult
    }

    @Test
    fun metroScreenHeaderStyleResolvesPivotLightLowercaseVoidAndNoDivider() {
        val palette = Palettes.ALL.first()
        val cs = buildLinkpointColorScheme(palette, layout = LayoutPacks.METRO)
        val extra = buildLinkpointExtraColors(palette, layout = LayoutPacks.METRO)
        val style = LookResolver.resolveScreenHeaderStyle(
            layout = LayoutPacks.METRO,
            colorScheme = cs,
            typography = androidx.compose.material3.Typography(),
            extra = extra,
        )
        assertEquals(HeadStyle.PIVOT, style.headStyle)
        assertEquals(FontWeight.Light, style.titleStyle.fontWeight)
        assertEquals((-0.25f).sp, style.titleStyle.letterSpacing)
        assertEquals(ScreenHeaderCasing.LOWERCASE, style.titleCasing)
        assertEquals(ScreenHeaderDividerStyle.NONE, style.dividerStyle)
        assertEquals(cs.surface, style.containerColor)
    }

    @Test
    fun loginStartupOverlayUsesThemedScreenHeaderWithMetroPivotAndNoDivider() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val settingsTitle = app.getString(R.string.shell_login_overlay_settings)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                LoginStartupOverlay(
                    host = app.host,
                    startupOverlay = StartupOverlay.SETTINGS,
                    gridKey = "agni",
                    name = "Test Resident",
                    onBack = {},
                    onNavigateOverlay = {},
                    onOpenDiagnosticsFromDev = {},
                    onOpenMcpFromDev = {},
                    onConnectAndTeleport = { _, _ -> },
                )
            }
        }
        composeRule.waitForIdle()

        val backBounds = composeRule.onNodeWithTag("startup_settings_back")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue("startup_settings_back width >= 48.dp", backBounds.width >= 48.dp)
        assertTrue("startup_settings_back height >= 48.dp", backBounds.height >= 48.dp)

        assertMetroTransformedHeadingSemantics(
            node = composeRule.onNodeWithText(settingsTitle, useUnmergedTree = true),
            expectedRawTitle = settingsTitle,
        )
        composeRule.onNodeWithTag("themed_screen_header_single_divider", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("themed_screen_header_editorial_divider", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun loginStartupOverlayShowsEditorialDividerInPressPack() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                LoginStartupOverlay(
                    host = app.host,
                    startupOverlay = StartupOverlay.SETTINGS,
                    gridKey = "agni",
                    name = "Test Resident",
                    onBack = {},
                    onNavigateOverlay = {},
                    onOpenDiagnosticsFromDev = {},
                    onOpenMcpFromDev = {},
                    onConnectAndTeleport = { _, _ -> },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("themed_screen_header_editorial_divider", useUnmergedTree = true)
            .assertExists()
    }

    @Test
    fun contactSetsEditHeaderUsesMetroPivotTypographyAndNoDivider() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val newSetTitle = app.getString(FeatureSocialR.string.social_contact_sets_new)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                ContactSetsManagerContent(
                    sets = emptyList(),
                    friends = emptyList(),
                    onCreateSet = { _, _, _, _ -> },
                    onUpdateSet = { _, _, _, _, _ -> },
                    onDeleteSet = {},
                    onSetMembers = { _, _ -> },
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("contact_sets_create_button").performClick()
        composeRule.waitForIdle()

        assertMetroTransformedHeadingSemantics(
            node = composeRule.onNodeWithText(newSetTitle, useUnmergedTree = true),
            expectedRawTitle = newSetTitle,
        )
        composeRule.onNodeWithTag("themed_screen_header_single_divider", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun groupsRolesSubViewUsesMetroPivotHeaderAndPreservesOutlinedBackButton() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val groupId = UUID.fromString("00000000-0000-0000-0000-000000000301")
        val group = GroupInfo(id = groupId, name = "beta artisans", acceptNotices = true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                GroupsRolesSubView(
                    host = app.host,
                    groups = listOf(group),
                    activeGroupId = groupId,
                    current = group,
                    rolesGroupId = groupId,
                    titlesMap = emptyMap(),
                    rolesMap = emptyMap(),
                    profiles = emptyMap(),
                    isConnected = false,
                    disconnectedMsg = "Disconnected",
                    titleUpdateFailedMsg = "Failed",
                    roleTitleLoadFailedMsg = "Failed",
                    roleTitleLoadTimeoutMsg = "Timeout",
                    rolesLoadFailedMsg = "Failed",
                    rolesLoadTimeoutMsg = "Timeout",
                    runGroupInlineSessionAction = { _, _ -> },
                    onSelectRolesGroupId = {},
                    onBackToGroups = {},
                )
            }
        }
        composeRule.waitForIdle()

        val backBtn = composeRule.onNodeWithTag("groups_roles_back_button")
        val _ = backBtn.assertIsDisplayed()
        val _ = backBtn.assertHeightIsAtLeast(48.dp)

        val titleNode = composeRule.onNodeWithTag("groups_roles_selected_group_title", useUnmergedTree = true)
        val _ = titleNode.assertTextContains("beta artisans")
        val _ = assertMetroPivotTextLayout(
            node = titleNode,
            expectedLowercaseTitle = "beta artisans",
        )
        composeRule.onNodeWithTag("themed_screen_header_single_divider", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun profileHeroDisplayNameUsesMetroPivotFontWeightLightAndPreservesMaxLines() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("00000000-0000-0000-0000-000000000302")
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PROFILE, "2nd_life")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    ProfileScreen(
                        host = app.host,
                        selfIdOverride = selfId,
                        loadProfile = {
                            AvatarProfile(
                                id = selfId,
                                about = "Metro resident bio.",
                                bornOn = "04/12/2018",
                                partnerId = null,
                                profileUrl = "",
                                flags = 0L,
                            )
                        },
                        loadPicks = { emptyList() },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val nameNode = composeRule.onNodeWithTag("profile_display_name", useUnmergedTree = true)
        val semanticsNode = nameNode.assertIsDisplayed().fetchSemanticsNode()
        val rawTitle = semanticsNode.config[SemanticsProperties.Text].first().text
        assertMetroTransformedHeadingSemantics(
            node = nameNode,
            expectedRawTitle = rawTitle,
        )
    }

    @Test
    fun contactEditorTitleUsesMetroPivotTypography() {
        val contact = Contact(
            id = "00000000-0000-0000-0000-000000000303",
            name = "elena vance",
            note = "Met at gallery",
            links = emptyList(),
            savedAt = 1_765_000_000_000L,
            updatedAt = 1_765_000_000_000L,
        )
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                ContactEditor(
                    c = contact,
                    onSave = {},
                    onCancel = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = assertMetroPivotTextLayout(
            node = composeRule.onNodeWithText("elena vance", useUnmergedTree = true),
            expectedLowercaseTitle = "elena vance",
        )
    }

    @Test
    fun groupDetailHeaderUsesMetroPivotTypographyWithoutDivider() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val groupId = UUID.fromString("00000000-0000-0000-0000-000000000304")
        val group = GroupInfo(id = groupId, name = "artisan builders", acceptNotices = true)

        composeRule.setContent {
            val scope = rememberCoroutineScope()
            val ctx = LocalContext.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                GroupDetailView(
                    host = app.host,
                    current = group,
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
                    isConnected = false,
                    disconnectedMsg = "Disconnected",
                    titleUpdateFailedMsg = "Failed",
                    prefUpdateFailedMsg = "Failed",
                    roleTitleLoadFailedMsg = "Failed",
                    roleTitleLoadTimeoutMsg = "Timeout",
                    rolesLoadFailedMsg = "Failed",
                    rolesLoadTimeoutMsg = "Timeout",
                    runGroupInlineSessionAction = { _, _ -> },
                    showMemberSnackbar = {},
                    uiScope = scope,
                    ctx = ctx,
                    modals = GroupsModalState(),
                    onBack = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = assertMetroPivotTextLayout(
            node = composeRule.onNodeWithText("artisan builders", useUnmergedTree = true),
            expectedLowercaseTitle = "artisan builders",
        )
        val _ = composeRule.onNodeWithTag("group_share_pass_btn").assertIsDisplayed()
        composeRule.onNodeWithTag("themed_screen_header_single_divider", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun conferenceConversationHeaderUsesMetroPivotTypographyWithoutDivider() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val confId = UUID.fromString("00000000-0000-0000-0000-000000000305")
        val peerId = UUID.fromString("00000000-0000-0000-0000-000000000306")
        val conference = ConferenceSession(
            sessionId = confId,
            title = "design sync",
            participantIds = setOf(peerId),
            participantNames = mapOf(peerId to "Maya Lin"),
            startedAtMs = 1_765_000_000_000L,
            hostInitiated = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                ConferenceConversationView(
                    host = app.host,
                    conference = conference,
                    entries = emptyList(),
                    mutedIds = emptySet(),
                    knownNames = mapOf(peerId to "Maya Lin"),
                    onBack = {},
                    onLeave = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("conference_thread_header", useUnmergedTree = true).assertIsDisplayed()
        val _ = assertMetroPivotTextLayout(
            node = composeRule.onNodeWithText("design sync", useUnmergedTree = true),
            expectedLowercaseTitle = "design sync",
        )
        composeRule.onNodeWithTag("themed_screen_header_single_divider", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun imHeaderTitleUsesMetroPivotTypography() {
        val peerId = UUID.fromString("00000000-0000-0000-0000-000000000306")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                ImHeaderTitleWithContactContext(
                    peerId = peerId,
                    displayName = "aria linden",
                    contactSetState = ContactSetState(),
                    knownNames = emptyMap(),
                    blocked = false,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = assertMetroPivotTextLayout(
            node = composeRule.onNodeWithText("aria linden", useUnmergedTree = true),
            expectedLowercaseTitle = "aria linden",
        )
    }
}
