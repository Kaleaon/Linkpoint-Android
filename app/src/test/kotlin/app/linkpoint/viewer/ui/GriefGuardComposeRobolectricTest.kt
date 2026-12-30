package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.GriefGuardAnomalyKind
import app.linkpoint.core.scene.GriefGuardIncident
import app.linkpoint.core.scene.GriefGuardIncidentDetail
import app.linkpoint.core.scene.GriefGuardSpamChannel
import app.linkpoint.core.scene.GriefGuardState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualComfortMode
import app.linkpoint.core.scene.VisualComfortSettings
import app.linkpoint.viewer.GriefPanicShieldState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocaleFormatters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w480dp-h1400dp")
class GriefGuardComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun safetyAndIntegrationsShowsGriefPanicShieldPillAndActivatesInOneTap() {
        var toggleCalls = 0
        var active = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldToolsMenuSheetContent(
                    avatarPoseEnabled = false,
                    aoEnabled = false,
                    aoSlotShortLabel = "AO",
                    activeTool = ActiveWorldTool.TOOLS_MENU,
                    miniMapVisible = false,
                    quickTouch = false,
                    statsVisible = false,
                    pictureInPictureEnabled = false,
                    developerMode = false,
                    diagnosticPickMode = false,
                    rlvaEnabled = false,
                    rlvaRestrictionsCount = 0,
                    lovenseEnabled = true,
                    lovensePanicStopped = false,
                    mcpActiveOrKilled = true,
                    recentTeleports = emptyList(),
                    canTeleportNow = false,
                    rlvaTeleportBlocked = false,
                    isOffline = false,
                    onSelectTool = {},
                    onToggleMiniMap = {},
                    onToggleQuickTouch = {},
                    onTogglePictureInPicture = {},
                    onToggleStats = {},
                    onToggleDiagnosticPick = {},
                    onPanicStopLovense = {},
                    onTriggerMcpKillSwitch = {},
                    onOpenMoreDestination = {},
                    onOpenAreaSearch = {},
                    onOpenDiagnosticsMore = {},
                    onTeleportHistoryEntry = {},
                    onOpenFullTeleportHistory = {},
                    onClose = {},
                    onHapticChipTap = {},
                    griefPanicShieldActive = active,
                    griefGuardIncidentCount = 0,
                    onToggleGriefPanicShield = {
                        toggleCalls++
                        active = !active
                    },
                )
            }
        }

        val panicPill = composeRule.onNodeWithTag("world_grief_panic_shield_chip")
        val _ = panicPill.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("world_lovense_panic_stop_chip").assertExists()
        val _ = composeRule.onNodeWithTag("world_mcp_kill_switch_chip").assertExists()

        val _ = panicPill.performClick()
        assertEquals(1, toggleCalls)
        assertTrue(active)
    }

    @Test
    fun quarantineTrayOpensReportAbuseDialogWithPrePopulatedTargetAndNoAutoSubmit() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.dismissAbuseReport()

        val offenderId = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee")
        val objectId = UUID.fromString("11111111-2222-4333-8444-555555555555")
        val incident = GriefGuardIncident(
            id = 7L,
            targetId = offenderId,
            targetType = AssetBlacklistType.AVATAR,
            offenderId = offenderId,
            offenderName = "Crasher Griefer",
            objectId = objectId,
            objectName = "Heavy Crasher Mesh",
            reason = GriefGuardAnomalyKind.AVATAR_CRASHER_ARC,
            detail = GriefGuardIncidentDetail.AvatarCrasherArc(
                arcScore = 420_000,
                attachmentCount = 18,
            ),
            timestampMs = 123_456L,
            regionName = "Sandcastle",
            position = Vec3(128f, 64f, 24f),
        )
        val guardState = GriefGuardState(
            incidents = listOf(incident),
            latestBannerIncident = incident,
        )

        var restoredId: UUID? = null
        var promotedId: UUID? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val abuseTarget by host.abuseReportTarget.collectAsStateWithLifecycle()
                GriefGuardQuarantineTraySheet(
                    panicShield = GriefPanicShieldState(active = true),
                    griefGuardState = guardState,
                    onSetPanicShieldActive = host::setGriefPanicShieldActive,
                    onRestoreIncident = { restoredId = it },
                    onPromotePermanent = { promotedId = it.targetId },
                    onReportAbuse = host::openAbuseReportForIncident,
                )
                abuseTarget?.let { target ->
                    ReportAbuseDialog(
                        host = host,
                        target = target,
                        onDismiss = host::dismissAbuseReport,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("grief_guard_quarantine_tray").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("grief_guard_restore_7").assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(offenderId, restoredId)

        val _ = composeRule.onNodeWithTag("grief_guard_blacklist_7").assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(offenderId, promotedId)

        val _ = composeRule.onNodeWithTag("grief_guard_report_7").assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()

        val stagedTarget = host.abuseReportTarget.value
        assertNotNull(stagedTarget)
        assertEquals(offenderId, stagedTarget!!.abuserId)
        assertEquals("Crasher Griefer", stagedTarget.abuserName)
        assertEquals(objectId, stagedTarget.objectId)
        assertEquals("Heavy Crasher Mesh", stagedTarget.objectName)
        assertEquals("Sandcastle", stagedTarget.regionName)
        assertEquals(Vec3(128f, 64f, 24f), stagedTarget.position)

        // ReportAbuseDialog is displayed with pre-populated details and Submit remains disabled until user confirms category + summary.
        val _ = composeRule.onNodeWithTag("report_abuse_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Crasher Griefer ($offenderId)", substring = true).assertIsDisplayed()
        val _ = composeRule.onAllNodesWithText("Sandcastle (128, 64, 24)", substring = true).onLast().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("report_abuse_submit_btn").assertIsNotEnabled()
    }

    @Test
    fun griefGuardDetailLabelFormatsAllFiveVariantsInEnglish() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.US)
        try {
            val formatted = mutableListOf<String>()
            val bannerIncident = GriefGuardIncident(
                id = 1L,
                targetId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000001"),
                targetType = AssetBlacklistType.OBJECT,
                objectName = "Particle Bomb",
                reason = GriefGuardAnomalyKind.PARTICLE_FLOOD,
                detail = GriefGuardIncidentDetail.ParticleFlood(spriteCount = 1_200, budgetSharePercent = 75),
                timestampMs = 1_000L,
                regionName = "Sandbox",
            )
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    formatted.clear()
                    formatted += griefGuardDetailLabel(
                        GriefGuardIncidentDetail.ParticleFlood(spriteCount = 1_200, budgetSharePercent = 75),
                    )
                    formatted += griefGuardDetailLabel(
                        GriefGuardIncidentDetail.ParticleFlood(spriteCount = 300, budgetSharePercent = null),
                    )
                    formatted += griefGuardDetailLabel(
                        GriefGuardIncidentDetail.ParticleFlood(spriteCount = 1, budgetSharePercent = 0),
                    )
                    formatted += griefGuardDetailLabel(
                        GriefGuardIncidentDetail.SoundSpam(triggeredCount = 12, windowSeconds = 2L),
                    )
                    formatted += griefGuardDetailLabel(
                        GriefGuardIncidentDetail.AvatarCrasherArc(arcScore = 420_000, attachmentCount = 18),
                    )
                    formatted += griefGuardDetailLabel(
                        GriefGuardIncidentDetail.AvatarAttachmentBurst(burstDelta = 15),
                    )
                    GriefGuardHudBanner(
                        panicShield = GriefPanicShieldState(active = false),
                        griefGuardState = GriefGuardState(
                            incidents = listOf(bannerIncident),
                            latestBannerIncident = bannerIncident,
                        ),
                        onOpenQuarantineTray = {},
                        onTurnOffPanicShield = {},
                        onUndoIncident = {},
                        onDismissBanner = {},
                    )
                }
            }

            assertEquals(
                listOf(
                    "1,200 sprites (75% budget)",
                    "300 sprites",
                    "1 sprite",
                    "12 triggers/2s",
                    "ARC 420,000 (18 attachments)",
                    "+15 attachments",
                ),
                formatted,
            )
            val _ = composeRule
                .onNodeWithText("Particle flood • 1,200 sprites (75% budget)")
                .assertIsDisplayed()
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun griefGuardDetailLabelFormatsAllFiveVariantsInGerman() {
        RuntimeEnvironment.setQualifiers("+de-rDE")
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.GERMANY)
        try {
            val formatted = mutableListOf<String>()
            val incident = GriefGuardIncident(
                id = 2L,
                targetId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000002"),
                targetType = AssetBlacklistType.AVATAR,
                offenderName = "Crasher Bot",
                reason = GriefGuardAnomalyKind.AVATAR_CRASHER_ARC,
                detail = GriefGuardIncidentDetail.AvatarCrasherArc(arcScore = 420_000, attachmentCount = 18),
                timestampMs = 2_000L,
                regionName = "Sandbox",
            )
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    formatted.clear()
                    formatted += griefGuardDetailLabel(
                        GriefGuardIncidentDetail.ParticleFlood(spriteCount = 1_200, budgetSharePercent = 75),
                    )
                    formatted += griefGuardDetailLabel(
                        GriefGuardIncidentDetail.ParticleFlood(spriteCount = 300, budgetSharePercent = null),
                    )
                    formatted += griefGuardDetailLabel(
                        GriefGuardIncidentDetail.SoundSpam(triggeredCount = 12, windowSeconds = 2L),
                    )
                    formatted += griefGuardDetailLabel(
                        GriefGuardIncidentDetail.AvatarCrasherArc(arcScore = 420_000, attachmentCount = 18),
                    )
                    formatted += griefGuardDetailLabel(
                        GriefGuardIncidentDetail.AvatarAttachmentBurst(burstDelta = 15),
                    )
                    GriefGuardHudBanner(
                        panicShield = GriefPanicShieldState(active = false),
                        griefGuardState = GriefGuardState(
                            incidents = listOf(incident),
                            latestBannerIncident = incident,
                        ),
                        onOpenQuarantineTray = {},
                        onTurnOffPanicShield = {},
                        onUndoIncident = {},
                        onDismissBanner = {},
                    )
                }
            }

            assertEquals(
                listOf(
                    "1.200 Partikel-Sprites (75 % Budget)",
                    "300 Partikel-Sprites",
                    "12 Auslösungen/2 s",
                    "ARC 420.000 (18 Anhänge)",
                    "+15 Anhänge",
                ),
                formatted,
            )
            val _ = composeRule
                .onNodeWithText("Crasher-Avatar (ARC) • ARC 420.000 (18 Anhänge)")
                .assertIsDisplayed()
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun griefGuardDetailLabelFormatsAndIsolatesRtlTokensInArabic() {
        RuntimeEnvironment.setQualifiers("+ar")
        val previousLocale = Locale.getDefault()
        val arabicLocale = Locale.forLanguageTag("ar")
        Locale.setDefault(arabicLocale)
        try {
            val formatted = mutableListOf<String>()
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    formatted.clear()
                    formatted += griefGuardDetailLabel(
                        GriefGuardIncidentDetail.ParticleFlood(spriteCount = 300, budgetSharePercent = 75),
                    )
                    formatted += griefGuardDetailLabel(
                        GriefGuardIncidentDetail.ParticleFlood(spriteCount = 300, budgetSharePercent = null),
                    )
                    formatted += griefGuardDetailLabel(
                        GriefGuardIncidentDetail.SoundSpam(triggeredCount = 12, windowSeconds = 2L),
                    )
                    formatted += griefGuardDetailLabel(
                        GriefGuardIncidentDetail.AvatarCrasherArc(arcScore = 420_000, attachmentCount = 18),
                    )
                    formatted += griefGuardDetailLabel(
                        GriefGuardIncidentDetail.AvatarAttachmentBurst(burstDelta = 15),
                    )
                }
            }

            assertEquals(5, formatted.size)
            assertTrue("Expected Arabic budget label, got ${formatted[0]}", formatted[0].contains("من الميزانية"))
            assertFalse("Expected no budget clause when null, got ${formatted[1]}", formatted[1].contains("%"))
            assertTrue("Expected Arabic seconds unit, got ${formatted[2]}", formatted[2].contains("ث"))
            assertTrue("Expected Arabic attachments label, got ${formatted[3]}", formatted[3].contains("مرفقًا"))
            val expectedSignedToken = "${LocaleFormatters.LRI}+${LocaleFormatters.formatInteger(15, arabicLocale)}${LocaleFormatters.PDI}"
            assertTrue(
                "Expected LTR-isolated signed burst delta $expectedSignedToken in ${formatted[4]}",
                formatted[4].contains(expectedSignedToken),
            )
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun griefGuardCommunicationFloodLabelsAndUnblockAllWorkInEnglish() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.US)
        try {
            val reasons = mutableListOf<String>()
            val details = mutableListOf<String>()
            var unblockAllClicks = 0
            val dialogIncident = GriefGuardIncident(
                id = 11L,
                targetId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000011"),
                targetType = AssetBlacklistType.OBJECT,
                offenderName = "Griefer Resident",
                objectName = "Vendor Bot #4",
                reason = GriefGuardAnomalyKind.SCRIPT_DIALOG_FLOOD,
                detail = GriefGuardIncidentDetail.EventFlood(
                    eventCount = 12,
                    windowSeconds = 2L,
                    channel = GriefGuardSpamChannel.SCRIPT_DIALOG,
                ),
                timestampMs = 1_000L,
                regionName = "Sandbox Island",
                position = Vec3(128f, 94f, 23f),
            )
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    reasons.clear()
                    details.clear()
                    reasons += griefGuardReasonLabel(GriefGuardAnomalyKind.CHAT_FLOOD)
                    reasons += griefGuardReasonLabel(GriefGuardAnomalyKind.IM_FLOOD)
                    reasons += griefGuardReasonLabel(GriefGuardAnomalyKind.SCRIPT_DIALOG_FLOOD)
                    reasons += griefGuardReasonLabel(GriefGuardAnomalyKind.OFFER_FLOOD)
                    reasons += griefGuardReasonLabel(GriefGuardAnomalyKind.TELEPORT_LURE_FLOOD)
                    reasons += griefGuardReasonLabel(GriefGuardAnomalyKind.NEWLINE_FLOOD)

                    details += griefGuardDetailLabel(
                        GriefGuardIncidentDetail.EventFlood(10, 2L, GriefGuardSpamChannel.CHAT),
                    )
                    details += griefGuardDetailLabel(
                        GriefGuardIncidentDetail.EventFlood(10, 2L, GriefGuardSpamChannel.IM),
                    )
                    details += griefGuardDetailLabel(
                        GriefGuardIncidentDetail.EventFlood(12, 2L, GriefGuardSpamChannel.SCRIPT_DIALOG),
                    )
                    details += griefGuardDetailLabel(
                        GriefGuardIncidentDetail.EventFlood(11, 2L, GriefGuardSpamChannel.OFFER),
                    )
                    details += griefGuardDetailLabel(
                        GriefGuardIncidentDetail.EventFlood(10, 2L, GriefGuardSpamChannel.TELEPORT_LURE),
                    )
                    details += griefGuardDetailLabel(
                        GriefGuardIncidentDetail.NewlineFlood(94, GriefGuardSpamChannel.CHAT),
                    )
                    details += griefGuardDetailLabel(
                        GriefGuardIncidentDetail.NewlineFlood(80, GriefGuardSpamChannel.IM),
                    )

                    GriefGuardQuarantineTraySheet(
                        panicShield = GriefPanicShieldState(active = false),
                        griefGuardState = GriefGuardState(
                            incidents = listOf(dialogIncident),
                            latestBannerIncident = dialogIncident,
                        ),
                        onSetPanicShieldActive = {},
                        onRestoreIncident = {},
                        onPromotePermanent = {},
                        onReportAbuse = {},
                        onUnblockAll = { unblockAllClicks++ },
                    )
                }
            }

            assertEquals(
                listOf(
                    "Chat flood",
                    "IM flood",
                    "Script dialog flood",
                    "Inventory offer flood",
                    "Teleport lure flood",
                    "Newline flood",
                ),
                reasons,
            )
            assertEquals(
                listOf(
                    "10 messages/2s",
                    "10 IMs/2s",
                    "12 dialogs/2s",
                    "11 offers/2s",
                    "10 lures/2s",
                    "94 newlines in local chat",
                    "80 newlines in IM",
                ),
                details,
            )

            val unblockBtn = composeRule.onNodeWithTag("grief_guard_unblock_all_button")
            val _ = unblockBtn.assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
            assertEquals(1, unblockAllClicks)
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun settingsAntiSpamSectionUpdatesPrefsAndLiveGriefGuardConfig() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.griefGuard.onSessionOrRegionReset()

        // Quarantine one source to verify Unblock All Spam button clears it.
        val spammer = UUID.fromString("dddddddd-4444-4444-8444-444444444444")
        assertTrue(
            host.griefGuard.recordCommunicationEvent(
                channel = GriefGuardSpamChannel.CHAT,
                sourceId = spammer,
                sourceName = "Spammer",
                messageText = "\n".repeat(90),
            ).blocked,
        )
        assertTrue(host.griefGuard.isQuarantined(spammer))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                androidx.compose.foundation.layout.Column {
                    SettingsAntiSpamSection(host = host)
                }
            }
        }

        // Toggle Check Own Objects -> persists and updates live GriefGuardCoordinator immediately.
        assertFalse(host.griefGuard.antiSpamConfig.includeOwnObjects)
        val _ = composeRule.onNodeWithTag("settings_anti_spam_own_objects_toggle").performClick()
        composeRule.waitForIdle()
        assertTrue(host.antiSpamIncludeOwnObjects.value)
        assertTrue(host.griefGuard.antiSpamConfig.includeOwnObjects)

        // Tap Unblock All Spam -> clears session spam quarantine.
        val _ = composeRule.onNodeWithTag("settings_anti_spam_unblock_all_button")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertFalse(host.griefGuard.isQuarantined(spammer))

        // Toggle master anti-spam switch off -> updates live GriefGuardCoordinator immediately.
        val _ = composeRule.onNodeWithTag("settings_anti_spam_enabled_toggle").performClick()
        composeRule.waitForIdle()
        assertFalse(host.antiSpamEnabled.value)
        assertFalse(host.griefGuard.antiSpamConfig.enabled)

        // Restore defaults for subsequent tests.
        val _ = composeRule.onNodeWithTag("settings_anti_spam_enabled_toggle").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("settings_anti_spam_own_objects_toggle").performClick()
        composeRule.waitForIdle()
        assertTrue(host.griefGuard.antiSpamConfig.enabled)
        assertFalse(host.griefGuard.antiSpamConfig.includeOwnObjects)
    }

    @Test
    fun visualComfortPillAndSheetSwitchPresetsAndDisplayVisualStrobeBanner() {
        var currentSettings = VisualComfortSettings.OFF
        var quarantineOpened = 0
        var panicToggled = 0
        var undoTarget: UUID? = null
        val strobeObjId = UUID.fromString("33333333-4444-4555-8666-777777777777")
        val strobeIncident = GriefGuardIncident(
            id = 42L,
            targetId = strobeObjId,
            targetType = AssetBlacklistType.OBJECT,
            offenderId = UUID.fromString("99999999-8888-4777-8666-555555555555"),
            offenderName = "Club Strobe",
            objectId = strobeObjId,
            objectName = "Flashing Wall",
            reason = GriefGuardAnomalyKind.VISUAL_STROBE,
            detail = GriefGuardIncidentDetail.VisualStrobe(flashHz = 8.5f, sustainedMs = 1_500L),
            timestampMs = 55_000L,
            regionName = "Neon Plaza",
            position = Vec3(128f, 128f, 24f),
        )

        val guardState = GriefGuardState(
            incidents = listOf(strobeIncident),
            latestBannerIncident = strobeIncident,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                androidx.compose.foundation.layout.Column {
                    GriefGuardHudBanner(
                        panicShield = GriefPanicShieldState(active = false),
                        griefGuardState = guardState,
                        onOpenQuarantineTray = { quarantineOpened++ },
                        onTurnOffPanicShield = {},
                        onUndoIncident = { undoTarget = it },
                        onDismissBanner = {},
                    )
                    VisualComfortShieldSheet(
                        settings = currentSettings,
                        panicShieldActive = false,
                        activeQuarantineCount = 1,
                        onSelectMode = { mode -> currentSettings = VisualComfortSettings.forMode(mode) },
                        onToggleStrobeRateCap = { enabled ->
                            currentSettings = currentSettings.copy(strobeRateCapEnabled = enabled)
                        },
                        onToggleGlareCeiling = { enabled ->
                            currentSettings = currentSettings.copy(glareBloomCeilingEnabled = enabled)
                        },
                        onToggleSmoothSkyLightning = { enabled ->
                            currentSettings = currentSettings.copy(smoothSkyLightningEnabled = enabled)
                        },
                        onToggleAutoQuarantineStrobes = { enabled ->
                            currentSettings = currentSettings.copy(autoQuarantineStrobesEnabled = enabled)
                        },
                        onOpenQuarantineTray = { quarantineOpened++ },
                        onTogglePanicShield = { panicToggled++ },
                        onClose = {},
                    )
                }
            }
        }

        // Banner displays VISUAL_STROBE incident and Undo works.
        val _ = composeRule.onNodeWithTag("world_grief_guard_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_grief_guard_undo_button").performClick()
        assertEquals(strobeObjId, undoTarget)

        // Visual Comfort Shield sheet switches presets and toggles switches.
        val _ = composeRule.onNodeWithTag("visual_comfort_preset_comfort").assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(VisualComfortMode.COMFORT, currentSettings.mode)
        val _ = composeRule.onNodeWithTag("visual_comfort_preset_strict").performClick()
        assertEquals(VisualComfortMode.STRICT, currentSettings.mode)
        val _ = composeRule.onNodeWithTag("visual_comfort_open_quarantine_button").performClick()
        assertEquals(1, quarantineOpened)
        val _ = composeRule.onNodeWithTag("visual_comfort_panic_shield_button").performClick()
        assertEquals(1, panicToggled)
    }

    @Test
    fun safetyAndIntegrationsShowsVisualComfortPillAndOpensVisualComfortSheet() {
        var selectedTool: ActiveWorldTool? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldToolsMenuSheetContent(
                    avatarPoseEnabled = false,
                    aoEnabled = false,
                    aoSlotShortLabel = "AO",
                    activeTool = ActiveWorldTool.TOOLS_MENU,
                    miniMapVisible = false,
                    quickTouch = false,
                    statsVisible = false,
                    pictureInPictureEnabled = false,
                    developerMode = false,
                    diagnosticPickMode = false,
                    rlvaEnabled = false,
                    rlvaRestrictionsCount = 0,
                    lovenseEnabled = false,
                    lovensePanicStopped = false,
                    mcpActiveOrKilled = false,
                    recentTeleports = emptyList(),
                    canTeleportNow = false,
                    rlvaTeleportBlocked = false,
                    isOffline = false,
                    onSelectTool = { selectedTool = it },
                    onToggleMiniMap = {},
                    onToggleQuickTouch = {},
                    onTogglePictureInPicture = {},
                    onToggleStats = {},
                    onToggleDiagnosticPick = {},
                    onPanicStopLovense = {},
                    onTriggerMcpKillSwitch = {},
                    onOpenMoreDestination = {},
                    onOpenAreaSearch = {},
                    onOpenDiagnosticsMore = {},
                    onTeleportHistoryEntry = {},
                    onOpenFullTeleportHistory = {},
                    onClose = {},
                    onHapticChipTap = {},
                    visualComfortMode = VisualComfortMode.COMFORT,
                )
            }
        }

        val pill = composeRule.onNodeWithTag("world_visual_comfort_chip")
        val _ = pill.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(ActiveWorldTool.VISUAL_COMFORT, selectedTool)
    }
}
