package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.voice.IncomingVoiceCall
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.enterGuestHandoffMode
import app.linkpoint.viewer.exitGuestHandoffModeVerified
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.security.BiometricCapability
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

/**
 * Behavioral Robolectric tests verifying full audio, account, and badge parity in
 * [ShellCompactHeaderOverflowMenu] when LCARS World mode omits the top header bar.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CompactHeaderOverflowParityRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private var previousAnimatorDurationScale: Float? = null

    @Before
    fun setUp() {
        previousAnimatorDurationScale = ReducedMotionTestHarness.enableOsReducedMotion()
        val host = testHost()
        host.networkMonitor.setOnlineStatus(true)
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }
        host.exitGuestHandoffModeVerified()
        host.setPocketModeEnabled(false)
        host.setPrivacyShieldManualEnabled(false)
        host.setAudio { it.copy(masterMuted = false) }
        host.setPresenceStatus(PresenceStatus.ONLINE)
        host.closeNotificationDrawer()
        host.session.markAllNotificationsRead()
    }

    @After
    fun tearDown() {
        val host = testHost()
        host.exitGuestHandoffModeVerified()
        host.setPocketModeEnabled(false)
        host.setPrivacyShieldManualEnabled(false)
        host.setAudio { it.copy(masterMuted = false) }
        host.setPresenceStatus(PresenceStatus.ONLINE)
        host.closeNotificationDrawer()
        host.session.markAllNotificationsRead()
        ReducedMotionTestHarness.restoreOsReducedMotion(previousAnimatorDurationScale)
        previousAnimatorDurationScale = null
    }

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    private data class OmittedLcarsViewport(
        val name: String,
        val widthDp: Dp,
        val heightDp: Dp,
        val isWide: Boolean,
        val isCompactHeight: Boolean,
        val expectedTriggerTag: String,
    )

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun lcarsWorldCompactPhone360x640_exposesSoundMixerWithUnobstructedBudget() {
        assertOmittedLcarsViewportSoundMixerParity(
            OmittedLcarsViewport(
                name = "compact-phone-360x640",
                widthDp = 360.dp,
                heightDp = 640.dp,
                isWide = false,
                isCompactHeight = false,
                expectedTriggerTag = "shell_lcars_bar_header_actions_button",
            ),
        )
    }

    @Test
    fun lcarsWorldPhoneLandscape800x360_exposesSoundMixerWithUnobstructedBudget() {
        RuntimeEnvironment.setQualifiers("w800dp-h360dp-land")
        assertOmittedLcarsViewportSoundMixerParity(
            OmittedLcarsViewport(
                name = "phone-landscape-800x360",
                widthDp = 800.dp,
                heightDp = 360.dp,
                isWide = true,
                isCompactHeight = true,
                expectedTriggerTag = "shell_rail_header_actions_button",
            ),
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun lcarsWorldUnfoldedFoldable840x768_exposesSoundMixerWithUnobstructedBudget() {
        assertOmittedLcarsViewportSoundMixerParity(
            OmittedLcarsViewport(
                name = "unfolded-foldable-840x768",
                widthDp = 840.dp,
                heightDp = 768.dp,
                isWide = true,
                isCompactHeight = false,
                expectedTriggerTag = "shell_rail_header_actions_button",
            ),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land", fontScale = 1.5f)
    fun lcarsWorldTablet1024x768_exposesSoundMixerWithUnobstructedBudget() {
        assertOmittedLcarsViewportSoundMixerParity(
            OmittedLcarsViewport(
                name = "tablet-1024x768-large-type",
                widthDp = 1024.dp,
                heightDp = 768.dp,
                isWide = true,
                isCompactHeight = false,
                expectedTriggerTag = "shell_rail_header_actions_button",
            ),
        )
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land", fontScale = 1.5f)
    fun lcarsWorldLargeTablet1280x800_exposesSoundMixerWithUnobstructedBudget() {
        assertOmittedLcarsViewportSoundMixerParity(
            OmittedLcarsViewport(
                name = "large-tablet-1280x800-large-type",
                widthDp = 1280.dp,
                heightDp = 800.dp,
                isWide = true,
                isCompactHeight = false,
                expectedTriggerTag = "shell_rail_header_actions_button",
            ),
        )
    }

    private fun assertOmittedLcarsViewportSoundMixerParity(vp: OmittedLcarsViewport) {
        val lcarsPack = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
        val host = testHost()
        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            val headerActionController = rememberHeaderActionIconsController()
            LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsPack) {
                val state = ShellChromeState(
                    title = "Welcome Island",
                    subtitle = "Welcome Island · 128,128",
                    balance = "L$1,250",
                    isWide = vp.isWide,
                    isCompactHeight = vp.isCompactHeight,
                    viewportWidthDp = vp.widthDp,
                    snack = snack,
                    host = host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.WORLD,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    packGeometry = LpLayoutModel.geometryFor("lcars"),
                    onOpenSoundSheet = headerActionController::openSoundSheet,
                    onOpenAccountHub = headerActionController::openAccountHub,
                )
                CompositionLocalProvider(LocalRootHeaderActionModalHostPresent provides true) {
                    Box(Modifier.size(width = vp.widthDp, height = vp.heightDp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.LCARS_SPLIT_FRAME,
                            state = state,
                        ) {
                            Box(Modifier.fillMaxSize().testTag("lcars_parity_viewport"))
                        }
                        HeaderActionIcons(
                            state = state,
                            slotVisibility = HeaderActionSlotVisibility.MODAL_HOST_ONLY,
                            controller = headerActionController,
                            isRootModalHost = true,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Verify >= 85% unobstructed 3D viewport area is preserved.
        val viewportBounds = composeRule.onNodeWithTag("lcars_parity_viewport").getUnclippedBoundsInRoot()
        val unobstructedFraction =
            (viewportBounds.width.value * viewportBounds.height.value) / (vp.widthDp.value * vp.heightDp.value)
        assertTrue(
            "[${vp.name}] Unobstructed viewport ($unobstructedFraction) must stay >= ${LpLayoutModel.MIN_UNOBSTRUCTED_FRACTION}",
            unobstructedFraction >= LpLayoutModel.MIN_UNOBSTRUCTED_FRACTION,
        )

        // Verify >= 48dp trigger touch target and open overflow menu.
        val trigger = composeRule.onNodeWithTag(vp.expectedTriggerTag).assertIsDisplayed()
        val _ = trigger.assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val _ = trigger.performClick()
        composeRule.waitForIdle()

        // Verify Sound Mixer opens UnifiedSoundSheetDialog.
        val soundItem = composeRule.onNodeWithTag("topbar_sound_sheet_menu_item").assertIsDisplayed()
        val _ = soundItem.assertHeightIsAtLeast(48.dp)
        val _ = soundItem.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("topbar_sound_sheet").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun lcarsCompactOverflow_accountHubExposesPresenceAutoReplyGuestHandoffAndAlts() {
        val host = testHost()
        val lcarsPack = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            val headerActionController = rememberHeaderActionIconsController()
            LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsPack) {
                val state = ShellChromeState(
                    title = "Welcome Island",
                    subtitle = "Welcome Island · 128,128",
                    balance = "L$1,250",
                    isWide = true,
                    isCompactHeight = false,
                    viewportWidthDp = 840.dp,
                    snack = snack,
                    host = host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.WORLD,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    packGeometry = LpLayoutModel.geometryFor("lcars"),
                    onOpenSoundSheet = headerActionController::openSoundSheet,
                    onOpenAccountHub = headerActionController::openAccountHub,
                )
                CompositionLocalProvider(LocalRootHeaderActionModalHostPresent provides true) {
                    Box(Modifier.size(width = 840.dp, height = 768.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.LCARS_SPLIT_FRAME,
                            state = state,
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                        HeaderActionIcons(
                            state = state,
                            slotVisibility = HeaderActionSlotVisibility.MODAL_HOST_ONLY,
                            controller = headerActionController,
                            isRootModalHost = true,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_rail_header_actions_button").performClick()
        composeRule.waitForIdle()

        val accountHubItem = composeRule.onNodeWithTag("topbar_account_hub_menu_item").assertIsDisplayed()
        val _ = accountHubItem.assertHeightIsAtLeast(48.dp)
        val _ = accountHubItem.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("account_hub_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("account_hub_autoreply_button").assertExists()
        val _ = composeRule.onNodeWithTag("account_hub_presence_away").assertExists()
        val _ = composeRule.onNodeWithTag("account_hub_guest_handoff_button").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("topbar_alt_switcher_button").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactOverflowTrigger_surfacesUnreadBadgeAndAudioStatusAndRespectsGuestHandoff() {
        val host = testHost()
        val lcarsPack = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            val headerActionController = rememberHeaderActionIconsController()
            LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsPack) {
                val state = ShellChromeState(
                    title = "Welcome Island",
                    subtitle = "Welcome Island · 128,128",
                    balance = "L$1,250",
                    isWide = false,
                    isCompactHeight = false,
                    viewportWidthDp = 360.dp,
                    snack = snack,
                    host = host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.WORLD,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    packGeometry = LpLayoutModel.geometryFor("lcars"),
                    onOpenSoundSheet = headerActionController::openSoundSheet,
                    onOpenAccountHub = headerActionController::openAccountHub,
                )
                Box(Modifier.size(width = 360.dp, height = 640.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LCARS_SPLIT_FRAME,
                        state = state,
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                    HeaderActionIcons(
                        state = state,
                        slotVisibility = HeaderActionSlotVisibility.MODAL_HOST_ONLY,
                        controller = headerActionController,
                        isRootModalHost = true,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Seed an unread notification and verify visible badge + semantics stateDescription.
        val _ = host.session.recordMissedVoiceCall(
            IncomingVoiceCall(
                callId = "call-parity-1",
                sessionId = UUID.randomUUID(),
                callerId = UUID.randomUUID(),
                callerName = "Elena Vance",
            ),
        )
        composeRule.waitForIdle()

        val _ = composeRule
            .onNodeWithTag("shell_lcars_bar_header_actions_button_badge", useUnmergedTree = true)
            .assertIsDisplayed()
        val unreadStateDesc = composeRule
            .onNodeWithTag("shell_lcars_bar_header_actions_button")
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.StateDescription)
        assertNotNull("Expected unread stateDescription on overflow trigger", unreadStateDesc)
        assertTrue(
            "Expected unread count '1' in trigger stateDescription, got '$unreadStateDesc'",
            unreadStateDesc!!.contains("1"),
        )

        // Tapping Notifications opens the notification drawer.
        val _ = composeRule.onNodeWithTag("shell_lcars_bar_header_actions_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("topbar_notifications_menu_item").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue("Expected notification drawer to open", host.notificationDrawerOpen.value)
        host.closeNotificationDrawer()

        // 2. Mark notifications read and mute master audio -> audio status badge + muted stateDescription.
        host.session.markAllNotificationsRead()
        host.setAudio { it.copy(masterMuted = true) }
        composeRule.waitForIdle()

        composeRule
            .onNodeWithTag("shell_lcars_bar_header_actions_button_badge", useUnmergedTree = true)
            .assertDoesNotExist()
        val _ = composeRule
            .onNodeWithTag("shell_lcars_bar_header_actions_button_audio_badge", useUnmergedTree = true)
            .assertIsDisplayed()
        val mutedStateDesc = composeRule
            .onNodeWithTag("shell_lcars_bar_header_actions_button")
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.StateDescription)
        assertNotNull("Expected muted audio stateDescription on overflow trigger", mutedStateDesc)
        assertTrue(
            "Expected muted state in trigger stateDescription, got '$mutedStateDesc'",
            mutedStateDesc!!.contains("MUTE", ignoreCase = true),
        )

        // 3. Enter Guest Handoff Mode with an unread notification -> Account Hub & restricted items hidden,
        // unread badge suppressed, safe unlock & audio controls remain available.
        val _ = host.session.recordMissedVoiceCall(
            IncomingVoiceCall(
                callId = "call-parity-2",
                sessionId = UUID.randomUUID(),
                callerId = UUID.randomUUID(),
                callerName = "Elena Vance",
            ),
        )
        val _ = host.enterGuestHandoffMode(BiometricCapability.AVAILABLE)
        composeRule.waitForIdle()

        composeRule
            .onNodeWithTag("shell_lcars_bar_header_actions_button_badge", useUnmergedTree = true)
            .assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("shell_lcars_bar_header_actions_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("topbar_account_hub_menu_item").assertDoesNotExist()
        composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
        composeRule.onNodeWithTag("topbar_notifications_menu_item").assertDoesNotExist()
        composeRule.onNodeWithTag("topbar_appearance_button").assertDoesNotExist()
        composeRule.onNodeWithTag("topbar_my_profile_button").assertDoesNotExist()
        composeRule.onNodeWithTag("topbar_logout_button").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("topbar_guest_handoff_unlock_menu_item").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("topbar_sound_sheet_menu_item").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("topbar_sound_mute_menu_item").assertIsDisplayed()
    }

    @Test
    fun compactOverflow_opensFallbackSoundSheetWhenCallbackIsOmitted() {
        val host = testHost()
        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val state = ShellChromeState(
                    title = "Welcome Island",
                    subtitle = "Welcome Island · 128,128",
                    balance = "L$1,250",
                    isWide = true,
                    snack = snack,
                    host = host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.WORLD,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                )
                ShellCompactHeaderOverflowMenu(state = state)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_rail_header_actions_button").performClick()
        composeRule.waitForIdle()

        // Account Hub is omitted when onOpenAccountHub is null, while Sound Mixer falls back to UnifiedSoundSheetDialog.
        composeRule.onNodeWithTag("topbar_account_hub_menu_item").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("topbar_sound_sheet_menu_item").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("topbar_sound_sheet").assertIsDisplayed()
        assertFalse("Opening sound mixer must not mutate master mute", host.audioSettings.value.masterMuted)
    }
}
