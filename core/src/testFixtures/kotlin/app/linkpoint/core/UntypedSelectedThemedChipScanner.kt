package app.linkpoint.core

import java.io.File

/**
 * Static scanner preventing production UI code from introducing new `ThemedChip(selected = ...)`
 * calls that omit an explicit `role` parameter.
 *
 * Single-select pickers should use `ThemedRadioChipGroup` / `ThemedRadioChipStrip` /
 * `ThemedRadioChipRow` / `ThemedRadioChipLazyRow` + `RadioChip`, independent toggles should use
 * `ThemedToggleChip`, and stateless actions should use `ThemedActionChip`.
 */
object UntypedSelectedThemedChipScanner {

    private val THEMED_CHIP_CALL_REGEX = Regex("""\bThemedChip\s*\(""")
    private val CHIP_SELECTED_ARG_REGEX = Regex("""\bselected\s*=""")
    private val CHIP_SELECTED_NULL_ARG_REGEX = Regex("""\bselected\s*=\s*null\b""")
    private val CHIP_ROLE_ARG_REGEX = Regex("""\brole\s*=""")

    private val COMPONENT_FILES = setOf(
        "components/ThemedChipOverloads.kt",
        "components/ThemedRadioAndToggleChipPrimitives.kt",
        "components/ThemedSelectionControls.kt",
        "components/ThemedSingleSelectChipGroup.kt",
    )

    /**
     * Frozen shrinking baseline for legacy UI files calling `ThemedChip(selected = ...)` without
     * an explicit `role` parameter. Do not add new files here; use `ThemedRadioChipGroup`,
     * `ThemedRadioChipStrip`, `ThemedRadioChipRow`, `ThemedRadioChipLazyRow`,
     * `ThemedToggleChip`, or pass an explicit `role` (`Role.RadioButton` / `Role.Checkbox`).
     */
    val UNTYPED_SELECTED_THEMED_CHIP_ALLOWLIST: Set<String> = setOf(
        "AdaptiveNonWorldSplitHost.kt",
        "AlphaBodyMapSheet.kt",
        "AppearanceEditorTab.kt",
        "AreaSearchFilterSheet.kt",
        "AreaSearchFilterStrip.kt",
        "AssetBlacklistScreen.kt",
        "AttachmentFitterStudioSheet.kt",
        "AvatarComplexityComponents.kt",
        "AvatarRenderSettingsScreen.kt",
        "BatteryThresholdEditor.kt",
        "BlockedListScreen.kt",
        "BomLayerManagerTab.kt",
        "BuildStudioContentsPreflightSection.kt",
        "BuildStudioControlRows.kt",
        "BuildStudioGridControls.kt",
        "BuildStudioInteractionActionCards.kt",
        "BuildStudioInteractionComposerSheet.kt",
        "BuildStudioLinksetOutliner.kt",
        "BuildStudioMaterialSwatchTray.kt",
        "BuildStudioMediaSection.kt",
        "BuildStudioScriptRecompileSheet.kt",
        "BuildStudioSheet.kt",
        "BuildStudioSitTargetTab.kt",
        "CacheSettingsSection.kt",
        "CalendarScreen.kt",
        "CameraTextureCaptureDialog.kt",
        "ChatComposerAssistUi.kt",
        "ChatIntelligenceUi.kt",
        "ChatTranslationSettingsSection.kt",
        "CombatSettingsDialog.kt",
        "ControllerMappingDiagram.kt",
        "ControlsSettingsScreen.kt",
        "CrowdThresholdEditor.kt",
        "DebugSettingsScreen.kt",
        "DestinationScreens.kt",
        "DeveloperSettingsScreen.kt",
        "EepCameraLightingCaptureDialog.kt",
        "EstateAdminTabs.kt",
        "EstatePathfindingTab.kt",
        "EstateTerrainTab.kt",
        "ExperiencesScreen.kt",
        "FavoriteWearablesTab.kt",
        "FriendOrContactSetEditor.kt",
        "GesturesScreen.kt",
        "GraphicsSettingsTabs.kt",
        "GridSearchFiltersSection.kt",
        "GroupBulkTriageComponents.kt",
        "GroupDetailItems.kt",
        "GroupListSortFilter.kt",
        "GroupRoleAndBanDialogs.kt",
        "GroupsNoticesDigestSubView.kt",
        "GroupsRolesSubView.kt",
        "GroupsTitlesSubView.kt",
        "Hud2dSnapGridOverlay.kt",
        "HudOverlayLayoutControls.kt",
        "HudPrecisionLoupeOverlay.kt",
        "HudToolbarToyboxSheet.kt",
        "InspectAvatarAttachmentsSheet.kt",
        "InventoryAssetPickerSheet.kt",
        "InventoryBulkPermissionsSheet.kt",
        "InventoryDialogs.kt",
        "InventoryFilterSheet.kt",
        "InventoryGiftBundleComposerSheet.kt",
        "InventoryHeaderAndBreadcrumbs.kt",
        "InventoryLinkManagerTabs.kt",
        "InventoryMediaPreviewSheet.kt",
        "InventorySearchScopeChipStrip.kt",
        "InventorySharePickerSheet.kt",
        "LandExperiencesPanel.kt",
        "LandWatchdogLeaseEditors.kt",
        "LindenBudgetAnalyticsUi.kt",
        "LocalMeshManagerSheet.kt",
        "LocalTextureSketchpadDialog.kt",
        "LslPreprocessorEditorUi.kt",
        "LslScriptEditorDialog.kt",
        "LslScriptEditorExperienceStrip.kt",
        "LslScriptEditorToolbars.kt",
        "LslScriptRevisionHistorySheet.kt",
        "MarketplaceListingsView.kt",
        "MaterialEditorCards.kt",
        "McpControlCenterScreen.kt",
        "MediaFilterDialogs.kt",
        "MyEnvironmentsPickerSheet.kt",
        "OfflineBuildStudioContentEditors.kt",
        "OfflineBuildStudioInspectorPane.kt",
        "OfflineBuildStudioInspectorToolbars.kt",
        "OfflineBuildViewportControls.kt",
        "OfflineGridCards.kt",
        "OfflineInventoryTab.kt",
        "OfflineOutboxUi.kt",
        "OfflineStudioOutboxQueueDialog.kt",
        "OutboundEventBridgeSection.kt",
        "OutfitBomDialogs.kt",
        "OutfitsStartersSubView.kt",
        "OutfitsWornSubView.kt",
        "ParcelAdminTabs.kt",
        "ParcelBanDurationDialog.kt",
        "PeopleRadarPlotCanvas.kt",
        "PeopleRadarTab.kt",
        "PerformanceDeckScreen.kt",
        "PhototoolsCameraTab.kt",
        "PhototoolsEnvironmentTab.kt",
        "PhototoolsLookTab.kt",
        "PhototoolsScenePresetsStrip.kt",
        "PhototoolsSnapshotAndVideoSections.kt",
        "PhototoolsStudioLightRig.kt",
        "PipBoyInventoryCommandBar.kt",
        "PipBoyInventoryRowsAndControls.kt",
        "PoserDrawer.kt",
        "PoserTargetAvatarPickerSection.kt",
        "PostGroupNoticeDialogContent.kt",
        "PostUnpackTriageSheet.kt",
        "ProfileInventoryTexturePicker.kt",
        "QuickPrefsDrawer.kt",
        "QuickPrefsEditMode.kt",
        "RecentPeopleScreen.kt",
        "RoutineBuilderUi.kt",
        "RoutineOutboundStepEditors.kt",
        "RoutineStudioDryRunAndRecipeUi.kt",
        "RoutinesAndRulesScreen.kt",
        "ScheduleWindowEditor.kt",
        "ScriptDebugConsoleSheet.kt",
        "SettingsFilterBar.kt",
        "SharedMediaSheet.kt",
        "ShoppingWishlistDrawer.kt",
        "SnapshotPreviewOutfitCreditsSection.kt",
        "SnapshotPreviewSections.kt",
        "SocialAndRlvaUi.kt",
        "SoundRadarOverlay.kt",
        "SoundSpatialAndExplorerSections.kt",
        "SpatialPinSheets.kt",
        "TeleportScreen.kt",
        "TerrainSculptStudio.kt",
        "TextureConsoleSheet.kt",
        "TransactionsComponents.kt",
        "ViewerUriActionSheets.kt",
        "VirtualTourComposerModal.kt",
        "VoiceActionCoordinator.kt",
        "VoiceControlsSheet.kt",
        "WardrobeLayerPickerSheet.kt",
        "WorldActionAvatarComplexitySection.kt",
        "WorldActionObjectDangerModerationSection.kt",
        "WorldAoDrawer.kt",
        "WorldGesturesSoundboardUi.kt",
        "WorldMapLandmarksPanel.kt",
        "WorldTouchCockpitDriveDeck.kt",
        "components/AccessibleEntityStatusControls.kt",
        "components/BuyLindenSheet.kt",
        "lens/VisualLensSheet.kt",
        "poser/PoseCaptureDialog.kt",
        "poser/PoserPublishDialog.kt",
        "poser/PoserSilhouettePickerSection.kt",
    )

    fun loadUiSources(repoRoot: File = KotlinPackageSourceLookup.findRepoRoot()): Map<String, String> {
        val uiSources = linkedMapOf<String, String>()
        for (module in KotlinPackageSourceLookup.androidModules(repoRoot)) {
            val uiRoot = File(repoRoot, "$module/src/main/kotlin/app/linkpoint/viewer/ui")
            if (!uiRoot.isDirectory) continue
            uiRoot.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .forEach { file ->
                    val relPath = file.relativeTo(uiRoot).invariantSeparatorsPath
                    uiSources[relPath] = file.readText()
                }
        }
        return uiSources
    }

    fun hasUntypedSelectedThemedChipCall(source: String): Boolean {
        val clean = stripKotlinComments(source)
        return THEMED_CHIP_CALL_REGEX.findAll(clean).any { match ->
            val openParen = match.range.last
            var depth = 0
            var closeParen = -1
            var i = openParen
            while (i < clean.length) {
                when (clean[i]) {
                    '(' -> depth++

                    ')' -> {
                        depth--
                        if (depth == 0) {
                            closeParen = i
                            break
                        }
                    }
                }
                i++
            }
            if (closeParen < 0) return@any false
            val args = clean.substring(openParen, closeParen + 1)
            CHIP_SELECTED_ARG_REGEX.containsMatchIn(args) &&
                !CHIP_SELECTED_NULL_ARG_REGEX.containsMatchIn(args) &&
                !CHIP_ROLE_ARG_REGEX.containsMatchIn(args)
        }
    }

    fun findUnapprovedFiles(
        uiSources: Map<String, String>,
        allowlist: Set<String> = UNTYPED_SELECTED_THEMED_CHIP_ALLOWLIST,
    ): List<String> = uiSources.entries
        .sortedBy { it.key }
        .filter { (relPath, source) ->
            relPath !in COMPONENT_FILES &&
                relPath !in allowlist &&
                hasUntypedSelectedThemedChipCall(source)
        }
        .map { it.key }

    fun findStaleAllowlistEntries(
        uiSources: Map<String, String>,
        allowlist: Set<String> = UNTYPED_SELECTED_THEMED_CHIP_ALLOWLIST,
    ): List<String> = allowlist
        .sorted()
        .filter { relPath ->
            val source = uiSources[relPath]
            source == null || !hasUntypedSelectedThemedChipCall(source)
        }

    private fun stripKotlinComments(source: String): String {
        val out = StringBuilder(source.length)
        var i = 0
        var inString = false
        while (i < source.length) {
            val c = source[i]
            if (inString) {
                out.append(c)
                if (c == '\\' && i + 1 < source.length) {
                    out.append(source[i + 1])
                    i += 2
                    continue
                }
                if (c == '"') inString = false
                i++
                continue
            }
            if (c == '"') {
                inString = true
                out.append(c)
                i++
            } else if (c == '/' && i + 1 < source.length && source[i + 1] == '/') {
                i += 2
                while (i < source.length && source[i] != '\n') i++
            } else if (c == '/' && i + 1 < source.length && source[i + 1] == '*') {
                i += 2
                while (i + 1 < source.length && !(source[i] == '*' && source[i + 1] == '/')) i++
                i = (i + 2).coerceAtMost(source.length)
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }
}
