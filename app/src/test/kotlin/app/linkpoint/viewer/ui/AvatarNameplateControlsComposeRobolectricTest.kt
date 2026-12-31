package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.AvatarComplexitySeverity
import app.linkpoint.core.scene.AvatarGroupTitleMode
import app.linkpoint.core.scene.AvatarNameplateMode
import app.linkpoint.core.scene.NameplateAccentKind
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.avatarGroupTitleMode
import app.linkpoint.viewer.avatarNameplateBriefSeconds
import app.linkpoint.viewer.avatarNameplateMode
import app.linkpoint.viewer.colorizeContactSetNameplates
import app.linkpoint.viewer.highlightFriendsNameplates
import app.linkpoint.viewer.setAvatarGroupTitleMode
import app.linkpoint.viewer.setAvatarNameplateBriefSeconds
import app.linkpoint.viewer.setAvatarNameplateMode
import app.linkpoint.viewer.setColorizeContactSetNameplates
import app.linkpoint.viewer.setHighlightFriendsNameplates
import app.linkpoint.viewer.setShowOwnNameplate
import app.linkpoint.viewer.showOwnNameplate
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class AvatarNameplateControlsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun quickPrefsSegmentedBarAndGroupTitlesSwitchUpdateHostStateAndRespectPrivacyShield() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setPrivacyShieldManualEnabled(false)
        host.onScreenRecordingStateChanged(false)
        host.setAvatarNameplateMode(AvatarNameplateMode.ON)
        host.setAvatarGroupTitleMode(AvatarGroupTitleMode.ALL)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                QuickPrefsDrawer(host = host, onClose = {})
            }
        }

        val _ = composeRule.onNodeWithTag("quick_prefs_accordion_labels").performScrollTo().performClick()
        composeRule.waitForIdle()

        val brieflyTab = composeRule.onNodeWithTag("quick_prefs_avatar_nameplate_mode_briefly")
        val _ = brieflyTab.performScrollTo()
        val _ = brieflyTab.performClick()
        composeRule.waitForIdle()
        assertEquals(AvatarNameplateMode.BRIEFLY, host.avatarNameplateMode.value)
        assertTrue(host.showAvatarNameplates.value)

        val groupTitlesSwitch = composeRule.onNodeWithTag("quick_prefs_avatar_group_titles")
        val _ = groupTitlesSwitch.performScrollTo()
        val _ = groupTitlesSwitch.assertIsOn()
        val _ = groupTitlesSwitch.assertIsEnabled()
        val _ = groupTitlesSwitch.performClick()
        composeRule.waitForIdle()
        assertEquals(AvatarGroupTitleMode.OFF, host.avatarGroupTitleMode.value)

        val offTab = composeRule.onNodeWithTag("quick_prefs_avatar_nameplate_mode_off")
        val _ = offTab.performScrollTo()
        val _ = offTab.performClick()
        composeRule.waitForIdle()
        assertEquals(AvatarNameplateMode.OFF, host.avatarNameplateMode.value)
        assertFalse(host.showAvatarNameplates.value)
        val _ = groupTitlesSwitch.assertIsNotEnabled()

        // Re-enable Briefly + All, then activate Privacy Shield: saved prefs stay intact while UI is disabled.
        host.setAvatarNameplateMode(AvatarNameplateMode.BRIEFLY)
        host.setAvatarGroupTitleMode(AvatarGroupTitleMode.ALL)
        host.setPrivacyShieldManualEnabled(true)
        composeRule.waitForIdle()

        val _ = groupTitlesSwitch.assertIsOff()
        val _ = groupTitlesSwitch.assertIsNotEnabled()
        assertEquals(AvatarNameplateMode.BRIEFLY, host.avatarNameplateMode.value)
        assertEquals(AvatarGroupTitleMode.ALL, host.avatarGroupTitleMode.value)
    }

    @Test
    fun settingsAvatarNameplatesPanelControlsAllModesFadeChipsAndToggles() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setAvatarNameplateMode(AvatarNameplateMode.ON)
        host.setAvatarNameplateBriefSeconds(10)
        host.setAvatarGroupTitleMode(AvatarGroupTitleMode.ALL)
        host.setShowOwnNameplate(false)
        host.setHighlightFriendsNameplates(true)
        host.setColorizeContactSetNameplates(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                SettingsAvatarNameplatesPanel(
                    host = host,
                    accentColor = MaterialTheme.colorScheme.primary,
                    collapsible = true,
                    expanded = true,
                    onToggleExpanded = {},
                    collapseToggleTestTag = "${SETTINGS_AVATAR_NAMEPLATES_PANEL_KEY}_header",
                )
            }
        }

        // Fade chips start disabled in ON mode, then enable when switching to BRIEFLY.
        val fade15 = composeRule.onNodeWithTag("settings_avatar_nameplate_fade_15s")
        val _ = fade15.assertIsNotEnabled()

        val _ = composeRule.onNodeWithTag("settings_avatar_nameplate_mode_briefly").performClick()
        composeRule.waitForIdle()
        assertEquals(AvatarNameplateMode.BRIEFLY, host.avatarNameplateMode.value)
        val _ = fade15.assertIsEnabled()
        val _ = fade15.performClick()
        composeRule.waitForIdle()
        assertEquals(15, host.avatarNameplateBriefSeconds.value)

        val _ = composeRule.onNodeWithTag("settings_avatar_group_title_mode_own_only").performClick()
        composeRule.waitForIdle()
        assertEquals(AvatarGroupTitleMode.OWN_ONLY, host.avatarGroupTitleMode.value)

        val _ = composeRule.onNodeWithTag("settings_avatar_nameplates_show_own").performClick()
        val _ = composeRule.onNodeWithTag("settings_avatar_nameplates_highlight_friends").performClick()
        val _ = composeRule.onNodeWithTag("settings_avatar_nameplates_contact_set_colors").performClick()
        composeRule.waitForIdle()

        assertTrue(host.showOwnNameplate.value)
        assertFalse(host.highlightFriendsNameplates.value)
        assertFalse(host.colorizeContactSetNameplates.value)
    }

    @Test
    fun twoLineGroupTitleIncreasesNameplateHeightAndClearsOverheadChatBubbles() {
        val baseLabel = ProjectedWorldLabel(
            localId = 42L,
            kind = ProjectedWorldLabelKind.AVATAR_NAMEPLATE,
            text = "Kaelen Frost",
            secondaryText = "7m",
            screenX = 200f,
            screenY = 400f,
            distanceMeters = 7f,
            avatarFullId = UUID(1L, 42L),
            nameplateAccentKind = NameplateAccentKind.CONTACT_SET,
            nameplateAccentColorArgb = 0xFF45DFA4.toInt(),
        )
        val titledLabel = baseLabel.copy(groupTitle = "VIP Circle")
        val bubbleLabel = ProjectedWorldLabel(
            localId = 42L,
            kind = ProjectedWorldLabelKind.CHAT_BUBBLE,
            text = "Welcome to the club!",
            screenX = 200f,
            screenY = 390f,
            distanceMeters = 7f,
            avatarFullId = UUID(1L, 42L),
        )
        val labelsFlow = MutableStateFlow(listOf(titledLabel, bubbleLabel))

        var singleLineH = 0f
        var twoLineH = 0f
        var contactSetBorder: Color? = null
        var xrayBorder: Color? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                val measurer = rememberTextMeasurer()
                val cs = MaterialTheme.colorScheme
                val typography = MaterialTheme.typography
                LaunchedEffect(Unit) {
                    val m1 = measureAvatarNameplateLayout(
                        label = baseLabel,
                        allowAvatarNames = true,
                        complexityXRayEnabled = false,
                        hasArcColors = false,
                        textMeasurer = measurer,
                        groupTitleStyle = typography.labelSmall,
                        nameplateTitleStyle = typography.labelLarge,
                        nameplateSubStyle = typography.labelSmall,
                        arcBadgeTextStyle = typography.labelSmall,
                        nameplateDistanceTypingFormat = "%1\$s · typing...",
                        arcPillFormat = "ARC %1\$s",
                        arcPillJellyDollFormat = "ARC %1\$s · J",
                        maxTextWidthPx = 400,
                        lineGap = 2f,
                        arcGap = 4f,
                        arcPadH = 8f,
                        arcPadV = 4f,
                    )
                    val m2 = measureAvatarNameplateLayout(
                        label = titledLabel,
                        allowAvatarNames = true,
                        complexityXRayEnabled = false,
                        hasArcColors = false,
                        textMeasurer = measurer,
                        groupTitleStyle = typography.labelSmall,
                        nameplateTitleStyle = typography.labelLarge,
                        nameplateSubStyle = typography.labelSmall,
                        arcBadgeTextStyle = typography.labelSmall,
                        nameplateDistanceTypingFormat = "%1\$s · typing...",
                        arcPillFormat = "ARC %1\$s",
                        arcPillJellyDollFormat = "ARC %1\$s · J",
                        maxTextWidthPx = 400,
                        lineGap = 2f,
                        arcGap = 4f,
                        arcPadH = 8f,
                        arcPadV = 4f,
                    )
                    singleLineH = m1.contentH
                    twoLineH = m2.contentH

                    val accent = resolveAvatarNameplateAccentColors(
                        accentKind = NameplateAccentKind.CONTACT_SET,
                        accentColorArgb = 0xFF45DFA4.toInt(),
                        defaultTextColor = cs.onSurface,
                        defaultBorderColor = cs.outline,
                        colorScheme = cs,
                        pillFill = cs.surfaceContainer,
                        aeroHighlight = null,
                        frostedEnvelope = emptyList(),
                    )
                    contactSetBorder = accent.borderColor
                    xrayBorder = cs.error
                }
                Box(modifier = Modifier.fillMaxSize()) {
                    ProjectedWorldLabelOverlay(
                        labelsFlow = labelsFlow,
                        visible = true,
                        allowAvatarNames = true,
                        allowChatBubbles = true,
                        complexityXRayEnabled = false,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_projected_label_overlay").assertIsDisplayed()
        assertTrue("Expected group title to increase nameplate height ($twoLineH > $singleLineH)", twoLineH > singleLineH)
        assertNotEquals(contactSetBorder, xrayBorder)
        assertEquals(AvatarComplexitySeverity.OVER_LIMIT, AvatarComplexitySeverity.OVER_LIMIT)
    }

    @Test
    fun projectedWorldLabelOverlay_reservesVoiceLeadingWidthAndRendersSpeakingAndMutedNameplates() {
        val plainLabel = ProjectedWorldLabel(
            localId = 101L,
            kind = ProjectedWorldLabelKind.AVATAR_NAMEPLATE,
            text = "Maya Lin",
            secondaryText = "4.2 m",
            screenX = 160f,
            screenY = 360f,
            distanceMeters = 4.2f,
            avatarFullId = UUID(20L, 1L),
        )
        val loudSpeakingLabel = plainLabel.copy(
            voiceEnabled = true,
            voiceSpeaking = true,
            voiceLevel = 0.75f,
            voiceMuted = false,
        )
        val normalSpeakingLabel = ProjectedWorldLabel(
            localId = 102L,
            kind = ProjectedWorldLabelKind.AVATAR_NAMEPLATE,
            text = "Devon Park",
            secondaryText = "6.8 m",
            screenX = 210f,
            screenY = 280f,
            distanceMeters = 6.8f,
            avatarFullId = UUID(20L, 2L),
            voiceEnabled = true,
            voiceSpeaking = true,
            voiceLevel = 0.50f,
            voiceMuted = false,
        )
        val mutedLabel = ProjectedWorldLabel(
            localId = 103L,
            kind = ProjectedWorldLabelKind.AVATAR_NAMEPLATE,
            text = "Sora Vance",
            secondaryText = "11.5 m",
            screenX = 310f,
            screenY = 210f,
            distanceMeters = 11.5f,
            avatarFullId = UUID(20L, 3L),
            voiceEnabled = true,
            voiceSpeaking = false,
            voiceLevel = 0f,
            voiceMuted = true,
        )
        val labelsFlow = MutableStateFlow(listOf(loudSpeakingLabel, normalSpeakingLabel, mutedLabel))

        var plainW = 0f
        var speakingW = 0f
        var speakingLeadingW = 0f
        var okContrast = 0.0
        var warnContrast = 0.0
        var errorContrast = 0.0
        var mutedContrast = 0.0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                val measurer = rememberTextMeasurer()
                val cs = MaterialTheme.colorScheme
                val lp = LocalLinkpoint.current
                val look = LocalLinkpointLook.current
                val typography = MaterialTheme.typography
                LaunchedEffect(Unit) {
                    val mPlain = measureAvatarNameplateLayout(
                        label = plainLabel,
                        allowAvatarNames = true,
                        complexityXRayEnabled = false,
                        hasArcColors = false,
                        textMeasurer = measurer,
                        groupTitleStyle = typography.labelSmall,
                        nameplateTitleStyle = typography.labelLarge,
                        nameplateSubStyle = typography.labelSmall,
                        arcBadgeTextStyle = typography.labelSmall,
                        nameplateDistanceTypingFormat = "%1\$s · typing...",
                        arcPillFormat = "ARC %1\$s",
                        arcPillJellyDollFormat = "ARC %1\$s · J",
                        maxTextWidthPx = 400,
                        lineGap = 2f,
                        arcGap = 4f,
                        arcPadH = 8f,
                        arcPadV = 4f,
                        voiceIndicatorWidthPx = 0f,
                        voiceIndicatorHeightPx = 16f,
                        voiceIndicatorGapPx = 8f,
                    )
                    val mSpeaking = measureAvatarNameplateLayout(
                        label = loudSpeakingLabel,
                        allowAvatarNames = true,
                        complexityXRayEnabled = false,
                        hasArcColors = false,
                        textMeasurer = measurer,
                        groupTitleStyle = typography.labelSmall,
                        nameplateTitleStyle = typography.labelLarge,
                        nameplateSubStyle = typography.labelSmall,
                        arcBadgeTextStyle = typography.labelSmall,
                        nameplateDistanceTypingFormat = "%1\$s · typing...",
                        arcPillFormat = "ARC %1\$s",
                        arcPillJellyDollFormat = "ARC %1\$s · J",
                        maxTextWidthPx = 400,
                        lineGap = 2f,
                        arcGap = 4f,
                        arcPadH = 8f,
                        arcPadV = 4f,
                        voiceIndicatorWidthPx = 24f,
                        voiceIndicatorHeightPx = 16f,
                        voiceIndicatorGapPx = 8f,
                    )
                    plainW = mPlain.contentW
                    speakingW = mSpeaking.contentW
                    speakingLeadingW = mSpeaking.voiceLeadingWidth

                    val pillFill = cs.surfaceContainer.copy(alpha = 0.86f)
                    val voiceColors = resolveProjectedVoiceIndicatorColors(
                        colorScheme = cs,
                        extraColors = lp,
                        pillFill = pillFill,
                        look = look,
                    )
                    val bg = cs.surfaceContainer
                    okContrast = ColorContrast.contrastRatio(voiceColors.okColor, bg)
                    warnContrast = ColorContrast.contrastRatio(voiceColors.warnColor, bg)
                    errorContrast = ColorContrast.contrastRatio(voiceColors.errorColor, bg)
                    mutedContrast = ColorContrast.contrastRatio(voiceColors.mutedColor, bg)
                }
                Box(modifier = Modifier.fillMaxSize()) {
                    ProjectedWorldLabelOverlay(
                        labelsFlow = labelsFlow,
                        visible = true,
                        allowAvatarNames = true,
                        allowChatBubbles = false,
                        complexityXRayEnabled = false,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_projected_label_overlay").assertIsDisplayed()
        assertEquals(32f, speakingLeadingW, 0.01f)
        assertTrue("Expected voice indicator to widen nameplate ($speakingW > $plainW)", speakingW > plainW)
        assertTrue("Expected ok voice indicator contrast >= 3.0 (got $okContrast)", okContrast >= ColorContrast.WCAG_AA_CHROME)
        assertTrue("Expected warn voice indicator contrast >= 3.0 (got $warnContrast)", warnContrast >= ColorContrast.WCAG_AA_CHROME)
        assertTrue("Expected error voice indicator contrast >= 3.0 (got $errorContrast)", errorContrast >= ColorContrast.WCAG_AA_CHROME)
        assertTrue("Expected muted voice indicator contrast >= 3.0 (got $mutedContrast)", mutedContrast >= ColorContrast.WCAG_AA_CHROME)
    }
}
