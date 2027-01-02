package app.linkpoint.viewer.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.unit.dp
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.audio.ParcelAudioState
import app.linkpoint.viewer.audio.StreamStatus
import app.linkpoint.viewer.data.QuickPrefsPinnedControl
import app.linkpoint.viewer.ui.components.ParcelAudioBarLogic
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Cross-repo parity contract test verifying Android viewer declutter defaults match
 * `app/src/test/resources/navigation/declutter-contracts.v1.json` (mirrored from
 * `Kaleaon/linkpoint-design/docs/declutter-contracts.v1.json`).
 */
class DeclutterContractsParityTest {

    private companion object {
        private const val CONTRACT_RESOURCE = "navigation/declutter-contracts.v1.json"

        private val MORE_CATEGORY_TO_SECTION: Map<String, MoreSection> = linkedMapOf(
            "World and Assets" to MoreSection.WORLD_AND_ASSETS,
            "Social and Grid" to MoreSection.SOCIAL_AND_GRID,
            "System and Account" to MoreSection.SYSTEM_AND_ACCOUNT,
        )

        private val VOICE_STATE_BY_CONTRACT_NAME: Map<String, VoiceSessionState> = mapOf(
            "idle" to VoiceSessionState.IDLE,
            "connecting" to VoiceSessionState.CONNECTING,
            "connected" to VoiceSessionState.CONNECTED,
            "closing" to VoiceSessionState.CLOSING,
            "closed" to VoiceSessionState.CLOSED,
            "failed" to VoiceSessionState.FAILED,
        )

        private val SETTINGS_PANEL_ID_TO_KEY: Map<String, String> = mapOf(
            "brand_header" to SETTINGS_BRAND_HEADER_KEY,
            "appearance" to SETTINGS_APPEARANCE_PANEL_KEY,
        )
    }

    private fun loadContract(): JsonObject {
        val stream = requireNotNull(
            javaClass.classLoader?.getResourceAsStream(CONTRACT_RESOURCE),
        ) {
            "Missing bundled declutter contract resource: $CONTRACT_RESOURCE"
        }
        val text = stream.bufferedReader().use { it.readText() }
        return Json.parseToJsonElement(text).jsonObject
    }

    @Test
    fun contractMetadataMatchesVersionOneSchema() {
        val contract = loadContract()
        assertEquals(1, contract.getValue("schemaVersion").jsonPrimitive.int)
        assertEquals("linkpoint-declutter-contracts-v1", contract.getValue("id").jsonPrimitive.content)
        val sourceCommit = contract.getValue("sourceCommit").jsonPrimitive.content
        val contentHash = contract.getValue("contentHash").jsonPrimitive.content
        val sourceContentHash = contract.getValue("sourceContentHash").jsonPrimitive.content
        assertTrue(
            "sourceCommit must be a 40-char lowercase hex SHA",
            Regex("^[0-9a-f]{40}$").matches(sourceCommit),
        )
        assertTrue(
            "contentHash must match sha256:<64-hex>",
            Regex("^sha256:[0-9a-f]{64}$").matches(contentHash),
        )
        assertEquals("sourceContentHash must match contentHash", contentHash, sourceContentHash)
    }

    @Test
    fun parcelAudioBarParityMatchesContract() {
        val cfg = loadContract().getValue("parcelAudioBar").jsonObject
        val defaultVisibleWhenIdle = cfg.getValue("defaultVisibleWhenIdle").jsonPrimitive.boolean
        val showWhen = cfg.getValue("showWhen").jsonArray.map { it.jsonPrimitive.content }.toSet()
        val hideOnConstrainedIme = cfg.getValue("hideOnConstrainedIme").jsonPrimitive.boolean
        val imeMinHeightDp = cfg.getValue("imeVisibleMinHeightDp").jsonPrimitive.int

        assertEquals(imeMinHeightDp.dp, ParcelAudioBarLogic.IME_VISIBLE_MIN_HEIGHT)
        assertEquals(
            "parcelAudioBar.showWhen must include all canonical v1 triggers",
            setOf("activeStream", "meteredPaused", "error"),
            showWhen,
        )

        val idleState = ParcelAudioState()
        assertEquals(
            "Idle parcel audio bar visibility must match declutter-contracts.v1.json",
            defaultVisibleWhenIdle,
            ParcelAudioBarLogic.shouldShowParcelAudioBar(
                imeVisible = false,
                availableHeightDp = 900.dp,
                audioState = idleState,
            ),
        )

        val configuredState = ParcelAudioState(musicUrl = "https://radio.baycity.example/jazz.mp3")
        assertEquals(
            "configuredUrl trigger must match parcelAudioBar.showWhen for idle parcel music",
            "configuredUrl" in showWhen,
            ParcelAudioBarLogic.shouldShowParcelAudioBar(
                imeVisible = false,
                availableHeightDp = 900.dp,
                audioState = configuredState,
            ),
        )
        assertEquals(
            "configuredUrl trigger must match parcelAudioBar.showWhen for paused custom stream",
            "configuredUrl" in showWhen,
            ParcelAudioBarLogic.shouldShowParcelAudioBar(
                imeVisible = false,
                availableHeightDp = 900.dp,
                audioState = ParcelAudioState(
                    customMusicUrl = "https://radio.baycity.example/custom.mp3",
                    music = StreamStatus.PAUSED,
                ),
            ),
        )
        val activeState = ParcelAudioState(music = StreamStatus.PLAYING)
        assertEquals(
            "activeStream trigger must match parcelAudioBar.showWhen",
            "activeStream" in showWhen,
            ParcelAudioBarLogic.shouldShowParcelAudioBar(
                imeVisible = false,
                availableHeightDp = 900.dp,
                audioState = activeState,
            ),
        )
        assertEquals(
            "Constrained IME visibility must match hideOnConstrainedIme",
            !hideOnConstrainedIme,
            ParcelAudioBarLogic.shouldShowParcelAudioBar(
                imeVisible = true,
                availableHeightDp = (imeMinHeightDp - 1).dp,
                audioState = activeState,
            ),
        )
        assertTrue(
            "Parcel audio bar must stay visible when IME viewport meets imeVisibleMinHeightDp",
            ParcelAudioBarLogic.shouldShowParcelAudioBar(
                imeVisible = true,
                availableHeightDp = imeMinHeightDp.dp,
                audioState = activeState,
            ),
        )
        assertEquals(
            "meteredPaused trigger must match parcelAudioBar.showWhen",
            "meteredPaused" in showWhen,
            ParcelAudioBarLogic.shouldShowParcelAudioBar(
                imeVisible = false,
                availableHeightDp = 900.dp,
                audioState = ParcelAudioState(meteredPaused = true),
            ),
        )
        assertEquals(
            "error trigger must match parcelAudioBar.showWhen for music errors",
            "error" in showWhen,
            ParcelAudioBarLogic.shouldShowParcelAudioBar(
                imeVisible = false,
                availableHeightDp = 900.dp,
                audioState = ParcelAudioState(music = StreamStatus.ERROR),
            ),
        )
        assertEquals(
            "error trigger must match parcelAudioBar.showWhen for media errors",
            "error" in showWhen,
            ParcelAudioBarLogic.shouldShowParcelAudioBar(
                imeVisible = false,
                availableHeightDp = 900.dp,
                audioState = ParcelAudioState(mediaStatus = StreamStatus.ERROR),
            ),
        )
    }

    @Test
    fun voiceBarParityMatchesContract() {
        val cfg = loadContract().getValue("voiceBar").jsonObject
        val visibleStates = cfg.getValue("visibleSessionStates").jsonArray.map { it.jsonPrimitive.content }
        val hiddenStates = cfg.getValue("hiddenSessionStates").jsonArray.map { it.jsonPrimitive.content }
        val visibleWhenPttActive = cfg.getValue("visibleWhenPttActive").jsonPrimitive.boolean

        assertEquals(
            "Contract must partition all Android VoiceSessionState entries",
            VoiceSessionState.entries.size,
            visibleStates.size + hiddenStates.size,
        )

        visibleStates.forEach { stateName ->
            val enumState = assertNotNull("Unknown visible voice state: $stateName", VOICE_STATE_BY_CONTRACT_NAME[stateName])
                .let { VOICE_STATE_BY_CONTRACT_NAME.getValue(stateName) }
            assertTrue(
                "Expected shouldShowChatVoiceBar($enumState) to be true per contract",
                shouldShowChatVoiceBar(voiceState = enumState, pttActive = false),
            )
        }
        hiddenStates.forEach { stateName ->
            val enumState = VOICE_STATE_BY_CONTRACT_NAME.getValue(stateName)
            assertFalse(
                "Expected shouldShowChatVoiceBar($enumState) to be false per contract",
                shouldShowChatVoiceBar(voiceState = enumState, pttActive = false),
            )
            assertEquals(
                "Expected shouldShowChatVoiceBar($enumState, pttActive = true) to match visibleWhenPttActive",
                visibleWhenPttActive,
                shouldShowChatVoiceBar(voiceState = enumState, pttActive = true),
            )
        }
    }

    @Test
    fun splitPaneDefaultVisibilityParityMatchesContract() {
        val cfg = loadContract().getValue("splitPane").jsonObject
        val defaultVisible = cfg.getValue("defaultVisible").jsonPrimitive.boolean
        val shortcuts = cfg.getValue("preserveKeyboardShortcutsWhenOpen").jsonArray.map { it.jsonPrimitive.content }
        assertFalse("Canonical contract expects splitPane.defaultVisible == false", defaultVisible)
        assertEquals(
            "splitPane.preserveKeyboardShortcutsWhenOpen must match canonical v1 shortcuts",
            listOf("Ctrl+Shift+K", "Ctrl+K", "Cmd+K"),
            shortcuts,
        )
        assertEquals(
            "Root.kt DEFAULT_SIDE_PANE_VISIBLE must match declutter-contracts.v1.json",
            defaultVisible,
            DEFAULT_SIDE_PANE_VISIBLE,
        )
        assertEquals(
            "Root.kt DEFAULT_WORLD_SPLIT_COCKPIT_ENABLED must match declutter-contracts.v1.json",
            defaultVisible,
            DEFAULT_WORLD_SPLIT_COCKPIT_ENABLED,
        )

        val preservedShortcuts = cfg.getValue("preserveKeyboardShortcutsWhenOpen")
            .jsonArray
            .map { it.jsonPrimitive.content }
        assertEquals(
            "splitPane.preserveKeyboardShortcutsWhenOpen must match canonical linkpoint-design contract",
            listOf("Ctrl+Shift+K", "Ctrl+K", "Cmd+K"),
            preservedShortcuts,
        )

        val openGating = DesktopShortcutGatingState(
            textInputFocused = false,
            hasOpenShellModal = false,
            hasOpenWorldOverlay = false,
        )
        preservedShortcuts.forEach { chord ->
            val outcome = when (chord) {
                "Ctrl+Shift+K" -> resolveShellPreviewShortcut(
                    key = Key.K,
                    type = KeyEventType.KeyDown,
                    isCtrlPressed = true,
                    isShiftPressed = true,
                    isAltPressed = false,
                    gating = openGating,
                    isPersistentRadarMapVisible = true,
                )

                "Ctrl+K" -> resolveShellPreviewShortcut(
                    key = Key.K,
                    type = KeyEventType.KeyDown,
                    isCtrlPressed = true,
                    isShiftPressed = false,
                    isAltPressed = false,
                    gating = openGating,
                    isPersistentRadarMapVisible = true,
                )

                "Cmd+K" -> resolveShellPreviewShortcut(
                    key = Key.K,
                    type = KeyEventType.KeyDown,
                    isCtrlPressed = false,
                    isShiftPressed = false,
                    isAltPressed = false,
                    gating = openGating,
                    isPersistentRadarMapVisible = true,
                    isMetaPressed = true,
                )

                else -> error("Unhandled splitPane.preserveKeyboardShortcutsWhenOpen entry: $chord")
            }
            val expectedOutcome = when (chord) {
                "Ctrl+Shift+K" -> ShellPreviewShortcutOutcome.CyclePersistentSidePane

                "Ctrl+K", "Cmd+K" -> ShellPreviewShortcutOutcome.DispatchDesktopAction(
                    DesktopMenuAction.OpenCommandPalette,
                )

                else -> error("Unhandled splitPane.preserveKeyboardShortcutsWhenOpen entry: $chord")
            }
            assertEquals(
                "Expected split-pane preserved shortcut $chord to resolve via resolveShellPreviewShortcut",
                expectedOutcome,
                outcome,
            )
        }
    }

    @Test
    fun moreHubDefaultSectionDisclosureParityMatchesContract() {
        val cfg = loadContract().getValue("moreHub").jsonObject
        val expandedCategories = cfg.getValue("defaultExpandedCategories").jsonArray.map { it.jsonPrimitive.content }
        val collapsedCategories = cfg.getValue("defaultCollapsedCategories").jsonArray.map { it.jsonPrimitive.content }

        assertEquals(
            "Contract must partition all canonical MoreSection entries",
            MoreSection.entries.size,
            expandedCategories.size + collapsedCategories.size,
        )

        expandedCategories.forEach { category ->
            val section = MORE_CATEGORY_TO_SECTION.getValue(category)
            assertTrue(
                "Expected $section ($category) to start expanded by default per contract",
                defaultMoreSectionExpanded(section),
            )
        }
        collapsedCategories.forEach { category ->
            val section = MORE_CATEGORY_TO_SECTION.getValue(category)
            assertFalse(
                "Expected $section ($category) to start collapsed by default per contract",
                defaultMoreSectionExpanded(section),
            )
        }
    }

    @Test
    fun settingsPanelsDefaultDisclosureAndFilterAutoExpandParityMatchesContract() {
        val cfg = loadContract().getValue("settingsPanels").jsonObject
        val nonCollapsibleKeys = cfg.getValue("nonCollapsiblePanelIds").jsonArray
            .map { SETTINGS_PANEL_ID_TO_KEY.getValue(it.jsonPrimitive.content) }
            .toSet()
        val defaultExpandedKeys = cfg.getValue("defaultExpandedPanelIds").jsonArray
            .map { SETTINGS_PANEL_ID_TO_KEY.getValue(it.jsonPrimitive.content) }
            .toSet()
        val defaultCollapsedOthers = cfg.getValue("defaultCollapsedOtherPanels").jsonPrimitive.boolean
        val autoExpandCategory = cfg.getValue("autoExpandOnCategoryFilter").jsonPrimitive.boolean
        val autoExpandSearch = cfg.getValue("autoExpandOnSearchQuery").jsonPrimitive.boolean
        val manualOverridesAuto = cfg.getValue("manualToggleOverridesFilterAutoExpand").jsonPrimitive.boolean

        assertEquals(
            "Non-collapsible Settings panels must match contract",
            nonCollapsibleKeys,
            SETTINGS_PANEL_DESCRIPTORS.filterNot { it.collapsible }.map { it.key }.toSet(),
        )
        assertEquals(
            "Default-expanded Settings panels must match contract",
            defaultExpandedKeys,
            SETTINGS_PANEL_DESCRIPTORS.filter { it.defaultExpanded }.map { it.key }.toSet(),
        )

        val collapsedPanel = SETTINGS_PANEL_DESCRIPTORS.first { it.key !in defaultExpandedKeys }
        assertEquals(
            "Non-default panel must start collapsed when defaultCollapsedOtherPanels is true",
            !defaultCollapsedOthers,
            isSettingsPanelExpanded(
                descriptor = collapsedPanel,
                selectedCategory = null,
                searchQuery = "",
                manualOverrides = emptyMap(),
            ),
        )
        assertEquals(
            "Category filter must auto-expand collapsed Settings panels per contract",
            autoExpandCategory,
            isSettingsPanelExpanded(
                descriptor = collapsedPanel,
                selectedCategory = collapsedPanel.category,
                searchQuery = "",
                manualOverrides = emptyMap(),
            ),
        )
        assertEquals(
            "Search query must auto-expand collapsed Settings panels per contract",
            autoExpandSearch,
            isSettingsPanelExpanded(
                descriptor = collapsedPanel,
                selectedCategory = null,
                searchQuery = "draw",
                manualOverrides = emptyMap(),
            ),
        )
        if (manualOverridesAuto) {
            assertFalse(
                "Manual collapse override must take precedence over filter auto-expand",
                isSettingsPanelExpanded(
                    descriptor = collapsedPanel,
                    selectedCategory = collapsedPanel.category,
                    searchQuery = "draw",
                    manualOverrides = mapOf(collapsedPanel.key to false),
                ),
            )
        }
    }

    @Test
    fun settingsPanelsSubSectionsParityMatchesContract() {
        val subSections = loadContract()
            .getValue("settingsPanels")
            .jsonObject
            .getValue("subSections")
            .jsonObject

        assertEquals(
            "Contract must declare all 5 Settings sub-section areas",
            SettingsSubSectionArea.entries.map { it.contractKey }.toSet(),
            subSections.keys,
        )

        for (area in SettingsSubSectionArea.entries) {
            val areaCfg = subSections.getValue(area.contractKey).jsonObject
            val expectedExpanded = areaCfg.getValue("defaultExpandedSections").jsonArray
                .map { it.jsonPrimitive.content }
            val expectedCollapsed = areaCfg.getValue("defaultCollapsedSections").jsonArray
                .map { it.jsonPrimitive.content }
            val showBadges = areaCfg.getValue("showActiveOverrideBadges").jsonPrimitive.boolean
            val autoExpandSearch = areaCfg.getValue("autoExpandOnSearchQuery").jsonPrimitive.boolean
            val manualOverridesSearch =
                areaCfg.getValue("manualToggleOverridesSearchAutoExpand").jsonPrimitive.boolean

            val defaults = SettingsSubSectionContract.defaultsFor(area)
            assertEquals(
                "${area.contractKey}.defaultExpandedSections must match contract",
                expectedExpanded,
                defaults.defaultExpandedSections,
            )
            assertEquals(
                "${area.contractKey}.defaultCollapsedSections must match contract",
                expectedCollapsed,
                defaults.defaultCollapsedSections,
            )
            assertEquals(showBadges, defaults.showActiveOverrideBadges)
            assertEquals(autoExpandSearch, defaults.autoExpandOnSearchQuery)
            assertEquals(manualOverridesSearch, defaults.manualToggleOverridesSearchAutoExpand)

            for (sectionId in expectedExpanded) {
                assertTrue(
                    "Expected $sectionId to default expanded per contract",
                    SettingsSubSectionContract.isDefaultExpanded(sectionId),
                )
            }
            for (sectionId in expectedCollapsed) {
                assertFalse(
                    "Expected $sectionId to default collapsed per contract",
                    SettingsSubSectionContract.isDefaultExpanded(sectionId),
                )
                val keyword = SettingsSubSectionContract.SEARCH_KEYWORDS_BY_SECTION
                    .getValue(sectionId)
                    .first()
                assertEquals(
                    "Search query '$keyword' must auto-expand $sectionId per contract",
                    autoExpandSearch,
                    resolveSettingsSubSectionExpanded(
                        sectionId = sectionId,
                        searchQuery = keyword,
                    ),
                )
                if (manualOverridesSearch) {
                    assertFalse(
                        "Manual collapse must override search auto-expand for $sectionId",
                        resolveSettingsSubSectionExpanded(
                            sectionId = sectionId,
                            searchQuery = keyword,
                            manualOverrides = mapOf(sectionId to false),
                        ),
                    )
                }
            }
        }
    }

    @Test
    fun chatChromeOverflowAndAssistStripParityMatchesContract() {
        val cfg = loadContract().getValue("chatChrome").jsonObject
        val assistCollapsedWhenIdle = cfg.getValue("assistStripCollapsedWhenIdle").jsonPrimitive.boolean
        val triggers = cfg.getValue("assistStripShowTriggers").jsonArray.map { it.jsonPrimitive.content }.toSet()

        assertTrue("Contract expects assistStripCollapsedWhenIdle == true", assistCollapsedWhenIdle)
        assertEquals(
            "Idle ChatComposerAssistStrip visibility must match !assistStripCollapsedWhenIdle",
            !assistCollapsedWhenIdle,
            shouldShowChatComposerAssistStrip(
                showMentions = false,
                showEmojis = false,
                showGestureTriggers = false,
                showHistory = false,
            ),
        )
        assertEquals(
            "mentionSuggestions trigger must match contract",
            "mentionSuggestions" in triggers,
            shouldShowChatComposerAssistStrip(
                showMentions = true,
                showEmojis = false,
                showGestureTriggers = false,
                showHistory = false,
            ),
        )
        assertEquals(
            "emojiSuggestions trigger must match contract",
            "emojiSuggestions" in triggers,
            shouldShowChatComposerAssistStrip(
                showMentions = false,
                showEmojis = true,
                showGestureTriggers = false,
                showHistory = false,
            ),
        )
        assertEquals(
            "gestureTriggerSuggestions trigger must match contract",
            "gestureTriggerSuggestions" in triggers,
            shouldShowChatComposerAssistStrip(
                showMentions = false,
                showEmojis = false,
                showGestureTriggers = true,
                showHistory = false,
            ),
        )
        assertEquals(
            "historyRecall trigger must match contract",
            "historyRecall" in triggers,
            shouldShowChatComposerAssistStrip(
                showMentions = false,
                showEmojis = false,
                showGestureTriggers = false,
                showHistory = true,
            ),
        )
    }

    @Test
    fun worldHudProgressiveDisclosureParityMatchesContract() {
        val cfg = loadContract().getValue("worldHud").jsonObject
        val expectedCompact = cfg.getValue("defaultTopEssentialsCompact").jsonArray.map { it.jsonPrimitive.content }
        val expectedTablet = cfg.getValue("defaultTopEssentialsTablet").jsonArray.map { it.jsonPrimitive.content }
        val transientDefaults = cfg.getValue("transientOverlayDefaults").jsonObject

        assertEquals(
            "Compact World HUD top essentials chips must match contract",
            expectedCompact,
            defaultTopEssentialsChips(isTabletViewport = false).map { it.name },
        )
        assertEquals(
            "Tablet World HUD top essentials chips must match contract",
            expectedTablet,
            defaultTopEssentialsChips(isTabletViewport = true).map { it.name },
        )

        val defaultOverlay = WorldHudOverlayState()
        assertEquals(transientDefaults.getValue("activeTool").jsonPrimitive.content, defaultOverlay.activeTool.name)
        assertEquals(transientDefaults.getValue("camControlsExpanded").jsonPrimitive.boolean, defaultOverlay.camControlsExpanded)
        assertEquals(transientDefaults.getValue("showHoverPopover").jsonPrimitive.boolean, defaultOverlay.showHoverPopover)
        assertEquals(transientDefaults.getValue("hudMenuOpen").jsonPrimitive.boolean, defaultOverlay.hudMenuOpen)
        assertEquals(transientDefaults.getValue("chatMiniFeedExpanded").jsonPrimitive.boolean, defaultOverlay.chatMiniFeedExpanded)
        assertFalse("Default WorldHudOverlayState must have no transient overlays open", defaultOverlay.anyTransientOverlayOpen)
    }

    @Test
    fun parcelEstateAdminParityMatchesContract() {
        val cfg = loadContract().getValue("parcelEstateAdmin").jsonObject
        val expectedExpanded = cfg.getValue("defaultExpandedSections").jsonArray.map { it.jsonPrimitive.content }.toSet()
        val expectedCollapsed = cfg.getValue("defaultCollapsedSections").jsonArray.map { it.jsonPrimitive.content }.toSet()
        val expectedDanger = cfg.getValue("dangerSections").jsonArray.map { it.jsonPrimitive.content }.toSet()
        val dangerDefaultCollapsed = cfg.getValue("dangerSectionsDefaultCollapsed").jsonPrimitive.boolean

        assertTrue("Contract expects dangerSectionsDefaultCollapsed == true", dangerDefaultCollapsed)
        assertTrue("Contract expects showCountBadges == true", cfg.getValue("showCountBadges").jsonPrimitive.boolean)
        assertTrue("Contract expects showActiveOverrideBadges == true", cfg.getValue("showActiveOverrideBadges").jsonPrimitive.boolean)
        assertTrue(
            "Contract expects keepApplyActionPairedWithSection == true",
            cfg.getValue("keepApplyActionPairedWithSection").jsonPrimitive.boolean,
        )

        assertEquals(
            "Parcel/Estate defaultExpandedSections must match contract",
            expectedExpanded,
            ParcelEstateSectionIds.DEFAULT_EXPANDED_SECTIONS,
        )
        assertEquals(
            "Parcel/Estate defaultCollapsedSections must match contract",
            expectedCollapsed,
            ParcelEstateSectionIds.DEFAULT_COLLAPSED_SECTIONS,
        )
        assertEquals(
            "Parcel/Estate dangerSections must match contract",
            expectedDanger,
            ParcelEstateSectionIds.DANGER_SECTIONS,
        )

        expectedExpanded.forEach { sectionId ->
            assertTrue(
                "Expected $sectionId to start expanded per contract",
                isParcelEstateSectionDefaultExpanded(sectionId),
            )
            assertFalse(
                "Expanded section $sectionId must not be a danger section",
                isParcelEstateDangerSection(sectionId),
            )
        }
        expectedCollapsed.forEach { sectionId ->
            assertFalse(
                "Expected $sectionId to start collapsed per contract",
                isParcelEstateSectionDefaultExpanded(sectionId),
            )
        }
        expectedDanger.forEach { sectionId ->
            assertTrue(
                "Expected $sectionId to be flagged as a danger section per contract",
                isParcelEstateDangerSection(sectionId),
            )
            assertFalse(
                "Danger section $sectionId must start collapsed per contract",
                isParcelEstateSectionDefaultExpanded(sectionId),
            )
        }
    }

    @Test
    fun activeAudioBarArbitrationParityMatchesContract() {
        val cfg = loadContract().getValue("activeAudioBarArbitration").jsonObject
        val maxSimultaneousBarsOnChat = cfg.getValue("maxSimultaneousBarsOnChat").jsonPrimitive.int
        val voiceBarSuppressesParcelAudioBarOnChat =
            cfg.getValue("voiceBarSuppressesParcelAudioBarOnChat").jsonPrimitive.boolean
        val parcelAudioBarVisibleOnOtherNonWorldScreens =
            cfg.getValue("parcelAudioBarVisibleOnOtherNonWorldScreens").jsonPrimitive.boolean

        assertEquals(1, maxSimultaneousBarsOnChat)
        assertTrue(voiceBarSuppressesParcelAudioBarOnChat)
        assertTrue(parcelAudioBarVisibleOnOtherNonWorldScreens)

        val playingState = ParcelAudioState(music = StreamStatus.PLAYING)
        assertEquals(
            "ParcelAudioBar must be suppressed on Chat when ChatVoiceBar is visible",
            !voiceBarSuppressesParcelAudioBarOnChat,
            shouldShowShellParcelAudioBar(
                destination = NavDestination.CHAT,
                imeVisible = false,
                availableHeightDp = 900.dp,
                audioState = playingState,
                voiceState = VoiceSessionState.CONNECTED,
                voicePttActive = false,
            ),
        )
        assertTrue(
            "ParcelAudioBar must show on Chat when voice is idle and music is playing",
            shouldShowShellParcelAudioBar(
                destination = NavDestination.CHAT,
                imeVisible = false,
                availableHeightDp = 900.dp,
                audioState = playingState,
                voiceState = VoiceSessionState.IDLE,
                voicePttActive = false,
            ),
        )
        assertEquals(
            "ParcelAudioBar must remain visible on non-Chat destinations even when voice is connected",
            parcelAudioBarVisibleOnOtherNonWorldScreens,
            shouldShowShellParcelAudioBar(
                destination = NavDestination.INVENTORY,
                imeVisible = false,
                availableHeightDp = 900.dp,
                audioState = playingState,
                voiceState = VoiceSessionState.CONNECTED,
                voicePttActive = false,
            ),
        )
    }

    @Test
    fun poserDrawerProgressiveDisclosureParityMatchesContract() {
        val poserCfg = loadContract()
            .getValue("worldHud")
            .jsonObject
            .getValue("poserDrawer")
            .jsonObject
        val expectedAlwaysVisible = poserCfg.getValue("alwaysVisibleSections").jsonArray.map { it.jsonPrimitive.content }
        val expectedDefaultCollapsed = poserCfg.getValue("defaultCollapsedSections").jsonArray.map { it.jsonPrimitive.content }
        val showActiveOverrideBadges = poserCfg.getValue("showActiveOverrideBadges").jsonPrimitive.boolean

        assertTrue("Contract expects poserDrawer.showActiveOverrideBadges == true", showActiveOverrideBadges)
        assertEquals(
            "PoserDrawer always-visible primary sections must match declutter-contracts.v1.json",
            expectedAlwaysVisible,
            POSER_ALWAYS_VISIBLE_SECTIONS,
        )
        assertEquals(
            "PoserDrawer default-collapsed secondary sections must match declutter-contracts.v1.json",
            expectedDefaultCollapsed,
            POSER_DEFAULT_COLLAPSED_SECTIONS,
        )
        expectedAlwaysVisible.forEach { sectionId ->
            assertTrue(
                "Expected PoserDrawer section '$sectionId' to be expanded by default per contract",
                isPoserSectionDefaultExpanded(sectionId),
            )
        }
        expectedDefaultCollapsed.forEach { sectionId ->
            assertFalse(
                "Expected PoserDrawer section '$sectionId' to be collapsed by default per contract",
                isPoserSectionDefaultExpanded(sectionId),
            )
        }
    }

    @Test
    fun peopleRadarAccordionDefaultsParityMatchesContract() {
        val cfg = loadContract().getValue("peopleRadar").jsonObject
        val defaultFilterStripExpanded = cfg.getValue("defaultFilterStripExpanded").jsonPrimitive.boolean
        val overflowSecondaryExpanded = cfg.getValue("overflowSecondaryExpandedByDefault").jsonPrimitive.boolean
        val overflowModerationExpanded = cfg.getValue("overflowModerationExpandedByDefault").jsonPrimitive.boolean
        val showActiveBadge = cfg.getValue("showActiveFilterBadgeWhenCollapsed").jsonPrimitive.boolean
        val dangerStyle = cfg.getValue("overflowModerationDangerStyle").jsonPrimitive.boolean

        assertEquals(
            "DEFAULT_RADAR_FILTERS_EXPANDED must match peopleRadar.defaultFilterStripExpanded",
            defaultFilterStripExpanded,
            DEFAULT_RADAR_FILTERS_EXPANDED,
        )
        assertEquals(
            "DEFAULT_RADAR_SECONDARY_ACTIONS_EXPANDED must match peopleRadar.overflowSecondaryExpandedByDefault",
            overflowSecondaryExpanded,
            DEFAULT_RADAR_SECONDARY_ACTIONS_EXPANDED,
        )
        assertEquals(
            "DEFAULT_RADAR_MODERATION_EXPANDED must match peopleRadar.overflowModerationExpandedByDefault",
            overflowModerationExpanded,
            DEFAULT_RADAR_MODERATION_EXPANDED,
        )
        assertTrue("Contract expects showActiveFilterBadgeWhenCollapsed == true", showActiveBadge)
        assertTrue("Contract expects overflowModerationDangerStyle == true", dangerStyle)
        assertEquals(
            0,
            countActiveRadarFilters(
                isObjectMode = false,
                effectiveAvatarFilter = RadarAvatarFilter.ALL,
                effectiveAvatarSort = RadarAvatarSort.DISTANCE,
                objectFilter = RadarObjectFilter.ALL,
                effectiveObjectSort = RadarObjectSort.DISTANCE,
                radarAlertsActive = false,
                conferenceSelectMode = false,
                freezeOrder = false,
            ),
        )
        assertEquals(
            3,
            countActiveRadarFilters(
                isObjectMode = false,
                effectiveAvatarFilter = RadarAvatarFilter.FRIENDS,
                effectiveAvatarSort = RadarAvatarSort.NAME,
                objectFilter = RadarObjectFilter.ALL,
                effectiveObjectSort = RadarObjectSort.DISTANCE,
                radarAlertsActive = false,
                conferenceSelectMode = false,
                freezeOrder = true,
            ),
        )
    }

    @Test
    fun peopleFriendsCardDisclosureParityMatchesContract() {
        val cfg = loadContract().getValue("peopleFriends").jsonObject
        val defaultCardExpanded = cfg.getValue("defaultCardDisclosureExpanded").jsonPrimitive.boolean
        val primaryImAlwaysVisible = cfg.getValue("primaryImAlwaysVisible").jsonPrimitive.boolean
        val collapsedCardSections = cfg.getValue("collapsedCardSections").jsonArray.map { it.jsonPrimitive.content }
        val preserveConferenceSelectMode = cfg.getValue("preserveConferenceSelectMode").jsonPrimitive.boolean

        assertEquals(
            "DEFAULT_FRIEND_CARD_DISCLOSURE_EXPANDED must match peopleFriends.defaultCardDisclosureExpanded",
            defaultCardExpanded,
            DEFAULT_FRIEND_CARD_DISCLOSURE_EXPANDED,
        )
        assertTrue("Contract expects primaryImAlwaysVisible == true", primaryImAlwaysVisible)
        assertTrue("Contract expects preserveConferenceSelectMode == true", preserveConferenceSelectMode)
        assertEquals(listOf("permissions", "secondaryActions"), collapsedCardSections)
    }

    @Test
    fun areaSearchFiltersAccordionParityMatchesContract() {
        val cfg = loadContract().getValue("areaSearchFilters").jsonObject
        val expandedIds = cfg.getValue("defaultExpandedSections").jsonArray.map { it.jsonPrimitive.content }
        val collapsedIds = cfg.getValue("defaultCollapsedSections").jsonArray.map { it.jsonPrimitive.content }
        val autoExpand = cfg.getValue("autoExpandCollapsedWithActiveFilter").jsonPrimitive.boolean
        val manualOverrides = cfg.getValue("manualToggleOverridesAutoExpand").jsonPrimitive.boolean
        val showActiveCountBadge = cfg.getValue("showActiveCountBadge").jsonPrimitive.boolean

        val sectionById = AreaSearchFilterSection.entries.associateBy { it.contractId }
        assertEquals(
            "Contract must partition all 9 AreaSearchFilterSection entries",
            AreaSearchFilterSection.entries.size,
            expandedIds.size + collapsedIds.size,
        )
        assertTrue("Contract expects showActiveCountBadge == true", showActiveCountBadge)

        expandedIds.forEach { id ->
            val section = assertNotNull("Unknown expanded section id: $id", sectionById[id])
                .let { sectionById.getValue(id) }
            assertTrue(
                "Expected AreaSearchFilterSection.$section to be expanded by default per contract",
                isAreaSearchSectionDefaultExpanded(section),
            )
            assertTrue(
                resolveAreaSearchSectionExpanded(
                    section = section,
                    hasActiveFilter = false,
                    manualOverrides = emptyMap(),
                ),
            )
        }
        collapsedIds.forEach { id ->
            val section = assertNotNull("Unknown collapsed section id: $id", sectionById[id])
                .let { sectionById.getValue(id) }
            assertFalse(
                "Expected AreaSearchFilterSection.$section to be collapsed by default per contract",
                isAreaSearchSectionDefaultExpanded(section),
            )
            assertFalse(
                resolveAreaSearchSectionExpanded(
                    section = section,
                    hasActiveFilter = false,
                    manualOverrides = emptyMap(),
                ),
            )
            assertEquals(
                "Collapsed section with active filter must match autoExpandCollapsedWithActiveFilter",
                autoExpand,
                resolveAreaSearchSectionExpanded(
                    section = section,
                    hasActiveFilter = true,
                    manualOverrides = emptyMap(),
                ),
            )
            if (manualOverrides) {
                assertFalse(
                    "Manual collapse override must take precedence over active-filter auto-expand",
                    resolveAreaSearchSectionExpanded(
                        section = section,
                        hasActiveFilter = true,
                        manualOverrides = mapOf(section to false),
                    ),
                )
            }
        }
    }

    @Test
    fun buildStudioAccordionDisclosureParityMatchesContract() {
        val cfg = loadContract().getValue("buildStudio").jsonObject
        val maxDefaultExpanded = cfg.getValue("maxDefaultExpandedSectionsPerTab").jsonPrimitive.int
        val showActiveBadgeWhenCollapsed = cfg.getValue("showActiveBadgeWhenCollapsed").jsonPrimitive.boolean
        val preserveAcrossTabs = cfg.getValue("preserveExpandedStateAcrossTabSwitches").jsonPrimitive.boolean
        val resetOnClose = cfg.getValue("resetExpandedStateOnSheetClose").jsonPrimitive.boolean
        val contractTabs = cfg.getValue("tabs").jsonArray

        val androidContract = BUILD_STUDIO_DISCLOSURE_CONTRACT
        assertEquals(maxDefaultExpanded, androidContract.maxDefaultExpandedSectionsPerTab)
        assertEquals(showActiveBadgeWhenCollapsed, androidContract.showActiveBadgeWhenCollapsed)
        assertEquals(preserveAcrossTabs, androidContract.preserveExpandedStateAcrossTabSwitches)
        assertEquals(resetOnClose, androidContract.resetExpandedStateOnSheetClose)

        assertEquals(
            "Build Studio contract tab count must match declutter-contracts.v1.json",
            contractTabs.size,
            androidContract.tabs.size,
        )

        val defaultState = BuildStudioSectionState()
        contractTabs.forEachIndexed { tabIndex, tabElement ->
            val tabJson = tabElement.jsonObject
            val androidTab = androidContract.tabs[tabIndex]
            val tabId = tabJson.getValue("id").jsonPrimitive.content
            val tabLabel = tabJson.getValue("label").jsonPrimitive.content
            val defaultExpandedSectionId = tabJson.getValue("defaultExpandedSectionId").let {
                if (it is JsonNull) null else it.jsonPrimitive.contentOrNull
            }
            val sectionsJson = tabJson.getValue("sections").jsonArray

            assertEquals("Tab[$tabIndex].id mismatch", tabId, androidTab.id)
            assertEquals("Tab[$tabIndex].label mismatch", tabLabel, androidTab.label)
            assertEquals(
                "Tab '$tabId' defaultExpandedSectionId mismatch",
                defaultExpandedSectionId,
                androidTab.defaultExpandedSectionId,
            )
            assertEquals(
                "Tab '$tabId' section count mismatch",
                sectionsJson.size,
                androidTab.sections.size,
            )

            var expandedCount = 0
            sectionsJson.forEachIndexed { sectionIndex, sectionElement ->
                val secJson = sectionElement.jsonObject
                val androidSec = androidTab.sections[sectionIndex]
                val secId = secJson.getValue("id").jsonPrimitive.content
                val secLabel = secJson.getValue("label").jsonPrimitive.content
                val defaultExpanded = secJson.getValue("defaultExpanded").jsonPrimitive.boolean
                val activeBadgeRule = secJson.getValue("activeBadgeRule").jsonPrimitive.content

                assertEquals("Tab '$tabId' section[$sectionIndex].id mismatch", secId, androidSec.id)
                assertEquals("Section '$secId' label mismatch", secLabel, androidSec.label)
                assertEquals("Section '$secId' defaultExpanded mismatch", defaultExpanded, androidSec.defaultExpanded)
                assertEquals("Section '$secId' activeBadgeRule mismatch", activeBadgeRule, androidSec.activeBadgeRule)
                assertEquals(
                    "BuildStudioSectionState default expansion for '$secId' must match contract",
                    defaultExpanded,
                    defaultState.isExpanded(secId),
                )
                if (defaultExpanded) expandedCount += 1
            }
            assertTrue(
                "Tab '$tabId' must have at most $maxDefaultExpanded default-expanded section",
                expandedCount <= maxDefaultExpanded,
            )
        }
    }

    @Test
    fun appearanceEditorsParityMatchesContract() {
        val cfg = loadContract().getValue("appearanceEditors").jsonObject
        val defaultExpanded = cfg.getValue("defaultExpandedSections").jsonArray.map { it.jsonPrimitive.content }
        val defaultCollapsed = cfg.getValue("defaultCollapsedSections").jsonArray.map { it.jsonPrimitive.content }
        val hoverHeightWhenZero = cfg.getValue("hoverHeightExpandedByDefaultWhenZero").jsonPrimitive.boolean
        val autoExpandOnSearch = cfg.getValue("autoExpandOnSearchQuery").jsonPrimitive.boolean
        val manualOverridesSearch = cfg.getValue("manualToggleOverridesSearchAutoExpand").jsonPrimitive.boolean
        val bodyShapePrimary = cfg.getValue("bodyShapePrimaryHeaderActions").jsonArray.map { it.jsonPrimitive.content }
        val bodyShapeOverflow = cfg.getValue("bodyShapeOverflowActions").jsonArray.map { it.jsonPrimitive.content }
        val outfitsPrimary = cfg.getValue("outfitsInspectorPrimaryActions").jsonArray.map { it.jsonPrimitive.content }
        val outfitsOverflow = cfg.getValue("outfitsInspectorOverflowActions").jsonArray.map { it.jsonPrimitive.content }
        val showCountBadges = cfg.getValue("showCountBadges").jsonPrimitive.boolean
        val showModifiedBadges = cfg.getValue("showModifiedBadges").jsonPrimitive.boolean

        assertEquals(defaultExpanded, AppearanceEditorsDeclutterLogic.DEFAULT_EXPANDED_SECTIONS)
        assertEquals(defaultCollapsed, AppearanceEditorsDeclutterLogic.DEFAULT_COLLAPSED_SECTIONS)
        assertEquals(
            "hoverHeightWhenZero default expansion must match contract",
            hoverHeightWhenZero,
            AppearanceEditorsDeclutterLogic.isAppearanceSectionExpanded(
                sectionId = AppearanceEditorsDeclutterLogic.SECTION_HOVER_HEIGHT,
                hoverHeightMeters = 0f,
            ),
        )
        assertTrue(
            "Non-zero hover height must default expanded",
            AppearanceEditorsDeclutterLogic.isAppearanceSectionExpanded(
                sectionId = AppearanceEditorsDeclutterLogic.SECTION_HOVER_HEIGHT,
                hoverHeightMeters = 0.05f,
            ),
        )

        assertTrue(
            "wornBody must default expanded per contract",
            AppearanceEditorsDeclutterLogic.isOutfitsWornGroupDefaultExpanded(
                AppearanceEditorsDeclutterLogic.SECTION_WORN_BODY,
            ),
        )
        assertTrue(
            "wornClothing must default expanded per contract",
            AppearanceEditorsDeclutterLogic.isOutfitsWornGroupDefaultExpanded(
                AppearanceEditorsDeclutterLogic.SECTION_WORN_CLOTHING,
            ),
        )
        assertFalse(
            "wornAttachments must default collapsed per contract",
            AppearanceEditorsDeclutterLogic.isOutfitsWornGroupDefaultExpanded(
                AppearanceEditorsDeclutterLogic.SECTION_WORN_ATTACHMENTS,
            ),
        )

        assertEquals(
            "Search query with matching results must match autoExpandOnSearchQuery",
            autoExpandOnSearch,
            AppearanceEditorsDeclutterLogic.isAppearanceSectionExpanded(
                sectionId = AppearanceEditorsDeclutterLogic.SECTION_WORN_ATTACHMENTS,
                hasMatchingSearchResults = true,
                searchQuery = "hud",
            ),
        )
        if (manualOverridesSearch) {
            assertFalse(
                "Manual collapse must override search auto-expand",
                AppearanceEditorsDeclutterLogic.isAppearanceSectionExpanded(
                    sectionId = AppearanceEditorsDeclutterLogic.SECTION_WORN_ATTACHMENTS,
                    hasMatchingSearchResults = true,
                    searchQuery = "hud",
                    manualOverrides = mapOf(AppearanceEditorsDeclutterLogic.SECTION_WORN_ATTACHMENTS to false),
                ),
            )
        }

        val bodyShapeActions = AppearanceEditorsDeclutterLogic.bodyShapeHeaderActions()
        assertEquals(bodyShapePrimary, bodyShapeActions.primary)
        assertEquals(bodyShapeOverflow, bodyShapeActions.overflow)

        val outfitsActions = AppearanceEditorsDeclutterLogic.outfitsInspectorActions()
        assertEquals(outfitsPrimary, outfitsActions.primary)
        assertEquals(outfitsOverflow, outfitsActions.overflow)

        assertTrue("Contract expects showCountBadges == true", showCountBadges)
        assertTrue("Contract expects showModifiedBadges == true", showModifiedBadges)
    }

    @Test
    fun profileQuickActionsParityMatchesContract() {
        val cfg = loadContract().getValue("profileQuickActions").jsonObject
        val maxPrimary = cfg.getValue("maxPrimaryResidentActions").jsonPrimitive.int
        val visiblePrimary = cfg.getValue("visiblePrimaryActions").jsonArray.map { it.jsonPrimitive.content }
        val visibleChrome = cfg.getValue("visibleChromeActions").jsonArray.map { it.jsonPrimitive.content }
        val overflowActions = cfg.getValue("overflowActions").jsonArray.map { it.jsonPrimitive.content }
        val overflowModeration = cfg.getValue("overflowModerationActions").jsonArray.map { it.jsonPrimitive.content }
        val moderationInOverflow = cfg.getValue("moderationInOverflowMenu").jsonPrimitive.boolean

        assertEquals(maxPrimary, PROFILE_QUICK_ACTIONS_MAX_PRIMARY)
        assertEquals(visiblePrimary, PROFILE_QUICK_ACTIONS_VISIBLE_PRIMARY)
        assertEquals(visibleChrome, PROFILE_QUICK_ACTIONS_VISIBLE_CHROME)
        assertEquals(overflowActions, PROFILE_QUICK_ACTIONS_OVERFLOW_ACTIONS)
        assertEquals(overflowModeration, PROFILE_QUICK_ACTIONS_MODERATION_OVERFLOW)
        assertTrue("Contract expects moderationInOverflowMenu == true", moderationInOverflow)
        assertTrue(
            "Visible primary actions must not exceed maxPrimaryResidentActions",
            PROFILE_QUICK_ACTIONS_VISIBLE_PRIMARY.size <= PROFILE_QUICK_ACTIONS_MAX_PRIMARY,
        )
    }

    @Test
    fun friendDetailSheetParityMatchesContract() {
        val cfg = loadContract().getValue("friendDetailSheet").jsonObject
        val defaultExpanded = cfg.getValue("defaultExpandedSections").jsonArray.map { it.jsonPrimitive.content }
        val defaultCollapsed = cfg.getValue("defaultCollapsedSections").jsonArray.map { it.jsonPrimitive.content }
        val dangerSections = cfg.getValue("dangerSections").jsonArray.map { it.jsonPrimitive.content }
        val dangerDefaultCollapsed = cfg.getValue("dangerSectionsDefaultCollapsed").jsonPrimitive.boolean
        val showCountBadges = cfg.getValue("showCountBadges").jsonPrimitive.boolean
        val showActiveBadges = cfg.getValue("showActiveBadges").jsonPrimitive.boolean

        assertEquals(defaultExpanded, FRIEND_DETAIL_DEFAULT_EXPANDED_SECTIONS)
        assertEquals(defaultCollapsed, FRIEND_DETAIL_DEFAULT_COLLAPSED_SECTIONS)
        assertEquals(dangerSections, FRIEND_DETAIL_DANGER_SECTIONS)
        assertTrue("Contract expects dangerSectionsDefaultCollapsed == true", dangerDefaultCollapsed)
        assertTrue("Contract expects showCountBadges == true", showCountBadges)
        assertTrue("Contract expects showActiveBadges == true", showActiveBadges)

        defaultExpanded.forEach { sectionId ->
            assertTrue(
                "Expected $sectionId to default expanded",
                isFriendDetailSectionDefaultExpanded(sectionId),
            )
        }
        defaultCollapsed.forEach { sectionId ->
            assertFalse(
                "Expected $sectionId to default collapsed",
                isFriendDetailSectionDefaultExpanded(sectionId),
            )
        }
        dangerSections.forEach { sectionId ->
            assertTrue(
                "Expected $sectionId to be marked danger",
                isFriendDetailDangerSection(sectionId),
            )
            assertFalse(
                "Danger section $sectionId must default collapsed",
                isFriendDetailSectionDefaultExpanded(sectionId),
            )
        }
    }

    @Test
    fun groupNotificationRulesParityMatchesContract() {
        val cfg = loadContract().getValue("groupNotificationRules").jsonObject
        val defaultExpanded = cfg.getValue("defaultExpandedSections").jsonArray.map { it.jsonPrimitive.content }
        val defaultCollapsed = cfg.getValue("defaultCollapsedSections").jsonArray.map { it.jsonPrimitive.content }
        val showScheduleSummary = cfg.getValue("showScheduleSummaryWhenCollapsed").jsonPrimitive.boolean
        val showKeywordCountBadges = cfg.getValue("showKeywordCountBadgesWhenCollapsed").jsonPrimitive.boolean

        assertEquals(defaultExpanded, GROUP_NOTIF_RULES_DEFAULT_EXPANDED_SECTIONS)
        assertEquals(defaultCollapsed, GROUP_NOTIF_RULES_DEFAULT_COLLAPSED_SECTIONS)
        assertTrue("Contract expects showScheduleSummaryWhenCollapsed == true", showScheduleSummary)
        assertTrue("Contract expects showKeywordCountBadgesWhenCollapsed == true", showKeywordCountBadges)

        defaultExpanded.forEach { sectionId ->
            assertTrue(
                "Expected $sectionId to default expanded",
                isGroupNotificationRuleSectionDefaultExpanded(sectionId),
            )
        }
        defaultCollapsed.forEach { sectionId ->
            assertFalse(
                "Expected $sectionId to default collapsed",
                isGroupNotificationRuleSectionDefaultExpanded(sectionId),
            )
        }
    }

    @Test
    fun eventDetailDialogParityMatchesContract() {
        val cfg = loadContract().getValue("eventDetailDialog").jsonObject
        val singlePrimaryFooterRow = cfg.getValue("singlePrimaryFooterRow").jsonPrimitive.boolean
        val maxPrimary = cfg.getValue("maxPrimaryFooterActions").jsonPrimitive.int
        val primaryActions = cfg.getValue("primaryFooterActions").jsonArray.map { it.jsonPrimitive.content }
        val overflowActions = cfg.getValue("overflowMenuActions").jsonArray.map { it.jsonPrimitive.content }

        assertTrue("Contract expects singlePrimaryFooterRow == true", singlePrimaryFooterRow)
        assertEquals(maxPrimary, EVENT_DETAIL_DIALOG_MAX_PRIMARY_FOOTER_ACTIONS)
        assertEquals(primaryActions, EVENT_DETAIL_DIALOG_PRIMARY_FOOTER_ACTIONS)
        assertEquals(overflowActions, EVENT_DETAIL_DIALOG_OVERFLOW_ACTIONS)
        assertTrue(
            "Primary footer actions must not exceed maxPrimaryFooterActions",
            EVENT_DETAIL_DIALOG_PRIMARY_FOOTER_ACTIONS.size <= EVENT_DETAIL_DIALOG_MAX_PRIMARY_FOOTER_ACTIONS,
        )
    }

    @Test
    fun merchantReplyTemplatesParityMatchesContract() {
        val cfg = loadContract().getValue("merchantReplyTemplates").jsonObject
        val maxInline = cfg.getValue("maxInlineRowActionButtons").jsonPrimitive.int
        val trigger = cfg.getValue("rowActionTrigger").jsonPrimitive.content
        val overflowActions = cfg.getValue("overflowMenuActions").jsonArray.map { it.jsonPrimitive.content }
        val minTouchTargetDp = cfg.getValue("minTouchTargetDp").jsonPrimitive.int

        assertEquals(maxInline, MERCHANT_REPLY_TEMPLATE_MAX_INLINE_ACTIONS)
        assertEquals(trigger, MERCHANT_REPLY_TEMPLATE_ROW_ACTION_TRIGGER)
        assertEquals(overflowActions, MERCHANT_REPLY_TEMPLATE_OVERFLOW_ACTIONS)
        assertEquals(minTouchTargetDp, MERCHANT_REPLY_TEMPLATE_MIN_TOUCH_TARGET_DP)
    }

    @Test
    fun quickPrefsGatingParityMatchesContract() {
        val cfg = loadContract().getValue("quickPrefsGating").jsonObject
        val contractDevKeys = cfg.getValue("developerOnlyPrefKeys").jsonArray.map { it.jsonPrimitive.content }
        val hideWhenOff = cfg.getValue("hideDeveloperOnlyWhenDeveloperModeOff").jsonPrimitive.boolean
        val preserveWhenEnabled = cfg.getValue("preserveDeveloperToolsWhenEnabled").jsonPrimitive.boolean

        assertEquals(
            "QuickPrefsCatalog.developerOnlyPrefKeys must match declutter-contracts.v1.json",
            contractDevKeys,
            QuickPrefsCatalog.developerOnlyPrefKeys,
        )
        assertTrue("Contract expects hideDeveloperOnlyWhenDeveloperModeOff == true", hideWhenOff)
        assertTrue("Contract expects preserveDeveloperToolsWhenEnabled == true", preserveWhenEnabled)

        val visibleWhenOffKeys = QuickPrefsCatalog.visibleEntries(developerModeEnabled = false).map { it.prefKey }.toSet()
        val visibleWhenOnKeys = QuickPrefsCatalog.visibleEntries(developerModeEnabled = true).map { it.prefKey }.toSet()
        val sampleStandardKey = "show_chat_bubbles"
        assertTrue("Standard key $sampleStandardKey must stay visible when developer mode is off", sampleStandardKey in visibleWhenOffKeys)

        contractDevKeys.forEach { key ->
            val entry = QuickPrefsCatalog.findByPrefKey(key)
            assertNotNull("QuickPrefsCatalog must contain developer key $key", entry)
            assertTrue("$key must be marked developerOnly", entry!!.developerOnly)
            assertFalse(
                "$key must be hidden when developer mode is off",
                QuickPrefsCatalog.isVisible(entry, developerModeEnabled = false),
            )
            assertFalse("$key must be excluded from visibleEntries(false)", key in visibleWhenOffKeys)
            assertTrue(
                "$key must be visible when developer mode is enabled",
                QuickPrefsCatalog.isVisible(entry, developerModeEnabled = true),
            )
            assertTrue("$key must be included in visibleEntries(true)", key in visibleWhenOnKeys)
        }

        val persistedPins = listOf(QuickPrefsPinnedControl(id = "pin_std", prefKey = sampleStandardKey)) +
            contractDevKeys.map { key -> QuickPrefsPinnedControl(id = "pin_$key", prefKey = key) }
        val visiblePinsOff = QuickPrefsCatalog.visiblePinnedControls(
            pinnedControls = persistedPins,
            developerModeEnabled = false,
        ).map { (pinned, _) -> pinned.prefKey }
        assertEquals(listOf(sampleStandardKey), visiblePinsOff)

        val visiblePinsOn = QuickPrefsCatalog.visiblePinnedControls(
            pinnedControls = persistedPins,
            developerModeEnabled = true,
        ).map { (pinned, _) -> pinned.prefKey }
        assertEquals(listOf(sampleStandardKey) + contractDevKeys, visiblePinsOn)
    }

    @Test
    fun vehicleHudParityMatchesContract() {
        val cfg = loadContract().getValue("vehicleHud").jsonObject
        val wrappingActionRows = cfg.getValue("wrappingActionRows").jsonArray.map { it.jsonPrimitive.content }
        val minTouchTargetDp = cfg.getValue("minTouchTargetDp").jsonPrimitive.int
        val compactMinWidthDp = cfg.getValue("compactMinWidthDp").jsonPrimitive.int
        val compactMaxWidthDp = cfg.getValue("compactMaxWidthDp").jsonPrimitive.int

        assertEquals(wrappingActionRows, VEHICLE_HUD_WRAPPING_ACTION_ROWS)
        assertEquals(minTouchTargetDp, VEHICLE_HUD_MIN_TOUCH_TARGET.value.toInt())
        assertEquals(minTouchTargetDp, HUD_MIN_TOUCH_TARGET.value.toInt())
        assertEquals(compactMinWidthDp, VEHICLE_HUD_COMPACT_MIN_WIDTH_DP)
        assertEquals(compactMaxWidthDp, VEHICLE_HUD_COMPACT_MAX_WIDTH_DP)
    }

    @Test
    fun soundControlsParityMatchesContract() {
        val cfg = loadContract().getValue("soundControls").jsonObject
        val defaultExpanded = cfg.getValue("defaultExpandedSections").jsonArray.map { it.jsonPrimitive.content }
        val defaultCollapsed = cfg.getValue("defaultCollapsedSections").jsonArray.map { it.jsonPrimitive.content }
        val showActiveOverrideBadges = cfg.getValue("showActiveOverrideBadges").jsonPrimitive.boolean
        val uiSoundEventCardsUseAccordionSemantics =
            cfg.getValue("uiSoundEventCardsUseAccordionSemantics").jsonPrimitive.boolean

        assertEquals(defaultExpanded, SoundControlsSectionIds.DEFAULT_EXPANDED_SECTIONS.toList())
        assertEquals(defaultCollapsed, SoundControlsSectionIds.DEFAULT_COLLAPSED_SECTIONS.toList())
        assertEquals(showActiveOverrideBadges, SoundControlsSectionIds.SHOW_ACTIVE_OVERRIDE_BADGES)
        assertEquals(
            uiSoundEventCardsUseAccordionSemantics,
            SoundControlsSectionIds.UI_SOUND_EVENT_CARDS_USE_ACCORDION_SEMANTICS,
        )
        assertTrue("Contract expects showActiveOverrideBadges == true", showActiveOverrideBadges)
        assertTrue(
            "Contract expects uiSoundEventCardsUseAccordionSemantics == true",
            uiSoundEventCardsUseAccordionSemantics,
        )

        defaultExpanded.forEach { sectionId ->
            assertTrue(
                "Expected $sectionId to default expanded per soundControls contract",
                isSoundControlsSectionDefaultExpanded(sectionId),
            )
        }
        defaultCollapsed.forEach { sectionId ->
            assertFalse(
                "Expected $sectionId to default collapsed per soundControls contract",
                isSoundControlsSectionDefaultExpanded(sectionId),
            )
        }
    }

    @Test
    fun worldAoParityMatchesContract() {
        val cfg = loadContract().getValue("worldAo").jsonObject
        val alwaysVisible = cfg.getValue("alwaysVisibleSections").jsonArray.map { it.jsonPrimitive.content }
        val defaultCollapsed = cfg.getValue("defaultCollapsedSections").jsonArray.map { it.jsonPrimitive.content }
        val showActiveOverrideBadges = cfg.getValue("showActiveOverrideBadges").jsonPrimitive.boolean

        assertEquals(alwaysVisible, WorldAoSectionIds.ALWAYS_VISIBLE_SECTIONS.toList())
        assertEquals(defaultCollapsed, WorldAoSectionIds.DEFAULT_COLLAPSED_SECTIONS.toList())
        assertEquals(showActiveOverrideBadges, WorldAoSectionIds.SHOW_ACTIVE_OVERRIDE_BADGES)
        assertTrue("Contract expects showActiveOverrideBadges == true", showActiveOverrideBadges)

        alwaysVisible.forEach { sectionId ->
            assertTrue(
                "Expected $sectionId to default expanded per worldAo contract",
                isWorldAoSectionDefaultExpanded(sectionId),
            )
        }
        defaultCollapsed.forEach { sectionId ->
            assertFalse(
                "Expected $sectionId to default collapsed per worldAo contract",
                isWorldAoSectionDefaultExpanded(sectionId),
            )
        }
    }

    @Test
    fun routinesAndRulesParityMatchesContract() {
        val cfg = loadContract().getValue("routinesAndRules").jsonObject
        val defaultExpanded = cfg.getValue("defaultExpandedSections").jsonArray.map { it.jsonPrimitive.content }
        val defaultCollapsed = cfg.getValue("defaultCollapsedSections").jsonArray.map { it.jsonPrimitive.content }
        val showActiveOverrideBadges = cfg.getValue("showActiveOverrideBadges").jsonPrimitive.boolean

        assertEquals(defaultExpanded, RoutinesAndRulesSectionIds.DEFAULT_EXPANDED_SECTIONS.toList())
        assertEquals(defaultCollapsed, RoutinesAndRulesSectionIds.DEFAULT_COLLAPSED_SECTIONS.toList())
        assertEquals(showActiveOverrideBadges, RoutinesAndRulesSectionIds.SHOW_ACTIVE_OVERRIDE_BADGES)
        assertTrue("Contract expects showActiveOverrideBadges == true", showActiveOverrideBadges)

        defaultExpanded.forEach { sectionId ->
            assertTrue(
                "Expected $sectionId to default expanded per routinesAndRules contract",
                isRoutinesAndRulesSectionDefaultExpanded(sectionId),
            )
        }
        defaultCollapsed.forEach { sectionId ->
            assertFalse(
                "Expected $sectionId to default collapsed per routinesAndRules contract",
                isRoutinesAndRulesSectionDefaultExpanded(sectionId),
            )
        }
    }

    @Test
    fun phototoolsSubPanelsParityMatchesContract() {
        val cfg = loadContract().getValue("phototoolsSubPanels").jsonObject
        val defaultExpanded = cfg.getValue("defaultExpandedSections").jsonArray.map { it.jsonPrimitive.content }
        val defaultCollapsed = cfg.getValue("defaultCollapsedSections").jsonArray.map { it.jsonPrimitive.content }
        val showActiveOverrideBadges = cfg.getValue("showActiveOverrideBadges").jsonPrimitive.boolean

        assertEquals(defaultExpanded, PhototoolsSubPanelSectionIds.DEFAULT_EXPANDED_SECTIONS.toList())
        assertEquals(defaultCollapsed, PhototoolsSubPanelSectionIds.DEFAULT_COLLAPSED_SECTIONS.toList())
        assertEquals(showActiveOverrideBadges, PhototoolsSubPanelSectionIds.SHOW_ACTIVE_OVERRIDE_BADGES)
        assertTrue("Contract expects showActiveOverrideBadges == true", showActiveOverrideBadges)

        defaultExpanded.forEach { sectionId ->
            assertTrue(
                "Expected $sectionId to default expanded per phototoolsSubPanels contract",
                isPhototoolsSubPanelSectionDefaultExpanded(sectionId),
            )
        }
        defaultCollapsed.forEach { sectionId ->
            assertFalse(
                "Expected $sectionId to default collapsed per phototoolsSubPanels contract",
                isPhototoolsSubPanelSectionDefaultExpanded(sectionId),
            )
        }
    }

    @Test
    fun inventoryActionSheetParityMatchesContract() {
        val cfg = loadContract().getValue("inventoryActionSheet").jsonObject
        val defaultExpanded = cfg.getValue("defaultExpandedSections").jsonArray.map { it.jsonPrimitive.content }
        val defaultCollapsed = cfg.getValue("defaultCollapsedSections").jsonArray.map { it.jsonPrimitive.content }
        val quickActions = cfg.getValue("quickActions").jsonArray.map { it.jsonPrimitive.content }
        val showCountBadges = cfg.getValue("showCountBadges").jsonPrimitive.boolean
        val omitEmptySections = cfg.getValue("omitEmptySections").jsonPrimitive.boolean
        val separateDestructiveActions = cfg.getValue("separateDestructiveActions").jsonPrimitive.boolean

        assertEquals(defaultExpanded, InventoryActionSheetDeclutterLogic.DEFAULT_EXPANDED_SECTIONS)
        assertEquals(defaultCollapsed, InventoryActionSheetDeclutterLogic.DEFAULT_COLLAPSED_SECTIONS)
        assertEquals(quickActions, InventoryActionSheetDeclutterLogic.QUICK_ACTIONS)
        assertEquals(showCountBadges, InventoryActionSheetDeclutterLogic.SHOW_COUNT_BADGES)
        assertEquals(omitEmptySections, InventoryActionSheetDeclutterLogic.OMIT_EMPTY_SECTIONS)
        assertEquals(separateDestructiveActions, InventoryActionSheetDeclutterLogic.SEPARATE_DESTRUCTIVE_ACTIONS)
        assertTrue("Contract expects showCountBadges == true", showCountBadges)
        assertTrue("Contract expects omitEmptySections == true", omitEmptySections)
        assertTrue("Contract expects separateDestructiveActions == true", separateDestructiveActions)

        defaultExpanded.forEach { sectionId ->
            assertTrue(
                "Expected $sectionId to default expanded per inventoryActionSheet contract",
                InventoryActionSheetDeclutterLogic.isSectionDefaultExpanded(sectionId),
            )
        }
        defaultCollapsed.forEach { sectionId ->
            assertFalse(
                "Expected $sectionId to default collapsed per inventoryActionSheet contract",
                InventoryActionSheetDeclutterLogic.isSectionDefaultExpanded(sectionId),
            )
        }
    }
}
