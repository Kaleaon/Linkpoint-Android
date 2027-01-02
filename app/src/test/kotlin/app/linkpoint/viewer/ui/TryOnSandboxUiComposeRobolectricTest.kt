package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.TryOnAttachmentDiffEntry
import app.linkpoint.core.TryOnAttachmentDiffKind
import app.linkpoint.core.TryOnAttachmentRecord
import app.linkpoint.core.TryOnComplexitySummary
import app.linkpoint.core.TryOnOutfitDiff
import app.linkpoint.core.TryOnOutfitSnapshot
import app.linkpoint.core.TryOnWearableDiffEntry
import app.linkpoint.core.TryOnWearableDiffKind
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.TryOnPostSessionHandoff
import app.linkpoint.viewer.TryOnSandboxController
import app.linkpoint.viewer.TryOnSessionState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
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
import org.robolectric.annotation.Config
import java.util.Locale
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class TryOnSandboxUiComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleState(
        baselineArc: Int? = 42_100,
        currentArc: Int? = 56_300,
        deltaArc: Int? = 14_200,
        percentDelta: Int? = 34,
        lastNotice: UiText? = null,
        attachmentDiffs: List<TryOnAttachmentDiffEntry> = listOf(
            TryOnAttachmentDiffEntry(
                pointId = 2,
                pointLabel = "Skull",
                kind = TryOnAttachmentDiffKind.DISPLACED,
                addedItemId = UUID.fromString("20000000-0000-4000-8000-000000000002"),
                addedName = "Demo Hair",
                displacedItemId = UUID.fromString("20000000-0000-4000-8000-000000000001"),
                displacedName = "Default Hair",
                arcDelta = 6_200,
            ),
        ),
    ): TryOnSessionState {
        val snapshot = TryOnOutfitSnapshot(
            capturedAtMs = 1_000L,
            baseOutfitFolderId = null,
            cofTargetIds = emptySet(),
            wearableOrderDescriptions = emptyMap(),
            wearablesBySlot = emptyMap(),
            attachmentsByItemId = emptyMap(),
            totalArcScore = baselineArc,
        )
        val diff = TryOnOutfitDiff(
            attachmentDiffs = attachmentDiffs,
            wearableDiffs = listOf(
                TryOnWearableDiffEntry(
                    slot = WearableType.ALPHA,
                    kind = TryOnWearableDiffKind.ADDED,
                    itemId = UUID.fromString("30000000-0000-4000-8000-000000000002"),
                    itemName = "Demo Torso Alpha",
                    currentLayerIndex = 1,
                ),
            ),
            complexity = TryOnComplexitySummary(
                baselineArc = baselineArc,
                currentArc = currentArc,
                deltaArc = deltaArc,
                percentDelta = percentDelta,
            ),
        )
        return TryOnSessionState(
            activeDemoName = "Cyber Jacket Demo",
            triedFolderIds = listOf(UUID.fromString("40000000-0000-4000-8000-000000000001")),
            baseline = snapshot,
            diff = diff,
            lastNotice = lastNotice,
            lastNoticeIsError = lastNotice != null,
        )
    }

    @Test
    fun floatingBarDisplaysDemoTitleMetricsAndInvokesActions() {
        var expanded = false
        var reverted = false
        var kept = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                TryOnFloatingBar(
                    state = sampleState(
                        lastNotice = UiText.StringResource(
                            R.string.try_on_notice_rlva_blocked_revert,
                            UiText.StringResource(R.string.enum_attachment_point_skull),
                        ),
                    ),
                    onExpandDiff = { expanded = true },
                    onRevert = { reverted = true },
                    onKeep = { kept = true },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("try_on_floating_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Try-On: Cyber Jacket Demo").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("try_on_bar_notice").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("RLVa blocked revert for: Skull").assertIsDisplayed()

        val _ = composeRule.onNodeWithText("Try-On: Cyber Jacket Demo").performClick()
        val _ = composeRule.onNodeWithTag("try_on_bar_revert_button").performClick()
        val _ = composeRule.onNodeWithTag("try_on_bar_keep_button").performClick()

        assertTrue(expanded)
        assertTrue(reverted)
        assertTrue(kept)
    }

    @Test
    fun diffBottomSheetRendersSectionsAndTriggersItemToggle() {
        val state = sampleState()
        var toggledAttachment: TryOnAttachmentDiffEntry? = null
        var toggledWearable: TryOnWearableDiffEntry? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                TryOnDiffBottomSheet(
                    state = state,
                    onDismiss = {},
                    onRevert = {},
                    onKeep = {},
                    onToggleAttachment = { toggledAttachment = it },
                    onToggleWearable = { toggledWearable = it },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("try_on_diff_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Try-On Diff").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Displaced Attachments").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Wearable & Alpha Layers").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Complexity Impact").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("try_on_diff_complexity_section").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("try_on_diff_attachment_toggle_2").performClick()
        assertEquals(2, toggledAttachment?.pointId)

        val alphaEntry = state.diff.wearableDiffs.single()
        val _ = composeRule.onNodeWithTag("try_on_diff_wearable_toggle_${alphaEntry.slot.code}").performClick()
        assertEquals(alphaEntry.itemId, toggledWearable?.itemId)
    }

    @Test
    @Config(qualifiers = "+de")
    fun diffBottomSheetRendersLocalizedNoticesAttachmentLabelsAndFallbacksInGerman() {
        val germanContext = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        val notice = UiText.StringResource(
            R.string.try_on_notice_rlva_blocked_revert,
            UiText.StringResource(
                R.string.try_on_notice_slot_list_pair,
                UiText.StringResource(R.string.enum_attachment_point_skull),
                UiText.StringResource(R.string.enum_attachment_point_right_hand),
            ),
        )
        val state = sampleState(
            lastNotice = notice,
            attachmentDiffs = listOf(
                TryOnAttachmentDiffEntry(
                    pointId = 6,
                    pointLabel = "Right Hand",
                    kind = TryOnAttachmentDiffKind.ADDED,
                    addedItemId = UUID.fromString("20000000-0000-4000-8000-000000000006"),
                    addedName = "Demo Sword",
                    arcDelta = 2_400,
                ),
                TryOnAttachmentDiffEntry(
                    pointId = 99,
                    pointLabel = "Point #99",
                    kind = TryOnAttachmentDiffKind.ADDED,
                    addedItemId = UUID.fromString("20000000-0000-4000-8000-000000000099"),
                    addedName = null,
                    arcDelta = 1_100,
                ),
                TryOnAttachmentDiffEntry(
                    pointId = 0,
                    pointLabel = "Attachment",
                    kind = TryOnAttachmentDiffKind.ADDED,
                    addedItemId = UUID.fromString("20000000-0000-4000-8000-000000000000"),
                    addedName = null,
                    arcDelta = 500,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                TryOnDiffBottomSheet(
                    state = state,
                    onDismiss = {},
                    onRevert = {},
                    onKeep = {},
                    onToggleAttachment = {},
                    onToggleWearable = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule
            .onNodeWithText("RLVa blockierte das Rückgängigmachen für: Schädel, Rechte Hand")
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Rechte Hand").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Punkt #99").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Anhang").performScrollTo().assertIsDisplayed()
        val _ = composeRule
            .onNodeWithContentDescription(germanContext.getString(R.string.try_on_action_remove_item_cd, "Punkt #99"))
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule
            .onNodeWithContentDescription(germanContext.getString(R.string.try_on_action_remove_item_cd, "Anhang"))
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun arcNumbersReformatWhenRuntimeLocaleSwitchesFromEnUsToDeDe() {
        val baseContext = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val enLocale = Locale.forLanguageTag("en-US")
        val deLocale = Locale.forLanguageTag("de-DE")
        val enConfig = Configuration(baseContext.resources.configuration).apply { setLocale(enLocale) }
        val deConfig = Configuration(baseContext.resources.configuration).apply { setLocale(deLocale) }
        val enContext = baseContext.createConfigurationContext(enConfig)
        val deContext = baseContext.createConfigurationContext(deConfig)

        var useGerman by mutableStateOf(false)
        val state = sampleState(
            baselineArc = 42_100,
            currentArc = 56_300,
            deltaArc = 14_200,
            percentDelta = 34,
        )

        composeRule.setContent {
            val activeConfig = if (useGerman) deConfig else enConfig
            val activeContext = if (useGerman) deContext else enContext
            CompositionLocalProvider(
                LocalConfiguration provides activeConfig,
                LocalContext provides activeContext,
            ) {
                LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                    TryOnFloatingBar(
                        state = state,
                        onExpandDiff = {},
                        onRevert = {},
                        onKeep = {},
                    )
                    TryOnDiffBottomSheet(
                        state = state,
                        onDismiss = {},
                        onRevert = {},
                        onKeep = {},
                        onToggleAttachment = {},
                        onToggleWearable = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("2 slots changed · +14,200 ARC").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Baseline 42,100 → Current 56,300 ARC").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("+6,200 ARC").assertIsDisplayed()

        composeRule.runOnIdle {
            useGerman = true
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("+14.200 ARC", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("42.100", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("56.300", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("+6.200 ARC").assertIsDisplayed()
    }

    private fun createHost(prefsName: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("${prefsName}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp, DeviceTierDefaults.STANDARD))
    }

    @Suppress("UNCHECKED_CAST")
    private fun applyRlvaCommand(host: ViewerHost, command: String) {
        val controllerId = UUID.fromString("dddd0000-0000-4000-8000-000000000010")
        val _ = host.session.rlva.processCommand(controllerId, "Collar", command)
        val field = ViewerSession::class.java.getDeclaredField("_rlvaRestrictions").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<List<RlvaRestriction>>
        flow.value = host.session.rlva.activeRestrictions()
    }

    @Suppress("UNCHECKED_CAST")
    private fun setTryOnSession(host: ViewerHost, state: TryOnSessionState?) {
        val controllerField = ViewerHost::class.java.getDeclaredField("tryOnSandboxController").apply {
            isAccessible = true
        }
        val controller = controllerField.get(host) as TryOnSandboxController
        val sessionField = TryOnSandboxController::class.java.getDeclaredField("_session").apply {
            isAccessible = true
        }
        val flow = sessionField.get(controller) as MutableStateFlow<TryOnSessionState?>
        flow.value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun setTryOnHandoff(host: ViewerHost, handoff: TryOnPostSessionHandoff?) {
        val controllerField = ViewerHost::class.java.getDeclaredField("tryOnSandboxController").apply {
            isAccessible = true
        }
        val controller = controllerField.get(host) as TryOnSandboxController
        val handoffField = TryOnSandboxController::class.java.getDeclaredField("_handoff").apply {
            isAccessible = true
        }
        val flow = handoffField.get(controller) as MutableStateFlow<TryOnPostSessionHandoff?>
        flow.value = handoff
    }

    @Suppress("UNCHECKED_CAST")
    private fun setInventory(host: ViewerHost, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<InventoryState>
        flow.value = state
    }

    @Test
    fun tryOnSandboxBannerHostHidesBarAndDismissesDiffSheetUnderShowInvWithoutLosingSession() {
        val host = createHost("try_on_rlva_sheet")
        try {
            host.setRlvaEnabled(true)
            setTryOnSession(host, sampleState())

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                    TryOnSandboxBannerHost(host = host)
                }
            }
            composeRule.waitForIdle()

            // Floating bar renders and opens the diff sheet when unlocked.
            val _ = composeRule.onNodeWithTag("try_on_floating_bar").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("try_on_bar_title", useUnmergedTree = true).performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("try_on_diff_sheet", useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
            val _ = composeRule.onNodeWithTag("try_on_diff_sheet").assertIsDisplayed()

            // Activating @showinv=n hides both the bar and open diff sheet without clearing tryOnSession.
            applyRlvaCommand(host, "@showinv=n")
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("try_on_floating_bar").assertDoesNotExist()
            composeRule.onNodeWithTag("try_on_diff_sheet").assertDoesNotExist()
            assertNotNull("tryOnSession must be preserved while @showinv=n is active", host.tryOnSession.value)

            // Clearing @showinv=y restores the floating bar while keeping the diff sheet dismissed.
            applyRlvaCommand(host, "@showinv=y")
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("try_on_floating_bar").assertIsDisplayed()
            composeRule.onNodeWithTag("try_on_diff_sheet").assertDoesNotExist()
        } finally {
            host.close()
        }
    }

    @Test
    fun tryOnSandboxBannerHostHidesKeepAndFileFolderPickerUnderShowInv() {
        val host = createHost("try_on_rlva_picker")
        try {
            host.setRlvaEnabled(true)
            val rootId = UUID.fromString("50000000-0000-4000-8000-000000000001")
            val clothingId = UUID.fromString("50000000-0000-4000-8000-000000000002")
            val demoFolderId = UUID.fromString("50000000-0000-4000-8000-000000000003")
            setInventory(
                host,
                InventoryState(
                    rootId = rootId,
                    folders = mapOf(
                        rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                        clothingId to InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
                        demoFolderId to InventoryFolder(demoFolderId, rootId, "Demo Folder", -1, 1),
                    ),
                    items = emptyMap(),
                    loaded = setOf(rootId),
                ),
            )
            setTryOnHandoff(
                host,
                TryOnPostSessionHandoff.KeepAndFile(
                    demoName = "Cyber Jacket Demo",
                    folderIds = listOf(demoFolderId),
                ),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                    TryOnSandboxBannerHost(host = host)
                }
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("try_on_keep_file_folder_picker").assertIsDisplayed()

            // Activating @showinv=n immediately hides the folder picker without losing handoff state.
            applyRlvaCommand(host, "@showinv=n")
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("try_on_keep_file_folder_picker").assertDoesNotExist()
            assertNotNull("tryOnHandoff must be preserved while @showinv=n is active", host.tryOnHandoff.value)

            // Clearing @showinv=y restores the folder picker.
            applyRlvaCommand(host, "@showinv=y")
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("try_on_keep_file_folder_picker").assertIsDisplayed()
        } finally {
            host.close()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun setConnectionState(host: ViewerHost, state: ConnectionState) {
        val field = ViewerSession::class.java.getDeclaredField("_state").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<ConnectionState>
        flow.value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun setOutfitMutationBusy(host: ViewerHost, busy: Boolean) {
        val field = ViewerSession::class.java.getDeclaredField("_isOutfitMutationBusy").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<Boolean>
        flow.value = busy
    }

    @Suppress("UNCHECKED_CAST")
    private fun setActiveOutfitOperationFolderId(host: ViewerHost, folderId: UUID?) {
        val field = ViewerSession::class.java.getDeclaredField("_activeOutfitOperationFolderId").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<UUID?>
        flow.value = folderId
    }

    @Test
    fun diffBottomSheetUsesNeutralPoliteNoticeWhenNotErrorAndAssertiveWhenError() {
        var isError by mutableStateOf(false)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                TryOnDiffBottomSheet(
                    state = sampleState(
                        lastNotice = UiText.DynamicString("Demo items synced"),
                    ).copy(lastNoticeIsError = isError),
                    onDismiss = {},
                    onRevert = {},
                    onKeep = {},
                    onToggleAttachment = {},
                    onToggleWearable = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("try_on_diff_notice_banner")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))

        composeRule.runOnIdle {
            isError = true
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("try_on_diff_notice_banner")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
    }

    @Test
    fun diffRowTogglesDisableWhenRevertingDisconnectedOrOutfitMutationBusy() {
        val host = createHost("try_on_diff_toggle_guards")
        try {
            val baselineHairId = UUID.fromString("20000000-0000-4000-8000-000000000001")
            val baselineAlphaId = UUID.fromString("30000000-0000-4000-8000-000000000001")
            val initialSample = sampleState()
            val baseState = initialSample.copy(
                baseline = initialSample.baseline.copy(
                    attachmentsByItemId = mapOf(
                        baselineHairId to TryOnAttachmentRecord(
                            itemId = baselineHairId,
                            name = "Default Hair",
                            pointId = 2,
                            pointLabel = "Skull",
                        ),
                    ),
                    wearablesBySlot = mapOf(
                        WearableType.ALPHA to listOf(
                            WornWearable(
                                wearableType = WearableType.ALPHA,
                                itemId = baselineAlphaId,
                                name = "Default Alpha",
                            ),
                        ),
                    ),
                ),
            )
            setConnectionState(host, ConnectionState.CONNECTED)
            setTryOnSession(host, baseState)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                    TryOnSandboxBannerHost(host = host)
                }
            }
            composeRule.waitForIdle()

            // Expand diff sheet
            val _ = composeRule.onNodeWithTag("try_on_bar_title", useUnmergedTree = true).performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("try_on_diff_sheet", useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }

            val attachmentTag = "try_on_diff_attachment_toggle_2"
            val wearableTag = "try_on_diff_wearable_toggle_${WearableType.ALPHA.code}"

            // Enabled when connected, idle, and not reverting
            val _ = composeRule.onNodeWithTag(attachmentTag).assertIsEnabled()
            val _ = composeRule.onNodeWithTag(wearableTag).assertIsEnabled()

            // Disabled while reverting
            val currentSession = host.tryOnSession.value ?: baseState
            setTryOnSession(host, currentSession.copy(isReverting = true))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(attachmentTag).assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag(wearableTag).assertIsNotEnabled()

            // Re-enabled once revert finishes
            setTryOnSession(host, currentSession.copy(isReverting = false))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(attachmentTag).assertIsEnabled()
            val _ = composeRule.onNodeWithTag(wearableTag).assertIsEnabled()

            // Disabled while disconnected
            setConnectionState(host, ConnectionState.DISCONNECTED)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(attachmentTag).assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag(wearableTag).assertIsNotEnabled()

            // Re-connected, then disabled while isOutfitMutationBusy is true
            setConnectionState(host, ConnectionState.CONNECTED)
            setOutfitMutationBusy(host, true)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(attachmentTag).assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag(wearableTag).assertIsNotEnabled()

            // Disabled while activeOutfitOperationFolderId is non-null
            setOutfitMutationBusy(host, false)
            setActiveOutfitOperationFolderId(host, UUID.fromString("80000000-0000-4000-8000-000000000001"))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(attachmentTag).assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag(wearableTag).assertIsNotEnabled()

            // Re-enabled once all guards clear
            setActiveOutfitOperationFolderId(host, null)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(attachmentTag).assertIsEnabled()
            val _ = composeRule.onNodeWithTag(wearableTag).assertIsEnabled()
        } finally {
            host.close()
        }
    }

    @Test
    fun inventoryActionSheetDisablesFolderTryOnWithNoticeWhenCrowdDietIsActive() {
        val host = createHost("try_on_sheet_folder_crowd_diet")
        try {
            setConnectionState(host, ConnectionState.CONNECTED)
            val rootId = UUID.fromString("60000000-0000-4000-8000-000000000001")
            val demoFolderId = UUID.fromString("60000000-0000-4000-8000-000000000002")
            val jacketItemId = UUID.fromString("60000000-0000-4000-8000-000000000003")
            val demoFolder = InventoryFolder(demoFolderId, rootId, "Cyber Jacket Demo", -1, 1)
            val inv = InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    demoFolderId to demoFolder,
                ),
                items = mapOf(
                    demoFolderId to listOf(
                        InventoryItem(
                            id = jacketItemId,
                            parentId = demoFolderId,
                            name = "Cyber Jacket",
                            description = "",
                            assetId = UUID.fromString("60000000-0000-4000-8000-000000000004"),
                            assetType = InventoryActionLogic.ASSET_CLOTHING,
                            invType = 18,
                        ),
                    ),
                ),
                loaded = setOf(rootId, demoFolderId),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                    InventoryActionBottomSheet(
                        target = InventoryTarget.Folder(demoFolder),
                        inv = inv,
                        host = host,
                        isCrowdDietActive = true,
                        onDismiss = {},
                        onPrimaryLandmarkTeleport = {},
                        onPrimaryReadNotecard = {},
                        onPreviewTexture = {},
                        onEditNotecard = {},
                        onNewNotecard = {},
                        onWearFolderOutfit = { _, _ -> },
                        onOpenAttachmentPicker = {},
                        onOutfitNotice = {},
                        onOutfitError = {},
                        onUnpackBox = {},
                        onRezItem = {},
                        onAddAnimationToAo = {},
                        onCreateSubfolder = {},
                        onRename = {},
                        onMove = {},
                        onCopy = {},
                        onShare = {},
                        onProperties = {},
                        onCreateLink = {},
                        onRestoreFromTrash = {},
                        onMoveToTrash = {},
                        onDeletePermanentlyRequest = {},
                        onEmptyTrashRequest = {},
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("inventory_sheet_wear_folder").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("inventory_sheet_add_folder").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("inventory_sheet_try_on_folder")
                .assertIsDisplayed()
                .assertIsNotEnabled()
            val _ = composeRule.onNodeWithText("Restore your Crowd Diet outfit before starting Try-On.")
                .assertIsDisplayed()
        } finally {
            host.close()
        }
    }

    @Test
    fun inventoryActionSheetDisablesUnpackAndTryOnWithNoticeWhenCrowdDietIsActive() {
        val host = createHost("try_on_sheet_box_crowd_diet")
        try {
            setConnectionState(host, ConnectionState.CONNECTED)
            val rootId = UUID.fromString("70000000-0000-4000-8000-000000000001")
            val boxItemId = UUID.fromString("70000000-0000-4000-8000-000000000002")
            val boxItem = InventoryItem(
                id = boxItemId,
                parentId = rootId,
                name = "Cyber Jacket Box",
                description = "",
                assetId = UUID.fromString("70000000-0000-4000-8000-000000000003"),
                assetType = InventoryActionLogic.ASSET_OBJECT,
                invType = 6,
            )
            val inv = InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                ),
                items = mapOf(rootId to listOf(boxItem)),
                loaded = setOf(rootId),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                    InventoryActionBottomSheet(
                        target = InventoryTarget.Item(boxItem),
                        inv = inv,
                        host = host,
                        isCrowdDietActive = true,
                        onDismiss = {},
                        onPrimaryLandmarkTeleport = {},
                        onPrimaryReadNotecard = {},
                        onPreviewTexture = {},
                        onEditNotecard = {},
                        onNewNotecard = {},
                        onWearFolderOutfit = { _, _ -> },
                        onOpenAttachmentPicker = {},
                        onOutfitNotice = {},
                        onOutfitError = {},
                        onUnpackBox = {},
                        onRezItem = {},
                        onAddAnimationToAo = {},
                        onCreateSubfolder = {},
                        onRename = {},
                        onMove = {},
                        onCopy = {},
                        onShare = {},
                        onProperties = {},
                        onCreateLink = {},
                        onRestoreFromTrash = {},
                        onMoveToTrash = {},
                        onDeletePermanentlyRequest = {},
                        onEmptyTrashRequest = {},
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("inventory_sheet_unpack_box")
                .performScrollTo()
                .assertIsEnabled()
            val _ = composeRule.onNodeWithTag("inventory_sheet_unpack_and_try_on_box")
                .performScrollTo()
                .assertIsDisplayed()
                .assertIsNotEnabled()
            val _ = composeRule.onNodeWithText("Restore your Crowd Diet outfit before starting Try-On.")
                .assertIsDisplayed()
        } finally {
            host.close()
        }
    }
}
