package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.chatTypingSoundOn
import app.linkpoint.viewer.data.damageAlertSoundOn
import app.linkpoint.viewer.data.uiSoundMutedEventNames
import app.linkpoint.viewer.setLindenSalesMinThreshold
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
class SoundUiSoundsTabRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun uiSoundsTabControlsMoneyThresholdFilterValidationMuteAndReset() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setAudio {
            it.copy(
                uiSoundsOn = true,
                mutedUiSoundEffects = emptySet(),
                customUiSoundUuids = emptyMap(),
                moneyChangeSoundThreshold = 10,
            )
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SoundScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        // Switch from Mixer to UI Sounds tab
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SOUND, "ui_sounds")
        composeRule.waitForIdle()

        val list = composeRule.onNodeWithTag("sound_ui_sounds_list")

        // Verify L$ payment sound threshold card and stepper
        val _ = list.performScrollToNode(hasTestTag("sound_ui_money_threshold_card"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sound_ui_money_threshold_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("sound_ui_money_threshold_value").assertTextContains("10", substring = true)

        val _ = composeRule.onNodeWithTag("sound_ui_money_threshold_increase").performClick()
        composeRule.waitForIdle()
        assertEquals(11, app.host.audioSettings.value.moneyChangeSoundThreshold)

        val _ = composeRule.onNodeWithTag("sound_ui_money_threshold_decrease").performClick()
        composeRule.waitForIdle()
        assertEquals(10, app.host.audioSettings.value.moneyChangeSoundThreshold)

        // Filter to Money received (which is expanded by default)
        val _ = list.performScrollToNode(hasTestTag("sound_ui_sounds_search"))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sound_ui_sounds_search").performTextInput("Money received")
        composeRule.waitForIdle()

        val _ = list.performScrollToNode(hasTestTag("sound_ui_event_card_money_increase"))
        composeRule.waitForIdle()

        // Pick from Inventory is shown immediately while manual UUID is hidden behind disclosure.
        val _ = composeRule.onNodeWithTag("sound_ui_event_pick_money_increase").assertIsDisplayed()
        composeRule.onNodeWithTag("sound_ui_event_uuid_money_increase").assertDoesNotExist()

        // Expand manual UUID disclosure to test validation and persistence.
        val _ = composeRule.onNodeWithTag("sound_ui_event_manual_uuid_toggle_money_increase").performClick()
        composeRule.waitForIdle()

        // Malformed UUID must NOT be persisted
        val uuidField = composeRule.onNodeWithTag("sound_ui_event_uuid_money_increase")
        uuidField.performTextInput("not-a-valid-uuid")
        composeRule.waitForIdle()
        assertNull(app.host.audioSettings.value.customSoundUuidFor(UiSoundEffect.MONEY_INCREASE))

        // Null sentinel UUID must NOT be persisted
        uuidField.performTextClearance()
        uuidField.performTextInput("00000000-0000-0000-0000-000000000000")
        composeRule.waitForIdle()
        assertNull(app.host.audioSettings.value.customSoundUuidFor(UiSoundEffect.MONEY_INCREASE))

        // Valid UUID IS persisted
        val validUuid = UUID.fromString("12345678-1234-4123-8123-123456789abc")
        uuidField.performTextClearance()
        uuidField.performTextInput(validUuid.toString())
        composeRule.waitForIdle()
        assertEquals(validUuid, app.host.audioSettings.value.customSoundUuidFor(UiSoundEffect.MONEY_INCREASE))

        // Toggle per-event mute switch
        val _ = composeRule.onNodeWithTag("sound_ui_event_switch_money_increase").performClick()
        composeRule.waitForIdle()
        assertTrue(UiSoundEffect.MONEY_INCREASE in app.host.audioSettings.value.mutedUiSoundEffects)
        assertFalse(UiSoundEffect.MONEY_DECREASE in app.host.audioSettings.value.mutedUiSoundEffects)

        // Reset clears custom UUID and unmutes
        val _ = composeRule.onNodeWithTag("sound_ui_event_reset_money_increase").performClick()
        composeRule.waitForIdle()
        assertNull(app.host.audioSettings.value.customSoundUuidFor(UiSoundEffect.MONEY_INCREASE))
        assertFalse(UiSoundEffect.MONEY_INCREASE in app.host.audioSettings.value.mutedUiSoundEffects)
    }

    @Test
    fun keywordAlertRemainsActiveWhenWorldEventsAreOffWhileTeleportLocksParentMuted() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setNotificationTone(BackgroundNotificationChannel.KEYWORD_ALERTS, null)
        app.host.setAudio {
            it.copy(
                uiSoundsOn = true,
                worldEventSoundsOn = false,
                mutedUiSoundEffects = emptySet(),
                customUiSoundUuids = emptyMap(),
            )
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SoundScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SOUND, "ui_sounds")
        composeRule.waitForIdle()

        val list = composeRule.onNodeWithTag("sound_ui_sounds_list")

        // KEYWORD_ALERT stays active even though World Events category is off
        val _ = list.performScrollToNode(hasTestTag("sound_ui_event_card_keyword_alert"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sound_ui_event_source_keyword_alert", useUnmergedTree = true)
            .assertTextEquals(app.getString(R.string.sound_ui_source_default_chime))
        val _ = composeRule.onNodeWithTag("sound_ui_event_switch_keyword_alert").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("sound_ui_event_preview_keyword_alert").assertIsEnabled()

        // Toggling KEYWORD_ALERT switch mutes it
        val _ = composeRule.onNodeWithTag("sound_ui_event_switch_keyword_alert").performClick()
        composeRule.waitForIdle()
        assertTrue(UiSoundEffect.KEYWORD_ALERT in app.host.audioSettings.value.mutedUiSoundEffects)
        val _ = composeRule.onNodeWithTag("sound_ui_event_preview_keyword_alert").assertIsNotEnabled()

        // TELEPORT in the same World Events category is parent-muted and locked
        val _ = list.performScrollToNode(hasTestTag("sound_ui_event_card_teleport"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sound_ui_event_source_teleport", useUnmergedTree = true)
            .assertTextEquals(app.getString(R.string.sound_ui_source_parent_muted))
        val _ = composeRule.onNodeWithTag("sound_ui_event_switch_teleport").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("sound_ui_event_preview_teleport").assertIsNotEnabled()
    }

    @Test
    fun silentChannelToneDisablesPreviewUntilValidCustomUuidOverridesIt() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val customUuid = UUID.fromString("12345678-1234-4123-8123-123456789abc")
        app.host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, Prefs.NOTIFICATION_TONE_SILENT)
        app.host.setAudio {
            it.copy(
                uiSoundsOn = true,
                imAndGroupSoundsOn = true,
                mutedUiSoundEffects = emptySet(),
                customUiSoundUuids = emptyMap(),
            )
        }

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    SoundScreen(host = app.host)
                }
            }
            composeRule.waitForIdle()

            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SOUND, "ui_sounds")
            composeRule.waitForIdle()

            val list = composeRule.onNodeWithTag("sound_ui_sounds_list")
            val _ = list.performScrollToNode(hasTestTag("sound_ui_event_card_im_received"))
            composeRule.waitForIdle()

            // Expand IM_RECEIVED card to verify both header and expanded preview buttons
            val _ = composeRule.onNodeWithTag("sound_ui_event_header_im_received").performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("sound_ui_event_source_im_received", useUnmergedTree = true)
                .assertTextEquals(app.getString(R.string.sound_ui_source_silent_notification_tone))
            val _ = composeRule.onNodeWithTag("sound_ui_event_switch_im_received").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("sound_ui_event_preview_im_received").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("sound_ui_event_expanded_preview_im_received").assertIsNotEnabled()

            // Assigning a valid custom UUID overrides Silent tone and re-enables both preview buttons
            app.host.setAudio { it.withCustomSoundUuid(UiSoundEffect.IM_RECEIVED, customUuid) }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("sound_ui_event_source_im_received", useUnmergedTree = true)
                .assertTextEquals(app.getString(R.string.sound_ui_source_custom))
            val _ = composeRule.onNodeWithTag("sound_ui_event_preview_im_received").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("sound_ui_event_expanded_preview_im_received").assertIsEnabled()
        } finally {
            app.host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, null)
        }
    }

    @Test
    fun uiSoundsTabShowsFourChatStreamRowsWithIndependentMutesAndChannelToneBadges() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setAudio {
            it.copy(
                uiSoundsOn = true,
                imAndGroupSoundsOn = true,
                mutedUiSoundEffects = emptySet(),
                customUiSoundUuids = emptyMap(),
            )
        }
        app.host.setNotificationTone(BackgroundNotificationChannel.VIP_FRIEND_IM, "content://settings/system/vip_tone")
        app.host.setNotificationTone(BackgroundNotificationChannel.GROUP_CHAT, "content://settings/system/group_tone")
        app.host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, null)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    SoundScreen(host = app.host)
                }
            }
            composeRule.waitForIdle()

            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SOUND, "ui_sounds")
            composeRule.waitForIdle()

            val list = composeRule.onNodeWithTag("sound_ui_sounds_list")
            val androidToneLabel = app.getString(R.string.sound_ui_source_android_tone)
            val defaultChimeLabel = app.getString(R.string.sound_ui_source_default_chime)

            for (effect in listOf(
                UiSoundEffect.IM_RECEIVED,
                UiSoundEffect.VIP_FRIEND_IM,
                UiSoundEffect.GROUP_CHAT_MESSAGE,
                UiSoundEffect.CONFERENCE_CHAT_MESSAGE,
            )) {
                val suffix = effect.name.lowercase()
                val _ = list.performScrollToNode(hasTestTag("sound_ui_event_card_$suffix"))
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("sound_ui_event_card_$suffix").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("sound_ui_event_preview_$suffix").performClick()
                composeRule.waitForIdle()
            }

            val _ = list.performScrollToNode(hasTestTag("sound_ui_event_card_vip_friend_im"))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("sound_ui_event_source_vip_friend_im", useUnmergedTree = true)
                .assertTextContains(androidToneLabel)

            val _ = list.performScrollToNode(hasTestTag("sound_ui_event_card_group_chat_message"))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("sound_ui_event_source_group_chat_message", useUnmergedTree = true)
                .assertTextContains(androidToneLabel)

            val _ = list.performScrollToNode(hasTestTag("sound_ui_event_card_im_received"))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("sound_ui_event_source_im_received", useUnmergedTree = true)
                .assertTextContains(defaultChimeLabel)

            val _ = list.performScrollToNode(hasTestTag("sound_ui_event_card_conference_chat_message"))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("sound_ui_event_source_conference_chat_message", useUnmergedTree = true)
                .assertTextContains(defaultChimeLabel)

            // Toggling Group Chat switch mutes only GROUP_CHAT_MESSAGE.
            val _ = list.performScrollToNode(hasTestTag("sound_ui_event_card_group_chat_message"))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("sound_ui_event_switch_group_chat_message").performClick()
            composeRule.waitForIdle()

            assertTrue(UiSoundEffect.GROUP_CHAT_MESSAGE in app.host.audioSettings.value.mutedUiSoundEffects)
            assertFalse(UiSoundEffect.IM_RECEIVED in app.host.audioSettings.value.mutedUiSoundEffects)
            assertFalse(UiSoundEffect.VIP_FRIEND_IM in app.host.audioSettings.value.mutedUiSoundEffects)
            assertFalse(UiSoundEffect.CONFERENCE_CHAT_MESSAGE in app.host.audioSettings.value.mutedUiSoundEffects)
        } finally {
            app.host.setNotificationTone(BackgroundNotificationChannel.VIP_FRIEND_IM, null)
            app.host.setNotificationTone(BackgroundNotificationChannel.GROUP_CHAT, null)
            app.host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, null)
        }
    }

    @Test
    fun uiSoundInventoryPickerDialogUsesLinkpointStateBlockForEmptyState() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LCARS) {
                UiSoundInventoryPickerDialog(
                    host = app.host,
                    effect = UiSoundEffect.MONEY_INCREASE,
                    onSelectSound = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("sound_ui_picker_empty").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("linkpoint_state_block_empty").assertIsDisplayed()
    }

    @Test
    fun uiSoundInventoryPickerDialogBatchesUnloadedSoundFoldersAndToleratesFailure() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val rootId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val loadedSoundsId = UUID.randomUUID()
        val unloadedSounds1 = UUID.randomUUID()
        val unloadedSounds2 = UUID.randomUUID()
        val unloadedLibSounds = UUID.randomUUID()
        val unloadedTexturesId = UUID.randomUUID()
        val cachedAssetId = UUID.fromString("22345678-1234-4123-8123-123456789abc")
        val cachedSound = InventoryItem(
            id = UUID.randomUUID(),
            parentId = loadedSoundsId,
            name = "Cached Bell",
            assetType = InventoryActionLogic.ASSET_SOUND,
            invType = 1,
            description = "Loaded sound",
            assetId = cachedAssetId,
        )
        val initialInventory = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                libRootId to InventoryFolder(libRootId, null, "Library", 8, 1),
                loadedSoundsId to InventoryFolder(loadedSoundsId, rootId, "Loaded Sounds", InventoryActionLogic.ASSET_SOUND, 1),
                unloadedSounds1 to InventoryFolder(unloadedSounds1, rootId, "Sounds A", InventoryActionLogic.ASSET_SOUND, 1),
                unloadedSounds2 to InventoryFolder(unloadedSounds2, rootId, "Sounds B", InventoryActionLogic.ASSET_SOUND, 1),
                unloadedLibSounds to InventoryFolder(unloadedLibSounds, libRootId, "Library Sounds", InventoryActionLogic.ASSET_SOUND, 1),
                unloadedTexturesId to InventoryFolder(unloadedTexturesId, rootId, "Textures", InventoryActionLogic.ASSET_TEXTURE, 1),
            ),
            items = mapOf(loadedSoundsId to listOf(cachedSound)),
            loaded = setOf(rootId, libRootId, loadedSoundsId),
        )
        setInventory(app.host, initialInventory)

        val fetchedBatches = mutableListOf<List<UUID>>()
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    UiSoundInventoryPickerDialog(
                        host = app.host,
                        effect = UiSoundEffect.MONEY_INCREASE,
                        onSelectSound = {},
                        onDismiss = {},
                        filterDispatcher = Dispatchers.Unconfined,
                        onFetchFolders = { folderIds ->
                            fetchedBatches += folderIds
                            throw IOException("best-effort sound folder load failed")
                        },
                    )
                }
            }
            composeRule.waitUntil(timeoutMillis = 3_000L) { fetchedBatches.isNotEmpty() }
            composeRule.waitForIdle()

            assertEquals("Expected one batched fetch call instead of F serial calls", 1, fetchedBatches.size)
            assertEquals(
                setOf(unloadedSounds1, unloadedSounds2, unloadedLibSounds),
                fetchedBatches.single().toSet(),
            )
            val _ = composeRule.onNodeWithTag("sound_ui_picker_item_$cachedAssetId").assertIsDisplayed()
        } finally {
            setInventory(app.host, InventoryState())
        }
    }

    @Test
    fun moneyIncreaseShowsAndroidToneOrSilentStatusAndSyncsThresholdWithLindenSales() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val originalTones = app.host.notificationToneUris.value
        val originalThreshold = app.host.lindenSalesMinThreshold.value
        try {
            app.host.setAudio {
                it.copy(
                    uiSoundsOn = true,
                    mutedUiSoundEffects = emptySet(),
                    customUiSoundUuids = emptyMap(),
                )
            }
            app.host.setLindenSalesMinThreshold(50)
            app.host.notificationToneUris.value = originalTones + (
                BackgroundNotificationChannel.LINDEN_SALES to "content://media/internal/audio/media/42"
                )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    SoundScreen(host = app.host)
                }
            }
            composeRule.waitForIdle()

            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SOUND, "ui_sounds")
            composeRule.waitForIdle()

            // Threshold set via setLindenSalesMinThreshold is immediately reflected in MoneyThresholdCard.
            val _ = composeRule.onNodeWithTag("sound_ui_sounds_list")
                .performScrollToNode(hasTestTag("sound_ui_money_threshold_card"))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("sound_ui_money_threshold_value").assertTextContains("50", substring = true)
            assertEquals(50, app.host.audioSettings.value.moneyChangeSoundThreshold)

            // MONEY_INCREASE card displays Android tone status when LINDEN_SALES has a custom tone.
            composeRule.onNodeWithTag("sound_ui_sounds_search").performTextInput("Money received")
            composeRule.waitForIdle()
            val list = composeRule.onNodeWithTag("sound_ui_sounds_list")
            val _ = list.performScrollToNode(hasTestTag("sound_ui_event_card_money_increase"))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("sound_ui_event_source_money_increase", useUnmergedTree = true)
                .assertTextContains(app.getString(R.string.sound_ui_source_android_tone))

            // Setting LINDEN_SALES to Silent updates MONEY_INCREASE subtitle to the Silent indicator.
            app.host.notificationToneUris.value = originalTones + (
                BackgroundNotificationChannel.LINDEN_SALES to Prefs.NOTIFICATION_TONE_SILENT
                )
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("sound_ui_event_source_money_increase", useUnmergedTree = true)
                .assertTextContains(app.getString(R.string.sound_ui_source_silent_notification_tone))
        } finally {
            app.host.notificationToneUris.value = originalTones
            app.host.setLindenSalesMinThreshold(originalThreshold)
        }
    }

    @Test
    fun combatDamageAlertMuteSynchronizesAcrossCombatStatusSheetAndSoundUiSoundsTabAndPersists() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val originalSettings = app.host.audioSettings.value
        var showCombatSheet by mutableStateOf(true)

        try {
            app.host.setAudio {
                it.copy(
                    uiSoundsOn = true,
                    worldEventSoundsOn = true,
                    mutedUiSoundEffects = emptySet(),
                    customUiSoundUuids = emptyMap(),
                )
            }

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (showCombatSheet) {
                        CombatStatusSheet(host = app.host, onClose = {})
                    } else {
                        SoundScreen(host = app.host)
                    }
                }
            }
            composeRule.waitForIdle()

            // Mute damage alert sound in CombatStatusSheet
            val combatSwitch = composeRule.onNodeWithTag("combat_damage_alert_sound_switch")
            val _ = combatSwitch.performScrollTo().assertIsOn().performClick()
            composeRule.waitForIdle()

            val _ = combatSwitch.assertIsOff()
            val _ = composeRule.onNodeWithTag("combat_damage_threshold_button").performScrollTo().assertIsNotEnabled()
            assertTrue(UiSoundEffect.HEALTH_REDUCTION in app.host.audioSettings.value.mutedUiSoundEffects)
            assertFalse(app.host.audioSettings.value.damageAlertSoundOn)
            assertFalse(app.host.audioSettings.value.shouldPlayHealthReductionAlert(25f))

            // Persists across reload in both mutedUiSoundEffects and legacy damageAlertSoundOn
            val reloadedMuted = AudioSettings.load(app.host.prefs)
            assertTrue(UiSoundEffect.HEALTH_REDUCTION in reloadedMuted.mutedUiSoundEffects)
            assertFalse(reloadedMuted.damageAlertSoundOn)
            assertFalse(app.host.prefs.damageAlertSoundOn)
            assertTrue(UiSoundEffect.HEALTH_REDUCTION.name in app.host.prefs.uiSoundMutedEventNames)

            // SoundUiSoundsTab immediately shows HEALTH_REDUCTION switched off with preview disabled
            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SOUND, "ui_sounds")
            showCombatSheet = false
            composeRule.waitForIdle()
            val list = composeRule.onNodeWithTag("sound_ui_sounds_list")
            val _ = list.performScrollToNode(hasTestTag("sound_ui_event_card_health_reduction"))
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("sound_ui_event_switch_health_reduction").assertIsOff()
            val _ = composeRule.onNodeWithTag("sound_ui_event_preview_health_reduction").assertIsNotEnabled()

            // Expand card and tap Reset in SoundUiSoundsTab -> re-enables both surfaces
            val _ = composeRule.onNodeWithTag("sound_ui_event_header_health_reduction").performClick()
            composeRule.waitForIdle()
            val _ = list.performScrollToNode(hasTestTag("sound_ui_event_reset_health_reduction"))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("sound_ui_event_reset_health_reduction").performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("sound_ui_event_switch_health_reduction").assertIsOn()
            val _ = composeRule.onNodeWithTag("sound_ui_event_preview_health_reduction").assertIsEnabled()
            assertTrue(app.host.audioSettings.value.shouldPlayHealthReductionAlert(25f))

            // Mute HEALTH_REDUCTION via SoundUiSoundsTab switch -> disables CombatStatusSheet controls
            val _ = composeRule.onNodeWithTag("sound_ui_event_switch_health_reduction").performClick()
            composeRule.waitForIdle()
            assertFalse(app.host.audioSettings.value.shouldPlayHealthReductionAlert(25f))

            showCombatSheet = true
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("combat_damage_alert_sound_switch").performScrollTo().assertIsOff()
            val _ = composeRule.onNodeWithTag("combat_damage_threshold_button").performScrollTo().assertIsNotEnabled()
        } finally {
            app.host.setAudio { originalSettings }
        }
    }

    @Test
    fun uiSoundEventHeaderExposesButtonRoleExpandableStateAndKeepsSiblingControlsUnnested() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val originalSettings = app.host.audioSettings.value
        val expandedLabel = app.getString(UiComponentsR.string.a11y_state_expanded)
        val collapsedLabel = app.getString(UiComponentsR.string.a11y_state_collapsed)

        try {
            app.host.setAudio {
                it.copy(
                    uiSoundsOn = true,
                    mutedUiSoundEffects = emptySet(),
                    customUiSoundUuids = emptyMap(),
                )
            }

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    SoundScreen(host = app.host)
                }
            }
            composeRule.waitForIdle()

            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SOUND, "ui_sounds")
            composeRule.waitForIdle()

            val list = composeRule.onNodeWithTag("sound_ui_sounds_list")

            // MONEY_INCREASE starts expanded; verify Role.Button, Expanded state, and non-nested siblings.
            val _ = list.performScrollToNode(hasTestTag("sound_ui_event_card_money_increase"))
            composeRule.waitForIdle()

            val moneyHeaderNode = composeRule.onNodeWithTag("sound_ui_event_header_money_increase")
                .fetchSemanticsNode()
            assertEquals(Role.Button, moneyHeaderNode.config.getOrNull(SemanticsProperties.Role))
            assertEquals(expandedLabel, moneyHeaderNode.config.getOrNull(SemanticsProperties.StateDescription))
            assertTrue(
                "UI sound event card header must expose heading semantics",
                moneyHeaderNode.config.contains(SemanticsProperties.Heading),
            )

            val moneyMergedDescendantTags = collectDescendantTestTags(moneyHeaderNode)
            assertFalse(
                "Preview button must not be nested inside sound_ui_event_header_money_increase",
                "sound_ui_event_preview_money_increase" in moneyMergedDescendantTags,
            )
            assertFalse(
                "Mute switch must not be nested inside sound_ui_event_header_money_increase",
                "sound_ui_event_switch_money_increase" in moneyMergedDescendantTags,
            )

            val moneyUnmergedHeaderNode = composeRule
                .onNodeWithTag("sound_ui_event_header_money_increase", useUnmergedTree = true)
                .fetchSemanticsNode()
            val moneyUnmergedDescendantTags = collectDescendantTestTags(moneyUnmergedHeaderNode)
            assertFalse(
                "Preview button must not be an unmerged descendant of sound_ui_event_header_money_increase",
                "sound_ui_event_preview_money_increase" in moneyUnmergedDescendantTags,
            )
            assertFalse(
                "Mute switch must not be an unmerged descendant of sound_ui_event_header_money_increase",
                "sound_ui_event_switch_money_increase" in moneyUnmergedDescendantTags,
            )

            // IM_RECEIVED starts collapsed; expanding it updates IM_RECEIVED to Expanded and collapses MONEY_INCREASE.
            val _ = list.performScrollToNode(hasTestTag("sound_ui_event_card_im_received"))
            composeRule.waitForIdle()

            val imHeaderBefore = composeRule.onNodeWithTag("sound_ui_event_header_im_received")
                .fetchSemanticsNode()
            assertEquals(Role.Button, imHeaderBefore.config.getOrNull(SemanticsProperties.Role))
            assertEquals(collapsedLabel, imHeaderBefore.config.getOrNull(SemanticsProperties.StateDescription))
            assertTrue(
                "UI sound event card header must expose heading semantics",
                imHeaderBefore.config.contains(SemanticsProperties.Heading),
            )

            val imUnmergedDescendantTags = collectDescendantTestTags(
                composeRule.onNodeWithTag("sound_ui_event_header_im_received", useUnmergedTree = true)
                    .fetchSemanticsNode(),
            )
            assertFalse("sound_ui_event_preview_im_received" in imUnmergedDescendantTags)
            assertFalse("sound_ui_event_switch_im_received" in imUnmergedDescendantTags)

            val _ = composeRule.onNodeWithTag("sound_ui_event_header_im_received").performClick()
            composeRule.waitForIdle()

            val imHeaderExpanded = composeRule.onNodeWithTag("sound_ui_event_header_im_received")
                .fetchSemanticsNode()
            assertEquals(expandedLabel, imHeaderExpanded.config.getOrNull(SemanticsProperties.StateDescription))
            assertFalse(UiSoundEffect.IM_RECEIVED in app.host.audioSettings.value.mutedUiSoundEffects)

            // Verify MONEY_INCREASE collapsed when IM_RECEIVED opened.
            val _ = list.performScrollToNode(hasTestTag("sound_ui_event_card_money_increase"))
            composeRule.waitForIdle()
            val moneyHeaderCollapsed = composeRule.onNodeWithTag("sound_ui_event_header_money_increase")
                .fetchSemanticsNode()
            assertEquals(collapsedLabel, moneyHeaderCollapsed.config.getOrNull(SemanticsProperties.StateDescription))

            // Tapping IM_RECEIVED header again collapses it back to Collapsed.
            val _ = list.performScrollToNode(hasTestTag("sound_ui_event_card_im_received"))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("sound_ui_event_header_im_received").performClick()
            composeRule.waitForIdle()
            val imHeaderCollapsedAgain = composeRule.onNodeWithTag("sound_ui_event_header_im_received")
                .fetchSemanticsNode()
            assertEquals(collapsedLabel, imHeaderCollapsedAgain.config.getOrNull(SemanticsProperties.StateDescription))
        } finally {
            app.host.setAudio { originalSettings }
        }
    }

    @Test
    fun moneyThresholdReadoutAndEmptyFilterMessageExposePoliteLiveRegions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val originalSettings = app.host.audioSettings.value

        try {
            app.host.setAudio {
                it.copy(
                    uiSoundsOn = true,
                    moneyChangeSoundThreshold = 5,
                )
            }

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    SoundScreen(host = app.host)
                }
            }
            composeRule.waitForIdle()

            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SOUND, "ui_sounds")
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("sound_ui_sounds_list")
                .performScrollToNode(hasTestTag("sound_ui_money_threshold_card"))
            composeRule.waitForIdle()
            val thresholdNode = composeRule.onNodeWithTag("sound_ui_money_threshold_value")
                .assertIsDisplayed()
                .fetchSemanticsNode()
            assertEquals(
                LiveRegionMode.Polite,
                thresholdNode.config.getOrNull(SemanticsProperties.LiveRegion),
            )

            // Updating the threshold keeps LiveRegionMode.Polite on the readout.
            val _ = composeRule.onNodeWithTag("sound_ui_money_threshold_increase").performClick()
            composeRule.waitForIdle()
            val updatedThresholdNode = composeRule.onNodeWithTag("sound_ui_money_threshold_value")
                .assertTextContains("6", substring = true)
                .fetchSemanticsNode()
            assertEquals(
                LiveRegionMode.Polite,
                updatedThresholdNode.config.getOrNull(SemanticsProperties.LiveRegion),
            )

            // Zero-match filter displays the empty message with LiveRegionMode.Polite.
            composeRule.onNodeWithTag("sound_ui_sounds_search").performTextInput("zzzz-no-matching-sound")
            composeRule.waitForIdle()

            val emptyNode = composeRule.onNodeWithTag("sound_ui_sounds_empty")
                .assertIsDisplayed()
                .assertTextEquals(app.getString(R.string.sound_ui_filter_empty))
                .fetchSemanticsNode()
            assertEquals(
                LiveRegionMode.Polite,
                emptyNode.config.getOrNull(SemanticsProperties.LiveRegion),
            )
        } finally {
            app.host.setAudio { originalSettings }
        }
    }

    @Test
    fun uiSoundEventCardHeaderEmitsDirectionalToggleAudioOnExpandAndCollapse() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val originalSettings = app.host.audioSettings.value
        val emittedSounds = mutableListOf<UiInteractionSound>()

        try {
            app.host.setAudio {
                it.copy(
                    uiSoundsOn = true,
                    mutedUiSoundEffects = emptySet(),
                    customUiSoundUuids = emptyMap(),
                )
            }

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(LocalUiAudioFeedback provides { emittedSounds += it }) {
                        SoundScreen(host = app.host)
                    }
                }
            }
            composeRule.waitForIdle()

            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SOUND, "ui_sounds")
            composeRule.waitForIdle()
            emittedSounds.clear()

            val list = composeRule.onNodeWithTag("sound_ui_sounds_list")
            val _ = list.performScrollToNode(hasTestTag("sound_ui_event_card_im_received"))
            composeRule.waitForIdle()

            // IM_RECEIVED starts collapsed; expanding it emits TOGGLE_ON.
            val _ = composeRule.onNodeWithTag("sound_ui_event_header_im_received").performClick()
            composeRule.waitForIdle()
            assertEquals(listOf(UiInteractionSound.TOGGLE_ON), emittedSounds)

            // Collapsing IM_RECEIVED back emits TOGGLE_OFF.
            val _ = composeRule.onNodeWithTag("sound_ui_event_header_im_received").performClick()
            composeRule.waitForIdle()
            assertEquals(
                listOf(UiInteractionSound.TOGGLE_ON, UiInteractionSound.TOGGLE_OFF),
                emittedSounds,
            )
        } finally {
            app.host.setAudio { originalSettings }
        }
    }

    @Test
    fun chatTypingSoundRowSyncsMuteStateAndPersistsCustomUuid() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val originalSettings = app.host.audioSettings.value

        try {
            app.host.setAudio {
                it.copy(
                    uiSoundsOn = true,
                    chatSoundsOn = true,
                    mutedUiSoundEffects = setOf(UiSoundEffect.CHAT_TYPING),
                    customUiSoundUuids = emptyMap(),
                )
            }

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    SoundScreen(host = app.host)
                }
            }
            composeRule.waitForIdle()

            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SOUND, "ui_sounds")
            composeRule.waitForIdle()

            val list = composeRule.onNodeWithTag("sound_ui_sounds_list")
            val _ = list.performScrollToNode(hasTestTag("sound_ui_sounds_search"))
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("sound_ui_sounds_search").performTextInput("Nearby chat typing")
            composeRule.waitForIdle()

            val _ = list.performScrollToNode(hasTestTag("sound_ui_event_card_chat_typing"))
            composeRule.waitForIdle()

            val eventSwitch = composeRule.onNodeWithTag("sound_ui_event_switch_chat_typing")
            val _ = eventSwitch.assertIsOff().performClick()
            composeRule.waitForIdle()
            val _ = eventSwitch.assertIsOn()
            assertTrue(app.host.audioSettings.value.chatTypingSoundOn)
            assertTrue(app.host.prefs.chatTypingSoundOn)

            val _ = composeRule.onNodeWithTag("sound_ui_event_header_chat_typing").performClick()
            composeRule.waitForIdle()
            val _ = list.performScrollToNode(hasTestTag("sound_ui_event_manual_uuid_toggle_chat_typing"))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("sound_ui_event_manual_uuid_toggle_chat_typing").performClick()
            composeRule.waitForIdle()

            val validUuid = UUID.fromString("12345678-1234-4123-8123-123456789abc")
            val uuidField = composeRule.onNodeWithTag("sound_ui_event_uuid_chat_typing")
            uuidField.performTextInput(validUuid.toString())
            composeRule.waitForIdle()

            assertEquals(validUuid, app.host.audioSettings.value.customSoundUuidFor(UiSoundEffect.CHAT_TYPING))
            val reloaded = AudioSettings.load(app.host.prefs)
            assertTrue(reloaded.chatTypingSoundOn)
            assertEquals(validUuid, reloaded.customSoundUuidFor(UiSoundEffect.CHAT_TYPING))
        } finally {
            app.host.setAudio { originalSettings }
        }
    }

    private fun collectDescendantTestTags(root: SemanticsNode): Set<String> {
        val tags = mutableSetOf<String>()
        fun visit(node: SemanticsNode) {
            for (child in node.children) {
                child.config.getOrNull(SemanticsProperties.TestTag)?.let { tags += it }
                visit(child)
            }
        }
        visit(root)
        return tags
    }

    @Suppress("UNCHECKED_CAST")
    private fun setInventory(host: ViewerHost, state: InventoryState) {
        val flow = runCatching {
            ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }.get(host.session)
        }.getOrElse {
            val invState = ViewerSession::class.java.getDeclaredField("inventoryState").apply { isAccessible = true }.get(host.session)
            invState.javaClass.getDeclaredField("_inventory").apply { isAccessible = true }.get(invState)
        } as MutableStateFlow<InventoryState>
        flow.value = state
    }
}
