package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.AbuseReportCategory
import app.linkpoint.core.model.AbuseReportResult
import app.linkpoint.core.model.AbuseReportTransport
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.GriefGuardAnomalyKind
import app.linkpoint.core.scene.GriefGuardIncident
import app.linkpoint.core.scene.GriefGuardIncidentDetail
import app.linkpoint.core.scene.GriefGuardState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.GriefPanicShieldState
import app.linkpoint.viewer.IncidentEvidenceChatClip
import app.linkpoint.viewer.IncidentEvidenceDossier
import app.linkpoint.viewer.IncidentEvidenceFormatting
import app.linkpoint.viewer.IncidentEvidenceGriefGuardEntry
import app.linkpoint.viewer.IncidentEvidenceLockerStore
import app.linkpoint.viewer.IncidentEvidenceSource
import app.linkpoint.viewer.IncidentEvidenceSubmissionRecord
import app.linkpoint.viewer.IncidentEvidenceTarget
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.activeEvidenceAccountScope
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.ui.components.centeredModalMaxHeightFor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import android.graphics.Color as AndroidColor

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class IncidentEvidenceLockerComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun sampleDossier(
        submitted: Boolean = false,
    ): IncidentEvidenceDossier {
        val offenderA = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val objectB = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val clips = listOf(
            IncidentEvidenceChatClip(
                id = "clip-1",
                senderId = offenderA,
                senderName = "Griefer Alpha",
                bodyText = "Flooding local chat!",
                timestampMs = 1_700_000_000_000L,
                channelLabel = "Local",
                includedInDetails = true,
            ),
            IncidentEvidenceChatClip(
                id = "clip-2",
                senderId = offenderA,
                senderName = "Griefer Alpha",
                bodyText = "Second abusive line",
                timestampMs = 1_700_000_005_000L,
                channelLabel = "Local",
                includedInDetails = true,
            ),
        )
        return IncidentEvidenceDossier(
            id = "dossier-1",
            source = IncidentEvidenceSource.PANIC_SHIELD,
            createdAtMs = 1_700_000_010_000L,
            updatedAtMs = 1_700_000_010_000L,
            regionName = "Sandcastle Central",
            regionId = UUID.fromString("33333333-3333-3333-3333-333333333333"),
            position = Vec3(128f, 64f, 25f),
            screenshotJ2kFileName = "dossier-1.j2c",
            screenshotThumbFileName = null,
            screenshotCapturedAtMs = 1_700_000_010_000L,
            targets = listOf(
                IncidentEvidenceTarget(
                    id = "target-a",
                    abuserId = offenderA,
                    abuserName = "Griefer Alpha",
                    isObject = false,
                    distanceMeters = 9f,
                ),
                IncidentEvidenceTarget(
                    id = "target-b",
                    objectId = objectB,
                    objectName = "Lag Emitter Box",
                    isObject = true,
                    distanceMeters = 4f,
                ),
            ),
            selectedTargetId = "target-a",
            chatClips = clips,
            griefGuardIncidents = emptyList(),
            categoryId = AbuseReportCategory.DISTURBING_PEACE_REGION_RESOURCES.id,
            summary = "Particle flood in sandbox",
            details = IncidentEvidenceFormatting.syncDetailsWithEvidence(
                currentDetails = "Captured during panic shield.",
                chatClips = clips,
                griefGuardIncidents = emptyList(),
            ),
            attachScreenshot = true,
            submission = if (submitted) {
                IncidentEvidenceSubmissionRecord(
                    submittedAtMs = 1_700_000_060_000L,
                    transport = AbuseReportTransport.CAPABILITY_WITH_SCREENSHOT,
                    screenshotUploaded = true,
                    message = "Submitted via capability",
                )
            } else {
                null
            },
        )
    }

    @Test
    fun dossierInspectionAllowsTargetSwitchChatToggleDraftAutoSaveAndExplicitSubmitOnly() {
        var dossier by mutableStateOf(sampleDossier())
        var submitCount = 0
        var dismissed = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                IncidentEvidenceLockerContent(
                    dossiers = listOf(dossier),
                    activeDossier = dossier,
                    thumbnailBytes = null,
                    isSubmitting = false,
                    errorMessage = null,
                    onSelectDossier = {},
                    onCreateNewDraft = {},
                    onDeleteDossier = {},
                    onSelectTarget = { _, targetId ->
                        dossier = dossier.copy(selectedTargetId = targetId)
                    },
                    onToggleChatClip = { _, clipId, included ->
                        val nextClips = dossier.chatClips.map { c ->
                            if (c.id == clipId) c.copy(includedInDetails = included) else c
                        }
                        dossier = dossier.copy(
                            chatClips = nextClips,
                            details = IncidentEvidenceFormatting.syncDetailsWithEvidence(
                                currentDetails = dossier.details,
                                chatClips = nextClips,
                                griefGuardIncidents = dossier.griefGuardIncidents,
                            ),
                        )
                    },
                    onSelectCategory = { _, category ->
                        dossier = dossier.copy(categoryId = category.id)
                    },
                    onUpdateSummary = { _, summary ->
                        dossier = dossier.copy(summary = summary)
                    },
                    onUpdateDetails = { _, details ->
                        dossier = dossier.copy(details = details)
                    },
                    onSubmitDossier = { submitCount++ },
                    onClose = { dismissed = true },
                )
            }
        }

        // Never auto-submits on open.
        assertEquals(0, submitCount)
        val _ = composeRule.onNodeWithTag("incident_evidence_locker_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("evidence_locker_scene_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("evidence_locker_frozen_badge").assertIsDisplayed()

        // Switch offender/object target chip.
        val _ = composeRule.onNodeWithTag("evidence_locker_target_chip_target-b").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("target-b", dossier.selectedTargetId)

        // Verify clipped chat checkbox exposes a localized accessible name and >= 48dp height.
        val chatCheckbox = composeRule.onNodeWithTag("evidence_locker_chat_checkbox_clip-1")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val chatCheckboxCd = chatCheckbox.fetchSemanticsNode().config
            .getOrNull(SemanticsProperties.ContentDescription)
            .orEmpty()
            .joinToString(" ")
        assertTrue(
            "Expected non-empty accessible name referencing clip sender, got: '$chatCheckboxCd'",
            chatCheckboxCd.isNotBlank() && chatCheckboxCd.contains("Griefer Alpha"),
        )

        // Toggle clipped chat line checkbox and verify details field updates.
        val _ = composeRule.onNodeWithTag("evidence_locker_chat_clip_clip-1").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertFalse(dossier.chatClips.first { it.id == "clip-1" }.includedInDetails)
        assertFalse(dossier.details.contains("Flooding local chat!"))
        assertTrue(dossier.details.contains("Second abusive line"))

        // Edit summary; auto-saves directly without discard prompt on close.
        val summaryField = composeRule.onNodeWithTag("evidence_locker_summary_field").performScrollTo()
        summaryField.performTextClearance()
        summaryField.performTextInput("Updated grief report")
        composeRule.waitForIdle()
        assertEquals("Updated grief report", dossier.summary)

        // Explicit Submit Report tap submits once.
        val submitBtn = composeRule.onNodeWithTag("evidence_locker_submit_btn")
        val submitBounds = submitBtn.getUnclippedBoundsInRoot()
        assertTrue(
            "Submit Report button must be at least 48dp tall",
            (submitBounds.bottom - submitBounds.top) >= 48.dp,
        )
        val _ = submitBtn.performClick()
        composeRule.waitForIdle()
        assertEquals(1, submitCount)

        // Closing dismisses immediately with no discard confirmation dialog.
        val _ = composeRule.onNodeWithTag("evidence_locker_back_btn").performClick()
        composeRule.waitForIdle()
        assertTrue(dismissed)
        assertEquals("Updated grief report", dossier.summary)
    }

    @Test
    fun submittedDossierShowsSubmittedBadgeAndDeleteButtonInsteadOfSubmit() {
        var deletedId: String? = null
        val submittedDossier = sampleDossier(submitted = true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                IncidentEvidenceLockerContent(
                    dossiers = listOf(submittedDossier),
                    activeDossier = submittedDossier,
                    thumbnailBytes = null,
                    isSubmitting = false,
                    errorMessage = null,
                    onSelectDossier = {},
                    onCreateNewDraft = {},
                    onDeleteDossier = { deletedId = it },
                    onSelectTarget = { _, _ -> },
                    onToggleChatClip = { _, _, _ -> },
                    onSelectCategory = { _, _ -> },
                    onUpdateSummary = { _, _ -> },
                    onUpdateDetails = { _, _ -> },
                    onSubmitDossier = {},
                    onClose = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("evidence_locker_submitted_badge").assertIsDisplayed()
        val deleteBtn = composeRule.onNodeWithTag("evidence_locker_delete_submitted_btn")
        val _ = deleteBtn.assertIsDisplayed()
        val _ = deleteBtn.performClick()
        composeRule.waitForIdle()
        assertEquals(submittedDossier.id, deletedId)
    }

    @Test
    fun submittedDossierLocksTargetChipsAtSurfaceLayerAndRejectsClicks() {
        var selectedTargetCalls = 0
        val submittedDossier = sampleDossier(submitted = true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                IncidentEvidenceLockerContent(
                    dossiers = listOf(submittedDossier),
                    activeDossier = submittedDossier,
                    thumbnailBytes = null,
                    isSubmitting = false,
                    errorMessage = null,
                    onSelectDossier = {},
                    onCreateNewDraft = {},
                    onDeleteDossier = {},
                    onSelectTarget = { _, _ -> selectedTargetCalls++ },
                    onToggleChatClip = { _, _, _ -> },
                    onSelectCategory = { _, _ -> },
                    onUpdateSummary = { _, _ -> },
                    onUpdateDetails = { _, _ -> },
                    onSubmitDossier = {},
                    onClose = {},
                )
            }
        }

        val targetChipA = composeRule.onNodeWithTag("evidence_locker_target_chip_target-a")
            .performScrollTo()
            .assertIsNotEnabled()
        val targetChipB = composeRule.onNodeWithTag("evidence_locker_target_chip_target-b")
            .performScrollTo()
            .assertIsNotEnabled()
        val _ = targetChipA.performClick()
        val _ = targetChipB.performClick()
        composeRule.waitForIdle()
        assertEquals("Locked target chips must not fire onSelectTarget", 0, selectedTargetCalls)
    }

    @Test
    fun chatMessageActionSheetShowsClipToEvidenceLockerWithAccessibleHeight() {
        val peerId = UUID.randomUUID()
        var clippedTarget: ChatMessageActionTarget? = null
        var dismissed = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ChatMessageActionSheet(
                    target = ChatMessageActionTarget(
                        messageId = 77L,
                        senderId = peerId,
                        senderName = "Griefer Resident",
                        bodyText = "Spam payload",
                        isOutgoing = false,
                        isObject = false,
                        canBlock = true,
                        isMuted = false,
                        canSendIm = true,
                        timestampMs = 1_700_000_000_000L,
                        channelLabel = "Local",
                    ),
                    onDismiss = { dismissed = true },
                    onOpenProfile = { _, _ -> },
                    onCopyMessage = {},
                    onToggleBlock = { _, _, _, _ -> },
                    onClipToEvidenceLocker = { clippedTarget = it },
                )
            }
        }

        val clipNode = composeRule.onNodeWithTag("chat_message_action_clip_evidence")
        val _ = clipNode.assertIsDisplayed()
        val _ = clipNode.assertTextContains("Clip to Evidence Locker")
        val bounds = clipNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Clip to Evidence Locker row must meet 48dp touch target",
            (bounds.bottom - bounds.top) >= 48.dp,
        )
        val _ = clipNode.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(77L, clippedTarget?.messageId)
        assertTrue(dismissed)
    }

    @Test
    fun griefGuardTrayExposesOpenEvidenceLockerAndClipIncidentActions() {
        val incident = GriefGuardIncident(
            id = 101L,
            targetId = UUID.randomUUID(),
            targetType = AssetBlacklistType.OBJECT,
            offenderId = UUID.randomUUID(),
            offenderName = "Griefer Alpha",
            objectId = UUID.randomUUID(),
            objectName = "Particle Bomb",
            reason = GriefGuardAnomalyKind.PARTICLE_FLOOD,
            detail = GriefGuardIncidentDetail.ParticleFlood(spriteCount = 4096),
            timestampMs = 1_700_000_000_000L,
            regionName = "Sandcastle Central",
            position = Vec3(128f, 128f, 24f),
        )
        var clipped: GriefGuardIncident? = null
        var openedLocker = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GriefGuardQuarantineTraySheet(
                    panicShield = GriefPanicShieldState(active = true),
                    griefGuardState = GriefGuardState(incidents = listOf(incident)),
                    onSetPanicShieldActive = {},
                    onRestoreIncident = {},
                    onPromotePermanent = {},
                    onReportAbuse = {},
                    onClipToEvidenceLocker = { clipped = it },
                    onOpenEvidenceLocker = { openedLocker = true },
                    evidenceDossierCount = 2,
                )
            }
        }

        val openBtn = composeRule.onNodeWithTag("grief_guard_open_evidence_locker_button")
        val _ = openBtn.performScrollTo().assertIsDisplayed()
        val _ = openBtn.performClick()
        composeRule.waitForIdle()
        assertTrue(openedLocker)

        val clipBtn = composeRule.onNodeWithTag("grief_guard_clip_evidence_${incident.id}")
        val _ = clipBtn.performScrollTo().assertIsDisplayed()
        val _ = clipBtn.performClick()
        composeRule.waitForIdle()
        assertEquals(incident.id, clipped?.id)
    }

    @Test
    fun evidenceLockerSheetDebouncesDraftPersistenceAndUpdatesSubmitButtonImmediately() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val scope = app.host.activeEvidenceAccountScope()
        val _ = app.host.incidentEvidenceLockerStore.clearAccount(scope)
        val created = requireNotNull(
            app.host.incidentEvidenceLockerStore.createDossier(
                accountScope = scope,
                source = IncidentEvidenceSource.MANUAL,
                regionName = "Sandcastle Central",
                categoryId = AbuseReportCategory.DISTURBING_PEACE_REGION_RESOURCES.id,
                summary = "",
                details = "Initial note",
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                IncidentEvidenceLockerSheet(
                    host = app.host,
                    onDismiss = {},
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = composeRule.onNodeWithTag("evidence_locker_summary_field").fetchSemanticsNode()
                true
            }.getOrDefault(false)
        }

        val _ = composeRule.onNodeWithTag("evidence_locker_submit_btn").assertIsNotEnabled()
        val revisionBeforeTyping = app.host.incidentEvidenceLockerStore.revision.value

        composeRule.onNodeWithTag("evidence_locker_summary_field")
            .performScrollTo()
            .performTextInput("Debounced grief summary")
        composeRule.waitForIdle()

        // Submit button enables immediately from local draft state without synchronous disk write.
        val _ = composeRule.onNodeWithTag("evidence_locker_submit_btn").assertIsEnabled()
        assertEquals(
            "Typing must not synchronously write to IncidentEvidenceLockerStore on keystroke",
            revisionBeforeTyping,
            app.host.incidentEvidenceLockerStore.revision.value,
        )
        assertEquals("", app.host.incidentEvidenceLockerStore.getDossier(scope, created.id)?.summary)

        // Advance past the debounce window and verify background persistence completes.
        composeRule.mainClock.advanceTimeBy(500L)
        composeRule.waitForIdle()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            app.host.incidentEvidenceLockerStore.getDossier(scope, created.id)?.summary == "Debounced grief summary"
        }
        assertEquals(
            "Debounced grief summary",
            app.host.incidentEvidenceLockerStore.getDossier(scope, created.id)?.summary,
        )
    }

    @Test
    fun evidenceLockerSheetFlushesPendingDraftBeforeSubmit() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val scope = app.host.activeEvidenceAccountScope()
        val _ = app.host.incidentEvidenceLockerStore.clearAccount(scope)
        val created = requireNotNull(
            app.host.incidentEvidenceLockerStore.createDossier(
                accountScope = scope,
                source = IncidentEvidenceSource.MANUAL,
                regionName = "Sandcastle Central",
                categoryId = AbuseReportCategory.HARASSMENT_VERBAL_ABUSE.id,
                summary = "Old summary",
                details = "Old details",
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                IncidentEvidenceLockerSheet(
                    host = app.host,
                    onDismiss = {},
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = composeRule.onNodeWithTag("evidence_locker_summary_field").fetchSemanticsNode()
                true
            }.getOrDefault(false)
        }

        val summaryField = composeRule.onNodeWithTag("evidence_locker_summary_field").performScrollTo()
        summaryField.performTextClearance()
        summaryField.performTextInput("Flushed right before submit")
        composeRule.waitForIdle()

        // Tap Submit immediately without waiting for the debounce timer.
        val _ = composeRule.onNodeWithTag("evidence_locker_submit_btn").performClick()
        composeRule.waitForIdle()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            app.host.incidentEvidenceLockerStore.getDossier(scope, created.id)?.summary == "Flushed right before submit"
        }
        assertEquals(
            "Flushed right before submit",
            app.host.incidentEvidenceLockerStore.getDossier(scope, created.id)?.summary,
        )
    }

    @Test
    fun evidenceLockerSheetFlushesPendingDraftOnDispose() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val scope = app.host.activeEvidenceAccountScope()
        val _ = app.host.incidentEvidenceLockerStore.clearAccount(scope)
        val created = requireNotNull(
            app.host.incidentEvidenceLockerStore.createDossier(
                accountScope = scope,
                source = IncidentEvidenceSource.MANUAL,
                regionName = "Sandcastle Central",
                categoryId = AbuseReportCategory.HARASSMENT_VERBAL_ABUSE.id,
                summary = "Initial summary",
                details = "Initial details",
            ),
        )
        var showSheet by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (showSheet) {
                    IncidentEvidenceLockerSheet(
                        host = app.host,
                        onDismiss = { showSheet = false },
                    )
                }
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = composeRule.onNodeWithTag("evidence_locker_summary_field").fetchSemanticsNode()
                true
            }.getOrDefault(false)
        }

        val summaryField = composeRule.onNodeWithTag("evidence_locker_summary_field").performScrollTo()
        summaryField.performTextClearance()
        summaryField.performTextInput("Persisted on dispose")
        composeRule.waitForIdle()

        // Dispose immediately before debounce elapses.
        showSheet = false
        composeRule.waitForIdle()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            app.host.incidentEvidenceLockerStore.getDossier(scope, created.id)?.summary == "Persisted on dispose"
        }
        assertEquals(
            "Persisted on dispose",
            app.host.incidentEvidenceLockerStore.getDossier(scope, created.id)?.summary,
        )
    }

    @Test
    fun evidenceLockerSheetChatClipTogglePreservesUnsavedNotesAndReconcilesDetails() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val scope = app.host.activeEvidenceAccountScope()
        val _ = app.host.incidentEvidenceLockerStore.clearAccount(scope)
        val clips = listOf(
            IncidentEvidenceChatClip(
                id = "clip-1",
                senderName = "Griefer Alpha",
                bodyText = "First spam line",
                timestampMs = 1_700_000_000_000L,
                channelLabel = "Local",
                includedInDetails = true,
            ),
            IncidentEvidenceChatClip(
                id = "clip-2",
                senderName = "Griefer Alpha",
                bodyText = "Second spam line",
                timestampMs = 1_700_000_005_000L,
                channelLabel = "Local",
                includedInDetails = true,
            ),
        )
        val created = requireNotNull(
            app.host.incidentEvidenceLockerStore.createDossier(
                accountScope = scope,
                source = IncidentEvidenceSource.CHAT_CLIP,
                regionName = "Sandcastle Central",
                chatClips = clips,
                details = "Original note",
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                IncidentEvidenceLockerSheet(
                    host = app.host,
                    onDismiss = {},
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = composeRule.onNodeWithTag("evidence_locker_details_field").fetchSemanticsNode()
                true
            }.getOrDefault(false)
        }

        val detailsField = composeRule.onNodeWithTag("evidence_locker_details_field").performScrollTo()
        detailsField.performTextClearance()
        detailsField.performTextInput("Unsaved resident observation")
        composeRule.waitForIdle()

        // Toggle clip-1 off before the debounce fires.
        val _ = composeRule.onNodeWithTag("evidence_locker_chat_clip_clip-1").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            val loaded = app.host.incidentEvidenceLockerStore.getDossier(scope, created.id)
            loaded?.chatClips?.firstOrNull { it.id == "clip-1" }?.includedInDetails == false
        }
        val persisted = requireNotNull(app.host.incidentEvidenceLockerStore.getDossier(scope, created.id))
        assertTrue(persisted.details.contains("Unsaved resident observation"))
        assertFalse(persisted.details.contains("First spam line"))
        assertTrue(persisted.details.contains("Second spam line"))
    }

    @Test
    fun reportAbuseDialogDebouncesDossierDraftAndFlushesOnCloseWithoutDiscardPrompt() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val scope = app.host.activeEvidenceAccountScope()
        val _ = app.host.incidentEvidenceLockerStore.clearAccount(scope)
        val created = requireNotNull(
            app.host.incidentEvidenceLockerStore.createDossier(
                accountScope = scope,
                source = IncidentEvidenceSource.PANIC_SHIELD,
                regionName = "Sandbox",
                categoryId = AbuseReportCategory.HARASSMENT_VERBAL_ABUSE.id,
                summary = "Initial dossier summary",
                details = "Initial dossier details",
            ),
        )
        var showDialog by mutableStateOf(true)
        val target = ViewerHost.AbuseReportTarget(
            abuserName = "Griefer Resident",
            regionName = "Sandbox",
            dossierId = created.id,
            initialCategory = AbuseReportCategory.HARASSMENT_VERBAL_ABUSE,
            initialSummary = created.summary,
            initialDetails = created.details,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (showDialog) {
                    ReportAbuseDialog(
                        host = app.host,
                        target = target,
                        onDismiss = { showDialog = false },
                    )
                }
            }
        }

        val revisionBeforeTyping = app.host.incidentEvidenceLockerStore.revision.value
        val summaryField = composeRule.onNodeWithTag("report_abuse_summary_field")
        summaryField.performTextClearance()
        summaryField.performTextInput("Updated via abuse dialog")
        composeRule.waitForIdle()

        assertEquals(
            "ReportAbuseDialog must not write synchronously on every keystroke",
            revisionBeforeTyping,
            app.host.incidentEvidenceLockerStore.revision.value,
        )

        // Closing a dossier-backed report flushes in the background with zero discard prompts.
        val _ = composeRule.onNodeWithTag("report_abuse_cancel_btn").performClick()
        composeRule.waitForIdle()
        assertFalse(showDialog)
        composeRule.onNodeWithTag("report_abuse_discard_confirm").assertDoesNotExist()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            app.host.incidentEvidenceLockerStore.getDossier(scope, created.id)?.summary == "Updated via abuse dialog"
        }
        assertEquals(
            "Updated via abuse dialog",
            app.host.incidentEvidenceLockerStore.getDossier(scope, created.id)?.summary,
        )
    }

    @Test
    fun typingInEvidenceLockerDoesNotReloadThumbnailAndFlushesOnSubmitAndClose() {
        val root = tempFolder.newFolder("evidence_compose_typing")
        val accountScope = "secondlife_alice"
        val store = IncidentEvidenceLockerStore(
            rootDir = root,
            clockMs = { 1_700_000_000_000L },
            ioDispatcher = Dispatchers.Unconfined,
        )
        val created = requireNotNull(
            store.createDossier(
                accountScope = accountScope,
                source = IncidentEvidenceSource.PANIC_SHIELD,
                regionName = "Sandcastle Central",
                categoryId = AbuseReportCategory.DISTURBING_PEACE_REGION_RESOURCES.id,
                summary = "Initial",
                details = "Initial details",
                j2kBytes = byteArrayOf(0x00, 0x00, 0x00, 0x0C),
                thumbnailJpegBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()),
            ),
        )
        val revisionBeforeTyping = store.revision.value
        val thumbLoadCount = AtomicInteger(0)
        var submittedSummarySnapshot: String? = null
        var closedDetailsSnapshot: String? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                IncidentEvidenceLockerSheetBody(
                    store = store,
                    accountScope = accountScope,
                    initialSelectedId = created.id,
                    isSubmitting = false,
                    errorMessage = null,
                    onClearError = {},
                    onCreateNewDraft = { null },
                    onSubmitDossier = { id ->
                        submittedSummarySnapshot = store.getDossier(accountScope, id)?.summary
                    },
                    onClose = {
                        closedDetailsSnapshot = store.getDossier(accountScope, created.id)?.details
                    },
                    readThumbnailBytes = { scope, id ->
                        val _ = thumbLoadCount.incrementAndGet()
                        store.readScreenshotThumbBytes(scope, id)
                    },
                    draftPersistDebounceMs = 5_000L,
                )
            }
        }

        composeRule.waitForIdle()
        assertEquals("Thumbnail should load once on initial open", 1, thumbLoadCount.get())

        // Type multiple edits into summary and details without triggering per-keystroke store writes or thumbnail reloads.
        val summaryField = composeRule.onNodeWithTag("evidence_locker_summary_field").performScrollTo()
        summaryField.performTextClearance()
        summaryField.performTextInput("Rapid")
        summaryField.performTextInput(" typing")
        summaryField.performTextInput(" test")
        composeRule.waitForIdle()

        assertEquals(
            "Debounced typing must not bump store revision per keystroke",
            revisionBeforeTyping,
            store.revision.value,
        )
        assertEquals(
            "Typing must not reload thumbnail bytes",
            1,
            thumbLoadCount.get(),
        )

        // Clicking Submit flushes pending draft immediately before onSubmitDossier runs.
        val _ = composeRule.onNodeWithTag("evidence_locker_submit_btn").performClick()
        composeRule.waitForIdle()
        assertEquals("Rapid typing test", submittedSummarySnapshot)
        assertEquals(
            "Flushing draft and bumping revision must not reload thumbnail",
            1,
            thumbLoadCount.get(),
        )

        // Edit details and click Close -> flushes pending draft immediately before onClose runs.
        val detailsField = composeRule.onNodeWithTag("evidence_locker_details_field").performScrollTo()
        detailsField.performTextClearance()
        detailsField.performTextInput("Flushed on dismiss")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("evidence_locker_back_btn").performClick()
        composeRule.waitForIdle()
        assertEquals("Flushed on dismiss", closedDetailsSnapshot)
        assertEquals(
            "Thumbnail must still have loaded only once",
            1,
            thumbLoadCount.get(),
        )
    }

    @Test
    fun sceneCaptionScrim_flattensToOpaqueFillUnderFlatWireframeChromeAndPreservesGradientOtherwise() {
        val translucentScrimBottom = Color(0xFF141820).copy(alpha = 0.92f)

        val defaultScrim = resolveIncidentEvidenceSceneCaptionScrim(
            scrimBottomColor = translucentScrimBottom,
        )
        assertNull(defaultScrim.flatFillColor)
        assertEquals(
            listOf(Color.Transparent, translucentScrimBottom),
            defaultScrim.gradientStops,
        )

        val flatScrim = resolveIncidentEvidenceSceneCaptionScrim(
            scrimBottomColor = translucentScrimBottom,
            useFlatWireframeChrome = true,
        )
        val expectedOpaque = translucentScrimBottom.copy(alpha = 1f)
        assertNotNull(flatScrim.flatFillColor)
        assertEquals(1f, flatScrim.flatFillColor!!.alpha, 0f)
        assertEquals(expectedOpaque, flatScrim.flatFillColor)
        assertEquals(listOf(expectedOpaque, expectedOpaque), flatScrim.gradientStops)

        val contrastFailures = mutableListOf<String>()
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST)
            val scrimBottom = cs.surface.copy(alpha = 0.92f)
            val resolved = resolveIncidentEvidenceSceneCaptionScrim(
                scrimBottomColor = scrimBottom,
                useFlatWireframeChrome = true,
            )
            val flatFill = resolved.flatFillColor
            if (flatFill == null || flatFill.alpha != 1f) {
                contrastFailures += "${palette.key}: expected opaque flat fill"
                continue
            }
            val ratio = ColorContrast.contrastRatio(cs.onSurface, flatFill)
            if (ratio < ColorContrast.WCAG_AA_TEXT) {
                contrastFailures += "${palette.key}: onSurface contrast $ratio < ${ColorContrast.WCAG_AA_TEXT}"
            }
        }
        assertTrue(
            "Brutalist scene caption scrim contrast failures:\n${contrastFailures.joinToString("\n")}",
            contrastFailures.isEmpty(),
        )
    }

    @Test
    fun frozenSceneCard_rendersCaptionScrimInBrutalistLayoutPack() {
        val store = IncidentEvidenceLockerStore(
            rootDir = tempFolder.newFolder("evidence-brutalist"),
            clockMs = { 1_700_000_000_000L },
            ioDispatcher = Dispatchers.Unconfined,
        )
        val accountScope = "agent-brutalist"
        val created = requireNotNull(
            store.createDossier(
                accountScope = accountScope,
                source = IncidentEvidenceSource.PANIC_SHIELD,
                regionName = "Sandcastle Central",
                position = Vec3(128f, 64f, 25f),
                categoryId = AbuseReportCategory.DISTURBING_PEACE_REGION_RESOURCES.id,
                summary = "Brutalist flat scrim check",
                details = "Verifies opaque flat caption scrim renders cleanly",
            ),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.BRUTALIST,
            ) {
                IncidentEvidenceLockerSheetBody(
                    store = store,
                    accountScope = accountScope,
                    initialSelectedId = created.id,
                    isSubmitting = false,
                    errorMessage = null,
                    onClearError = {},
                    onCreateNewDraft = { null },
                    onSubmitDossier = {},
                    onClose = {},
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("evidence_locker_scene_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("evidence_locker_scene_caption_scrim").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Sandcastle Central", substring = true).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun evidenceLockerRendersAsBoundedCenteredModalOnDesktopTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val scope = app.host.activeEvidenceAccountScope()
        val _ = app.host.incidentEvidenceLockerStore.clearAccount(scope)
        val _ = requireNotNull(
            app.host.incidentEvidenceLockerStore.createDossier(
                accountScope = scope,
                source = IncidentEvidenceSource.PANIC_SHIELD,
                regionName = "Sandcastle Central",
                categoryId = AbuseReportCategory.DISTURBING_PEACE_REGION_RESOURCES.id,
                summary = "Desktop tablet framing check",
                details = "Verify bounded centered modal geometry on desktop tablets.",
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                IncidentEvidenceLockerSheet(
                    host = app.host,
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val modal = composeRule.onNodeWithTag("adaptive_centered_modal").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("incident_evidence_locker_sheet").assertIsDisplayed()
        val modalBounds = modal.getUnclippedBoundsInRoot()
        val modalWidth = modalBounds.right - modalBounds.left
        val modalHeight = modalBounds.bottom - modalBounds.top
        val maxCenteredHeight = centeredModalMaxHeightFor(800.dp)

        assertTrue(
            "Expected desktop centered modal width <= 560.dp, got $modalWidth",
            modalWidth <= 561.dp,
        )
        assertTrue(
            "Expected desktop centered modal height <= $maxCenteredHeight, got $modalHeight",
            modalHeight <= maxCenteredHeight + 1.dp,
        )
        assertTrue(
            "Expected centered modal left scrim margin > 16.dp (not TopStart-pinned), got ${modalBounds.left}",
            modalBounds.left > 16.dp,
        )
        assertTrue(
            "Expected centered modal right scrim margin > 16.dp, got right=${modalBounds.right}",
            (1280.dp - modalBounds.right) > 16.dp,
        )
        assertTrue(
            "Expected centered modal top scrim margin > 16.dp, got ${modalBounds.top}",
            modalBounds.top > 16.dp,
        )
        assertTrue(
            "Expected centered modal bottom scrim margin > 16.dp, got bottom=${modalBounds.bottom}",
            (800.dp - modalBounds.bottom) > 16.dp,
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun evidenceLockerRendersAsTrailingSideSheetOnMediumTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val scope = app.host.activeEvidenceAccountScope()
        val _ = app.host.incidentEvidenceLockerStore.clearAccount(scope)
        val _ = requireNotNull(
            app.host.incidentEvidenceLockerStore.createDossier(
                accountScope = scope,
                source = IncidentEvidenceSource.PANIC_SHIELD,
                regionName = "Sandcastle Central",
                categoryId = AbuseReportCategory.DISTURBING_PEACE_REGION_RESOURCES.id,
                summary = "Medium tablet framing check",
                details = "Verify trailing side sheet geometry on medium tablets.",
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                IncidentEvidenceLockerSheet(
                    host = app.host,
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val sideSheet = composeRule.onNodeWithTag("adaptive_trailing_side_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("incident_evidence_locker_sheet").assertIsDisplayed()
        val sheetBounds = sideSheet.getUnclippedBoundsInRoot()
        val sheetWidth = sheetBounds.right - sheetBounds.left

        assertTrue(
            "Expected medium tablet trailing side sheet width <= 480.dp, got $sheetWidth",
            sheetWidth <= 481.dp,
        )
        assertTrue(
            "Expected trailing side sheet to leave leading scrim clearance, got left=${sheetBounds.left}",
            sheetBounds.left > 200.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun evidenceLockerBlocksDismissalWhileSubmittingAndAllowsDismissAfterCompletion() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val scope = app.host.activeEvidenceAccountScope()
        val _ = app.host.incidentEvidenceLockerStore.clearAccount(scope)
        val _ = requireNotNull(
            app.host.incidentEvidenceLockerStore.createDossier(
                accountScope = scope,
                source = IncidentEvidenceSource.MANUAL,
                regionName = "Sandcastle Central",
                categoryId = AbuseReportCategory.HARASSMENT_VERBAL_ABUSE.id,
                summary = "In-flight submission guard test",
                details = "Scrim and close taps must not dismiss while submitting.",
            ),
        )
        val submissionGate = CompletableDeferred<AbuseReportResult>()
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                IncidentEvidenceLockerSheet(
                    host = app.host,
                    onDismiss = { dismissCount++ },
                    submitDossier = { submissionGate.await() },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("evidence_locker_submit_btn").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("evidence_locker_back_btn").assertIsNotEnabled()

        // Tapping the scrim while submitting must be vetoed by canDismiss = !isSubmitting.
        val _ = composeRule.onNodeWithTag("adaptive_centered_modal_scrim").performTouchInput {
            click(Offset(12f, 12f))
        }
        composeRule.waitForIdle()
        assertEquals("Scrim tap must not dismiss while submission is in flight", 0, dismissCount)
        val _ = composeRule.onNodeWithTag("incident_evidence_locker_sheet").assertIsDisplayed()

        // Complete the in-flight submission and confirm dismissal is re-enabled.
        val _ = submissionGate.complete(
            AbuseReportResult(
                transport = AbuseReportTransport.CAPABILITY_WITH_SCREENSHOT,
                screenshotUploaded = true,
                message = "Submitted",
            ),
        )
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = composeRule.onNodeWithTag("evidence_locker_back_btn").assertIsEnabled()
                true
            }.getOrDefault(false)
        }

        val _ = composeRule.onNodeWithTag("adaptive_centered_modal_scrim").performTouchInput {
            click(Offset(12f, 12f))
        }
        composeRule.waitForIdle()
        assertEquals("Scrim tap should dismiss once submission completes", 1, dismissCount)
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun evidenceLockerSupportsCompactHeightUnifiedScrollForPopulatedAndEmptyStates() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val scope = app.host.activeEvidenceAccountScope()
        val _ = app.host.incidentEvidenceLockerStore.clearAccount(scope)
        val _ = requireNotNull(
            app.host.incidentEvidenceLockerStore.createDossier(
                accountScope = scope,
                source = IncidentEvidenceSource.MANUAL,
                regionName = "Sandcastle Central",
                categoryId = AbuseReportCategory.HARASSMENT_VERBAL_ABUSE.id,
                summary = "Compact height check",
                details = "Must not crash under LocalCompactChromeUnifiedScroll.",
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                IncidentEvidenceLockerSheet(
                    host = app.host,
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("incident_evidence_locker_sheet").assertExists()
        val _ = composeRule.onNodeWithTag("evidence_locker_submit_btn").assertExists()

        // Clear all dossiers so empty state also renders under compact unified scroll.
        val _ = app.host.incidentEvidenceLockerStore.clearAccount(scope)
        composeRule.waitForIdle()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = composeRule.onNodeWithTag("evidence_locker_new_draft_btn").fetchSemanticsNode()
                true
            }.getOrDefault(false)
        }
        val _ = composeRule.onNodeWithTag("evidence_locker_new_draft_btn").assertExists()
    }

    @Test
    fun brutalistTopBarSuppressesNestedPanelBorderAndRendersSingleBottomDivider() {
        val dossier = sampleDossier()
        val activePack = mutableStateOf(LayoutPacks.BRUTALIST)

        composeRule.setContent {
            val pack = activePack.value
            key(pack.key) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = pack,
                ) {
                    Box(modifier = Modifier.size(width = 400.dp, height = 720.dp)) {
                        IncidentEvidenceLockerContent(
                            dossiers = listOf(dossier),
                            activeDossier = dossier,
                            thumbnailBytes = null,
                            isSubmitting = false,
                            errorMessage = null,
                            onSelectDossier = {},
                            onCreateNewDraft = {},
                            onDeleteDossier = {},
                            onSelectTarget = { _, _ -> },
                            onToggleChatClip = { _, _, _ -> },
                            onSelectCategory = { _, _ -> },
                            onUpdateSummary = { _, _ -> },
                            onUpdateDetails = { _, _ -> },
                            onSubmitDossier = {},
                            onClose = {},
                        )
                    }
                }
            }
        }

        fun directLayoutChildren(layoutInfo: LayoutInfo): List<LayoutInfo> {
            val childrenMethod = runCatching { layoutInfo.javaClass.getMethod("getChildren\$ui_release") }.getOrNull()
                ?: layoutInfo.javaClass.getMethod("getChildren")
            childrenMethod.isAccessible = true
            return (childrenMethod.invoke(layoutInfo) as List<*>).filterIsInstance<LayoutInfo>()
        }

        composeRule.waitForIdle()

        val sheetNode = composeRule.onNodeWithTag("incident_evidence_locker_sheet")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val sheetBorders = sheetNode.observedBorders()
        assertTrue(
            "IncidentEvidenceLockerContent delegates outer framing to ThemedBottomSheet and must not add a redundant Brutalist border, got $sheetBorders",
            sheetBorders.isEmpty(),
        )

        val backBtnNode = composeRule.onNodeWithTag("evidence_locker_back_btn")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .fetchSemanticsNode()
        val _ = composeRule.onNodeWithTag("evidence_locker_delete_btn")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        // Walk ancestors from evidence_locker_back_btn up to (but excluding) incident_evidence_locker_sheet.
        // The top bar PANEL ThemedSurface must have no 4-sided BorderModifierNodeElement in Brutalist mode.
        val ancestorsBetweenBackBtnAndSheet = mutableListOf<LayoutInfo>()
        var cursor: LayoutInfo? = backBtnNode.layoutInfo.parentInfo
        while (cursor != null && cursor !== sheetNode.layoutInfo) {
            ancestorsBetweenBackBtnAndSheet += cursor
            cursor = cursor.parentInfo
        }
        assertTrue(
            "Expected evidence_locker_back_btn to be nested inside incident_evidence_locker_sheet",
            cursor === sheetNode.layoutInfo,
        )
        val nestedPanelBorders = ancestorsBetweenBackBtnAndSheet.flatMap { it.observedBorders() }
        assertTrue(
            "IncidentEvidenceLockerTopBar must suppress nested 4-sided PANEL borders in Brutalist mode, found $nestedPanelBorders",
            nestedPanelBorders.isEmpty(),
        )

        // Top bar Column contains the borderless PANEL ThemedSurface plus a single full-width bottom divider.
        val topBarColumn = ancestorsBetweenBackBtnAndSheet.firstOrNull { ancestor ->
            val children = directLayoutChildren(ancestor)
            children.size == 2 &&
                children[1].width == ancestor.width &&
                children[1].width > 0 &&
                children[1].height in 1..4
        }
        assertTrue(
            "IncidentEvidenceLockerTopBar must render its ThemedSurface and a single full-width bottom divider",
            topBarColumn != null,
        )
        val topBarSurface = directLayoutChildren(requireNotNull(topBarColumn)).first()
        assertTrue(
            "IncidentEvidenceLockerTopBar ThemedSurface must not draw a 4-sided border in Brutalist mode",
            topBarSurface.observedBorders().isEmpty(),
        )
        val _ = composeRule.onNodeWithTag("evidence_locker_header_single_divider", useUnmergedTree = true)
            .assertExists()

        // Non-Brutalist packs keep rendering the sheet and 48dp top bar controls intact.
        listOf(LayoutPacks.COMPACT, LayoutPacks.DEFAULT).forEach { pack ->
            composeRule.runOnIdle { activePack.value = pack }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("incident_evidence_locker_sheet").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("evidence_locker_back_btn")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("evidence_locker_delete_btn")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }
    }

    private fun extractFontFamilies(node: SemanticsNode): List<FontFamily?> {
        val getTextLayoutResult = node.config.getOrElseNullable(SemanticsActions.GetTextLayoutResult) { null }
            ?.action ?: return emptyList()
        val results = mutableListOf<TextLayoutResult>()
        val _ = getTextLayoutResult(results)
        return results.map { it.layoutInput.style.fontFamily }
    }

    private fun sampleDossierWithGriefGuard(): IncidentEvidenceDossier {
        val base = sampleDossier()
        val offenderId = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val incidents = listOf(
            IncidentEvidenceGriefGuardEntry(
                incidentId = 201L,
                targetId = UUID.fromString("44444444-4444-4444-4444-444444444444"),
                offenderId = offenderId,
                offenderName = "Griefer Alpha",
                objectName = "Particle Flooder",
                reason = "PARTICLE_FLOOD",
                detailSummary = "4096 sprites/sec",
                timestampMs = 1_700_000_001_000L,
                regionName = "Sandcastle Central",
                position = Vec3(128f, 64f, 25f),
            ),
            IncidentEvidenceGriefGuardEntry(
                incidentId = 202L,
                targetId = UUID.fromString("55555555-5555-5555-5555-555555555555"),
                offenderId = offenderId,
                offenderName = "Griefer Alpha",
                objectName = "Audio Spammer",
                reason = "SOUND_SPAM",
                detailSummary = "18 loops/sec",
                timestampMs = 1_700_000_006_000L,
                regionName = "Sandcastle Central",
                position = Vec3(130f, 64f, 25f),
            ),
        )
        return base.copy(griefGuardIncidents = incidents)
    }

    @Test
    fun pressEvidenceLockerRendersSerifMastheadDoubleEditorialRulesAndFlushCardStacks() {
        val dossier = sampleDossierWithGriefGuard()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                IncidentEvidenceLockerContent(
                    dossiers = listOf(dossier),
                    activeDossier = dossier,
                    thumbnailBytes = null,
                    isSubmitting = false,
                    errorMessage = null,
                    onSelectDossier = {},
                    onCreateNewDraft = {},
                    onDeleteDossier = {},
                    onSelectTarget = { _, _ -> },
                    onToggleChatClip = { _, _, _ -> },
                    onSelectCategory = { _, _ -> },
                    onUpdateSummary = { _, _ -> },
                    onUpdateDetails = { _, _ -> },
                    onSubmitDossier = {},
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Press serif masthead font on header title.
        val titleNode = composeRule.onNodeWithTag("evidence_locker_header_title", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val fontFamilies = extractFontFamilies(titleNode)
        assertTrue(
            "Expected Evidence Locker header title under Press to use serif bodyFontFamily (${LayoutPacks.PRESS.bodyFontFamily}), got $fontFamilies",
            fontFamilies.contains(LayoutPacks.PRESS.bodyFontFamily),
        )

        // Header DOUBLE_EDITORIAL bottom rule.
        val _ = composeRule.onNodeWithTag("evidence_locker_header_double_editorial_divider", useUnmergedTree = true)
            .assertExists()

        // Header action buttons keep 48dp touch targets.
        val _ = composeRule.onNodeWithTag("evidence_locker_back_btn")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("evidence_locker_delete_btn")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        // All three section headers render ThemedSectionTitle with DOUBLE_EDITORIAL dividers under Press.
        val sectionDividers = composeRule.onAllNodesWithTag(
            "section_title_double_editorial_divider",
            useUnmergedTree = true,
        ).fetchSemanticsNodes()
        assertEquals(
            "Expected 3 section_title_double_editorial_divider nodes (targets, chat clips, Grief Guard)",
            3,
            sectionDividers.size,
        )

        // Adjacent chat clip cards stack flush at 0.dp under Press.
        val _ = composeRule.onNodeWithTag("evidence_locker_chat_clip_clip-2").performScrollTo()
        composeRule.waitForIdle()
        val clip1Bounds = composeRule.onNodeWithTag("evidence_locker_chat_clip_clip-1").getUnclippedBoundsInRoot()
        val clip2Bounds = composeRule.onNodeWithTag("evidence_locker_chat_clip_clip-2").getUnclippedBoundsInRoot()
        val clipGapDp = (clip2Bounds.top - clip1Bounds.bottom).value
        assertTrue(
            "Expected 0.dp gap between Press chat clip cards, got ${clipGapDp}dp",
            abs(clipGapDp) <= 0.5f,
        )

        // Adjacent Grief Guard cards stack flush at 0.dp under Press.
        val _ = composeRule.onNodeWithTag("evidence_locker_grief_guard_202").performScrollTo()
        composeRule.waitForIdle()
        val guard1Bounds = composeRule.onNodeWithTag("evidence_locker_grief_guard_201").getUnclippedBoundsInRoot()
        val guard2Bounds = composeRule.onNodeWithTag("evidence_locker_grief_guard_202").getUnclippedBoundsInRoot()
        val guardGapDp = (guard2Bounds.top - guard1Bounds.bottom).value
        assertTrue(
            "Expected 0.dp gap between Press Grief Guard cards, got ${guardGapDp}dp",
            abs(guardGapDp) <= 0.5f,
        )
    }

    @Test
    fun nonPressEvidenceLockerUsesNativeHeaderDividerAndCardStackSpacing() {
        val nonPressPack = LayoutPacks.ALL.first {
            it.navChrome == NavChrome.BOTTOM_DOCK && LookResolver.cardStackSpacingFor(it) > 0.dp
        }
        val expectedGapDp = LookResolver.cardStackSpacingFor(nonPressPack).value
        val dossier = sampleDossierWithGriefGuard()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = nonPressPack) {
                IncidentEvidenceLockerContent(
                    dossiers = listOf(dossier),
                    activeDossier = dossier,
                    thumbnailBytes = null,
                    isSubmitting = false,
                    errorMessage = null,
                    onSelectDossier = {},
                    onCreateNewDraft = {},
                    onDeleteDossier = {},
                    onSelectTarget = { _, _ -> },
                    onToggleChatClip = { _, _, _ -> },
                    onSelectCategory = { _, _ -> },
                    onUpdateSummary = { _, _ -> },
                    onUpdateDetails = { _, _ -> },
                    onSubmitDossier = {},
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("evidence_locker_header_double_editorial_divider", useUnmergedTree = true)
            .assertDoesNotExist()
        val sectionEditorialDividers = composeRule.onAllNodesWithTag(
            "section_title_double_editorial_divider",
            useUnmergedTree = true,
        ).fetchSemanticsNodes()
        assertEquals(0, sectionEditorialDividers.size)

        val _ = composeRule.onNodeWithTag("evidence_locker_chat_clip_clip-2").performScrollTo()
        composeRule.waitForIdle()
        val clip1Bounds = composeRule.onNodeWithTag("evidence_locker_chat_clip_clip-1").getUnclippedBoundsInRoot()
        val clip2Bounds = composeRule.onNodeWithTag("evidence_locker_chat_clip_clip-2").getUnclippedBoundsInRoot()
        val clipGapDp = (clip2Bounds.top - clip1Bounds.bottom).value
        assertTrue(
            "Expected ~${expectedGapDp}dp gap between non-Press chat clip cards, got ${clipGapDp}dp",
            abs(clipGapDp - expectedGapDp) <= 1.0f,
        )

        val _ = composeRule.onNodeWithTag("evidence_locker_grief_guard_202").performScrollTo()
        composeRule.waitForIdle()
        val guard1Bounds = composeRule.onNodeWithTag("evidence_locker_grief_guard_201").getUnclippedBoundsInRoot()
        val guard2Bounds = composeRule.onNodeWithTag("evidence_locker_grief_guard_202").getUnclippedBoundsInRoot()
        val guardGapDp = (guard2Bounds.top - guard1Bounds.bottom).value
        assertTrue(
            "Expected ~${expectedGapDp}dp gap between non-Press Grief Guard cards, got ${guardGapDp}dp",
            abs(guardGapDp - expectedGapDp) <= 1.0f,
        )
    }

    @Test
    fun pressEvidenceLockerDisablesBackAndDeleteControlsWhileSubmitting() {
        val dossier = sampleDossierWithGriefGuard()
        var closeClicks = 0
        var deleteClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                IncidentEvidenceLockerContent(
                    dossiers = listOf(dossier),
                    activeDossier = dossier,
                    thumbnailBytes = null,
                    isSubmitting = true,
                    errorMessage = null,
                    onSelectDossier = {},
                    onCreateNewDraft = {},
                    onDeleteDossier = { deleteClicks++ },
                    onSelectTarget = { _, _ -> },
                    onToggleChatClip = { _, _, _ -> },
                    onSelectCategory = { _, _ -> },
                    onUpdateSummary = { _, _ -> },
                    onUpdateDetails = { _, _ -> },
                    onSubmitDossier = {},
                    onClose = { closeClicks++ },
                )
            }
        }
        composeRule.waitForIdle()

        val backBtn = composeRule.onNodeWithTag("evidence_locker_back_btn").assertIsNotEnabled()
        val deleteBtn = composeRule.onNodeWithTag("evidence_locker_delete_btn").assertIsNotEnabled()
        val _ = backBtn.performClick()
        val _ = deleteBtn.performClick()
        composeRule.waitForIdle()
        assertEquals(0, closeClicks)
        assertEquals(0, deleteClicks)
    }

    private fun createTestJpegBytes(
        width: Int,
        height: Int,
        color: Int = AndroidColor.rgb(44, 122, 196),
    ): ByteArray {
        val bitmap = createBitmap(width, height)
        try {
            bitmap.eraseColor(color)
            val out = ByteArrayOutputStream()
            assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out))
            return out.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun evidenceLockerDecodesLegacy1280x720JpegAsBoundedRgb565Preview() {
        val legacyJpegBytes = createTestJpegBytes(width = 1280, height = 720)

        val decoded = decodeEvidenceThumbnailPreviewBitmap(legacyJpegBytes)
        assertNotNull("Expected legacy 1280x720 JPEG to decode via BoundedBitmapDecoder", decoded)
        try {
            assertEquals(Bitmap.Config.RGB_565, decoded!!.config)
            assertTrue(
                "Decoded width ${decoded.width} must be <= $EVIDENCE_THUMBNAIL_PREVIEW_MAX_EDGE_PX",
                decoded.width <= EVIDENCE_THUMBNAIL_PREVIEW_MAX_EDGE_PX,
            )
            assertTrue(
                "Decoded height ${decoded.height} must be <= $EVIDENCE_THUMBNAIL_PREVIEW_MAX_EDGE_PX",
                decoded.height <= EVIDENCE_THUMBNAIL_PREVIEW_MAX_EDGE_PX,
            )
            assertEquals(320, decoded.width)
            assertEquals(180, decoded.height)
        } finally {
            decoded?.recycle()
        }

        val dossier = sampleDossier().copy(screenshotThumbFileName = "dossier-1.thumb.jpg")
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                IncidentEvidenceLockerContent(
                    dossiers = listOf(dossier),
                    activeDossier = dossier,
                    thumbnailBytes = legacyJpegBytes,
                    isSubmitting = false,
                    errorMessage = null,
                    onSelectDossier = {},
                    onCreateNewDraft = {},
                    onDeleteDossier = {},
                    onSelectTarget = { _, _ -> },
                    onToggleChatClip = { _, _, _ -> },
                    onSelectCategory = { _, _ -> },
                    onUpdateSummary = { _, _ -> },
                    onUpdateDetails = { _, _ -> },
                    onSubmitDossier = {},
                    onClose = {},
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("evidence_locker_preview_image")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("evidence_locker_preview_image").assertIsDisplayed()
    }

    @Test
    fun memoryTrimModerateAndAggressiveEvictPreviewWithoutLosingDraftAndReloadOnSwitchOrReopen() {
        val root = tempFolder.newFolder("evidence_compose_trim")
        val accountScope = "secondlife_trim_user"
        val store = IncidentEvidenceLockerStore(
            rootDir = root,
            clockMs = { 1_700_000_000_000L },
            ioDispatcher = Dispatchers.Unconfined,
        )
        val thumbA = createTestJpegBytes(width = 320, height = 180, color = AndroidColor.rgb(30, 120, 200))
        val thumbB = createTestJpegBytes(width = 320, height = 180, color = AndroidColor.rgb(200, 90, 40))
        val dossierA = requireNotNull(
            store.createDossier(
                accountScope = accountScope,
                source = IncidentEvidenceSource.PANIC_SHIELD,
                regionName = "Region Alpha",
                summary = "Alpha initial",
                details = "Alpha details",
                j2kBytes = byteArrayOf(0x00, 0x00, 0x00, 0x0C),
                thumbnailJpegBytes = thumbA,
            ),
        )
        val dossierB = requireNotNull(
            store.createDossier(
                accountScope = accountScope,
                source = IncidentEvidenceSource.PANIC_SHIELD,
                regionName = "Region Beta",
                summary = "Beta initial",
                details = "Beta details",
                j2kBytes = byteArrayOf(0x00, 0x00, 0x00, 0x0C),
                thumbnailJpegBytes = thumbB,
            ),
        )

        // Start with a non-default AGGRESSIVE initial state to verify `.drop(1)` ignores stale trim state.
        val trimEvents = MutableStateFlow(
            ViewerHost.MemoryTrimEvent(sequence = 5L, tier = MemoryTrimTier.AGGRESSIVE),
        )
        var sheetOpen by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (sheetOpen) {
                    IncidentEvidenceLockerSheetBody(
                        store = store,
                        accountScope = accountScope,
                        initialSelectedId = dossierA.id,
                        isSubmitting = false,
                        errorMessage = null,
                        onClearError = {},
                        onCreateNewDraft = { null },
                        onSubmitDossier = {},
                        onClose = {},
                        memoryTrimEvents = trimEvents,
                        draftPersistDebounceMs = 5_000L,
                    )
                }
            }
        }

        // Preview loads normally on open despite stale initial trim event.
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("evidence_locker_preview_image")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }

        // Edit unsaved draft summary and details before memory trim arrives.
        val summaryField = composeRule.onNodeWithTag("evidence_locker_summary_field").performScrollTo()
        summaryField.performTextClearance()
        summaryField.performTextInput("Unsaved summary survives trim")
        val detailsField = composeRule.onNodeWithTag("evidence_locker_details_field").performScrollTo()
        detailsField.performTextClearance()
        detailsField.performTextInput("Unsaved details survive trim")
        composeRule.waitForIdle()

        // Emit MODERATE trim event -> preview clears to camera placeholder while unsaved draft stays intact.
        trimEvents.value = ViewerHost.MemoryTrimEvent(sequence = 6L, tier = MemoryTrimTier.MODERATE)
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("evidence_locker_preview_placeholder")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        composeRule.onNodeWithTag("evidence_locker_preview_image").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("evidence_locker_summary_field")
            .performScrollTo()
            .assertTextContains("Unsaved summary survives trim")
        val _ = composeRule.onNodeWithTag("evidence_locker_details_field")
            .performScrollTo()
            .assertTextContains("Unsaved details survive trim")

        // Switching dossiers reloads the newly selected dossier's thumbnail.
        val _ = composeRule.onNodeWithTag("evidence_locker_dossier_tab_${dossierB.id}")
            .performScrollTo()
            .performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("evidence_locker_preview_image")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }

        // Emit AGGRESSIVE trim event -> preview clears again to camera placeholder.
        trimEvents.value = ViewerHost.MemoryTrimEvent(sequence = 7L, tier = MemoryTrimTier.AGGRESSIVE)
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("evidence_locker_preview_placeholder")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        composeRule.onNodeWithTag("evidence_locker_preview_image").assertDoesNotExist()

        // Closing and reopening the sheet reloads the thumbnail cleanly.
        sheetOpen = false
        composeRule.waitForIdle()
        sheetOpen = true
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("evidence_locker_preview_image")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
    }
}
