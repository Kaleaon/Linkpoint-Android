package app.linkpoint.viewer.ui

import android.app.Application
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupNoticeDigestRefreshState
import app.linkpoint.core.model.GroupNoticeSummary
import app.linkpoint.core.model.GroupProfile
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.viewer.UriGroupInspectorState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

@RunWith(RobolectricTestRunner::class)
class SocialStatusBannerAccessibilityComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else FeatureSocialR.string.uri_group_inspector_title
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @Test
    fun uriGroupInspectorJoinErrorExposesAssertiveLiveRegion() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        try {
            val stateField = host.session.javaClass.getDeclaredField("_state").apply {
                isAccessible = true
            }

            @Suppress("UNCHECKED_CAST")
            val stateFlow = stateField.get(host.session) as MutableStateFlow<ConnectionState>
            stateFlow.value = ConnectionState.CONNECTED

            val groupId = UUID.fromString("11111111-2222-3333-4444-555555555555")
            host.groupInspectorState.value = UriGroupInspectorState.Loaded(
                profile = GroupProfile(
                    groupId = groupId,
                    name = "Test Builders",
                    charter = "Community builders",
                    memberTitle = "Member",
                    founderId = UUID(0L, 0L),
                    insigniaId = UUID(0L, 0L),
                    membershipFee = 0,
                    openEnrollment = true,
                    memberCount = 42,
                    roleCount = 3,
                ),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    UriGroupInspectorDialog(
                        host = host,
                        joinGroupAction = { false },
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("uri_group_inspector_join").performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("uri_group_inspector_join_error")
                .assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
        } finally {
            host.close()
        }
    }

    @Test
    @Config(qualifiers = "w480dp-h1400dp")
    fun groupsNoticesDigestInlineErrorExposesAssertiveLiveRegionWith48dpRetry() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        val circuitScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val circuit = Circuit(
            scope = circuitScope,
            remote = InetSocketAddress("127.0.0.1", 9000),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        try {
            val groupId = UUID.fromString("22222222-3333-4444-5555-666666666666")
            val noticeId = UUID.fromString("33333333-4444-5555-6666-777777777777")
            val residentField = host.javaClass.getDeclaredField("activeSessionResidentName").apply {
                isAccessible = true
            }
            residentField.set(host, "Digest Tester")
            val gridField = host.javaClass.getDeclaredField("activeSessionGridKey").apply {
                isAccessible = true
            }
            gridField.set(host, "agni")
            val agentField = host.session.javaClass.getDeclaredField("agentIdBacking").apply {
                isAccessible = true
            }
            agentField.set(host.session, UUID.fromString("11111111-1111-1111-1111-111111111111"))
            val sessionField = host.session.javaClass.getDeclaredField("sessionIdBacking").apply {
                isAccessible = true
            }
            sessionField.set(host.session, UUID.fromString("22222222-2222-2222-2222-222222222222"))
            val circuitField = host.session.javaClass.getDeclaredField("circuit").apply {
                isAccessible = true
            }
            circuitField.set(host.session, circuit)
            val stateField = host.session.javaClass.getDeclaredField("_state").apply {
                isAccessible = true
            }

            @Suppress("UNCHECKED_CAST")
            val stateFlow = stateField.get(host.session) as MutableStateFlow<ConnectionState>
            stateFlow.value = ConnectionState.CONNECTED

            val groupsField = host.session.javaClass.getDeclaredField("_groups").apply {
                isAccessible = true
            }

            @Suppress("UNCHECKED_CAST")
            val groupsFlow = groupsField.get(host.session) as MutableStateFlow<List<GroupInfo>>
            groupsFlow.value = listOf(GroupInfo(id = groupId, name = "Builders Guild", acceptNotices = true))

            val summariesField = host.session.javaClass.getDeclaredField("_groupNoticeSummaries").apply {
                isAccessible = true
            }

            @Suppress("UNCHECKED_CAST")
            val summariesFlow = summariesField.get(host.session) as MutableStateFlow<Map<UUID, List<GroupNoticeSummary>>>
            summariesFlow.value = mapOf(
                groupId to listOf(
                    GroupNoticeSummary(
                        noticeId = noticeId,
                        groupId = groupId,
                        subject = "Weekly Meetup",
                        fromName = "Host Resident",
                        timestamp = 1_700_000_000L,
                        hasAttachment = false,
                        assetType = 0,
                    ),
                ),
            )
            val scopeMethod = host.javaClass.declaredMethods.first {
                it.name.startsWith("resolveActiveAccountScopeOrNull")
            }.apply { isAccessible = true }
            val accountScope = (scopeMethod.invoke(host) as? String) ?: "agni:digest tester"
            host.seedLoadedGroupNoticeDigestForTest(
                accountScope = accountScope,
                snapshot = null,
            )

            val item = GroupNoticeDigestItem(
                noticeId = noticeId,
                groupId = groupId,
                groupName = "Builders Guild",
                subject = "Weekly Meetup",
                fromName = "Host Resident",
                timestampMs = 1_700_000_000_000L,
                hasAttachment = false,
            )

            composeRule.setContent {
                val scope = rememberCoroutineScope()
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    GroupsNoticesDigestSubView(
                        host = host,
                        groups = listOf(GroupInfo(id = groupId, name = "Builders Guild", acceptNotices = true)),
                        mergedNotices = listOf(item),
                        refreshState = GroupNoticeDigestRefreshState(lastRefreshedAtMs = 1_700_000_500_000L),
                        cachedLastRefreshedAtMs = null,
                        isConnected = true,
                        disconnectedMsg = "Disconnected from simulator.",
                        uiScope = scope,
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("groups_digest_row_$noticeId").performClick()
            composeRule.waitForIdle()
            composeRule.mainClock.advanceTimeBy(GROUP_INLINE_LOAD_TIMEOUT_MS + 500L)
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("groups_digest_inline_error_$noticeId")
                .assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
            val _ = composeRule.onNodeWithTag("groups_digest_retry_$noticeId")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
        } finally {
            circuit.close()
            circuitScope.cancel()
            host.close()
        }
    }

    @Test
    fun chatEmojiPickerExposesPoliteEmptyStatusAndCategoryHeadings() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ChatEmojiPickerSheet(
                    recentShortcodes = listOf(":smile:"),
                    onSelectEmoji = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("chat_emoji_recent_header")
            .assertIsDisplayed()
            .assert(isHeading())
        val _ = composeRule.onNode(hasText("Smileys") and isHeading(), useUnmergedTree = true)
            .assertIsDisplayed()

        composeRule.onNodeWithTag("chat_emoji_picker_search")
            .performTextInput("zzznomatchemoji999")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("chat_emoji_picker_empty")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }
}
