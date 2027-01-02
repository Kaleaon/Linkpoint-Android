package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.UiSourceRootManifest
import app.linkpoint.core.model.CombatLogEventKind
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.viewer.R
import app.linkpoint.viewer.host.AppViewerUiNamedResources
import app.linkpoint.viewer.resolveLocaleCatalogFile
import app.linkpoint.viewer.ui.poser.POSER_EMOTE_OPTIONS
import app.linkpoint.viewer.world.labelRes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

class UiLocalizationCoveragePart4Test : UiLocalizationCoverageTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun fiveLocalizedSurfacesAndPoserEmoteOptionsHaveFullTier1CatalogCoverage() {
        assertEquals(
            "POSER_EMOTE_OPTIONS must expose all 10 classic emote fallback options",
            10,
            POSER_EMOTE_OPTIONS.size,
        )
        assertTrue(
            "Every POSER_EMOTE_OPTIONS entry must use a valid non-zero @StringRes",
            POSER_EMOTE_OPTIONS.all { it.labelRes != 0 },
        )
        assertEquals(
            "Every POSER_EMOTE_OPTIONS entry must map to a distinct @StringRes",
            POSER_EMOTE_OPTIONS.size,
            POSER_EMOTE_OPTIONS.map { it.labelRes }.toSet().size,
        )

        val positionalBadgeHits = findWrapperAndAccessibilityHardcodedLiterals(
            """SettingsAccentBadge("Perf Overlay: ON", cs.tertiary)""",
        )
        assertTrue(
            "Positional SettingsAccentBadge hardcoded literal must be flagged, got $positionalBadgeHits",
            positionalBadgeHits["SettingsAccentBadge"].orEmpty().isNotEmpty(),
        )

        val requiredSurfaceKeys = mapOf(
            "strings_settings.xml" to listOf(
                "settings_controls_capture_slot_primary",
                "settings_controls_capture_slot_alt",
                "settings_controls_capture_action_keyboard",
                "settings_controls_capture_action_controller",
                "settings_controls_capture_keyboard_prompt",
                "settings_controls_capture_gamepad_prompt",
                "settings_developer_badge_3d_hud_on",
                "settings_developer_badge_3d_hud_off",
                "settings_developer_badge_file_log_export_on",
                "settings_developer_badge_file_log_export_off",
                "settings_developer_badge_perf_overlay_on",
                "settings_developer_badge_perf_overlay_off",
                "settings_developer_badge_keypad_hardware_on",
                "settings_developer_badge_keypad_preview_on",
                "settings_developer_badge_keypad_preview_off",
                "settings_outfits_appearance_shape_matches_heading",
                "settings_outfits_appearance_wearable_copy_name",
            ),
            "strings_social.xml" to listOf(
                "social_group_notice_meta_from",
                "social_group_notice_meta_group_and_from",
                "social_info_group_notice_fallback",
            ),
            "strings_world.xml" to listOf(
                "world_poser_publish_emote_none",
                "world_poser_publish_emote_smile",
                "world_poser_publish_emote_tooth_smile",
                "world_poser_publish_emote_laugh",
                "world_poser_publish_emote_frown",
                "world_poser_publish_emote_surprise",
                "world_poser_publish_emote_wink",
                "world_poser_publish_emote_sad",
                "world_poser_publish_emote_anger",
                "world_poser_publish_emote_kiss",
            ),
        )

        val resDir = resolveAppFile("src/main/res")
        val allLocaleDirs = listOf(
            "values",
            "values-ar",
            "values-de",
            "values-es",
            "values-fr",
            "values-it",
            "values-ja",
            "values-ko",
            "values-pt-rBR",
            "values-ru",
            "values-zh-rCN",
        )
        val factory = DocumentBuilderFactory.newInstance()
        val missing = mutableListOf<String>()
        for (dirName in allLocaleDirs) {
            for ((xmlName, expectedKeys) in requiredSurfaceKeys) {
                val xmlFile = resolveLocaleCatalogFile(resDir, dirName, xmlName)
                assertTrue("Missing XML catalog ${xmlFile.path}", xmlFile.isFile)
                val doc = factory.newDocumentBuilder().parse(xmlFile)
                val children = doc.documentElement.childNodes
                val present = mutableMapOf<String, String>()
                for (i in 0 until children.length) {
                    val node = children.item(i) as? Element ?: continue
                    if (node.tagName == "string") {
                        present[node.getAttribute("name")] = (node.textContent ?: "").trim()
                    }
                }
                for (key in expectedKeys) {
                    if (present[key].isNullOrBlank()) {
                        missing += "$dirName/$xmlName missing or blank <string name=\"$key\">"
                    }
                }
            }
        }
        assertEquals(
            "All five localized surfaces and POSER_EMOTE_OPTIONS keys must exist across all 11 locales",
            emptyList<String>(),
            missing,
        )
    }

    @Test
    fun viewerUiDoesNotCallAttachmentPointsNameOfOrRenderRawBomChannelLabels() {
        val repoRoot = UiSourceRootManifest.resolveRepoRoot()
        val uiDirs = UiSourceRootManifest.resolveUiDirs(repoRoot)
        assertTrue("Manifest UI roots must not be empty", uiDirs.isNotEmpty())

        val attachmentNameOfRegex = Regex("""\bAttachmentPoints\s*(?:\.|::)\s*nameOf\b""")
        val rawBomChannelLabelRegex = Regex("""\b(?:diag\.spec|it\.spec|channelSpec)\s*\??\.\s*(?:label|shortLabel)\b""")
        val violations = mutableListOf<String>()

        for ((rel, file) in UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, uiDirs)) {
            val content = readUtf8(file)
            content.lineSequence().forEachIndexed { idx, line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
                if (attachmentNameOfRegex.find(line) != null) {
                    violations += "$rel:${idx + 1}: direct AttachmentPoints.nameOf call ($trimmed)"
                }
                if (file.name != "LocalizedCoreEnums.kt" && rawBomChannelLabelRegex.find(line) != null) {
                    val isTechnicalSketchpadFilename =
                        file.name == "BomLayerManagerTab.kt" && trimmed.startsWith("displayName = \"bom_")
                    if (!isTechnicalSketchpadFilename) {
                        violations += "$rel:${idx + 1}: raw BomChannelSpec label/shortLabel usage ($trimmed)"
                    }
                }
            }
        }

        assertEquals(
            "viewer/ui/ across manifest modules must use LocalizedCoreEnums mappers instead of AttachmentPoints.nameOf or raw BomChannelSpec labels",
            emptyList<String>(),
            violations,
        )
    }

    @Test
    fun materialPathfindingAndRegionDebugConsoleErrorsHaveFullCatalogAndMapperCoverage() {
        val requiredCatalogKeys = mapOf(
            "strings_social.xml" to listOf(
                "material_editor_save_failed",
                "material_editor_error_unresolved_item",
                "material_editor_error_not_a_material",
                "material_editor_error_not_a_material_named",
                "material_editor_error_library_read_only",
                "material_editor_error_in_trash",
                "material_editor_error_no_modify",
                "material_editor_error_no_modify_named",
                "material_editor_error_library_folder_read_only",
                "material_editor_error_trash_folder_read_only",
                "material_editor_error_capability_unavailable",
                "material_editor_error_update_request_http",
                "material_editor_error_update_request_http_status",
                "material_editor_error_malformed_response",
                "material_editor_error_upload_denied",
                "material_editor_error_upload_denied_detail",
                "material_editor_error_upload_http",
                "material_editor_error_upload_http_status",
                "material_editor_error_save_failed_state",
                "material_editor_error_save_failed_state_detail",
                "material_editor_error_invalid_asset_id",
                "material_editor_error_create_timeout",
                "material_editor_error_create_timeout_named",
            ),
            "strings_settings.xml" to listOf(
                "settings_estate_pathfinding_error_unavailable_in_region",
                "settings_estate_pathfinding_error_permission_denied_navmesh",
                "settings_estate_pathfinding_error_permission_denied_terrain",
                "settings_estate_pathfinding_error_capability_unavailable",
                "settings_estate_pathfinding_error_invalid_linkset_use_type",
                "settings_estate_pathfinding_error_http",
                "settings_estate_pathfinding_error_agent_state_load_failed",
                "settings_estate_pathfinding_error_navmesh_status_load_failed",
                "settings_estate_pathfinding_error_refresh_failed",
                "settings_estate_pathfinding_error_rebake_failed",
                "settings_estate_pathfinding_error_linkset_update_failed",
                "settings_estate_pathfinding_error_terrain_walkability_update_failed",
                "region_debug_console_error_not_connected",
                "region_debug_console_error_permission_denied",
                "region_debug_console_error_capability_unavailable",
                "region_debug_console_error_http",
                "region_debug_console_error_request_failed",
                "region_debug_console_error_request_failed_detail",
                "region_debug_console_error_unknown",
                "region_debug_console_copy_error_line",
                "region_debug_console_copy_region_divider",
            ),
        )

        val resDir = resolveAppFile("src/main/res")
        val allLocaleDirs = listOf(
            "values",
            "values-ar",
            "values-de",
            "values-es",
            "values-fr",
            "values-it",
            "values-ja",
            "values-ko",
            "values-pt-rBR",
            "values-ru",
            "values-zh-rCN",
        )
        val factory = DocumentBuilderFactory.newInstance()
        val missing = mutableListOf<String>()
        for (dirName in allLocaleDirs) {
            for ((xmlName, expectedKeys) in requiredCatalogKeys) {
                val xmlFile = resolveLocaleCatalogFile(resDir, dirName, xmlName)
                assertTrue("Missing XML catalog ${xmlFile.path}", xmlFile.isFile)
                val doc = factory.newDocumentBuilder().parse(xmlFile)
                val children = doc.documentElement.childNodes
                val present = mutableMapOf<String, String>()
                for (i in 0 until children.length) {
                    val node = children.item(i) as? Element ?: continue
                    if (node.tagName == "string") {
                        present[node.getAttribute("name")] = (node.textContent ?: "").trim()
                    }
                }
                for (key in expectedKeys) {
                    if (present[key].isNullOrBlank()) {
                        missing += "$dirName/$xmlName missing or blank <string name=\"$key\">"
                    }
                }
            }
        }
        assertEquals(
            "All material, pathfinding, and region debug console error keys must exist across all 11 locales",
            emptyList<String>(),
            missing,
        )

        assertEquals(
            "MaterialAuthoringError must declare all 16 enum entries",
            16,
            app.linkpoint.core.MaterialAuthoringError.entries.size,
        )
        val pathfindingVariants = app.linkpoint.core.model.PathfindingError::class.java.declaredClasses
            .filter { app.linkpoint.core.model.PathfindingError::class.java.isAssignableFrom(it) }
        assertEquals(
            "PathfindingError must declare all 14 sealed subtypes",
            14,
            pathfindingVariants.size,
        )
        val consoleErrorVariants = app.linkpoint.core.model.RegionDebugConsoleError::class.java.declaredClasses
            .filter { app.linkpoint.core.model.RegionDebugConsoleError::class.java.isAssignableFrom(it) }
        assertEquals(
            "RegionDebugConsoleError must declare all 6 sealed subtypes",
            6,
            consoleErrorVariants.size,
        )
    }

    @Test
    fun truncationGuardrailFlagsDroppedSentencesAndRespectsCjkLengthRatios() {
        val baseStrings = mapOf(
            "rotate_token" to "Immediately invalidates the current Bearer token. Connected MCP clients will need the new token to reconnect.",
            "ptt_hint" to "Active during spatial voice when Push-to-Talk is enabled. Headset Button works in the background; Volume Down and Volume Up work in the foreground only, and the other volume button keeps normal system volume.",
        )

        val ptViolations = findSemanticQualityViolations(
            localeDirName = "values-pt-rBR",
            fileName = "strings_settings.xml",
            localizedStrings = mapOf(
                "rotate_token" to "Os clientes conectados do MCP precisarão do novo token para se reconectar.",
                "ptt_hint" to "Ativo durante a voz espacial quando Pressionar para falar está ativado. O outro botão de volume mantém o volume normal do sistema.",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = baseStrings,
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertTrue(
            "Expected dropped sentence violation for rotate_token, got: $ptViolations",
            ptViolations.any { "string:rotate_token [truncated_translation]" in it },
        )
        assertTrue(
            "Expected short multi-sentence violation for ptt_hint, got: $ptViolations",
            ptViolations.any { "string:ptt_hint [truncated_translation]" in it },
        )

        val zhViolations = findSemanticQualityViolations(
            localeDirName = "values-zh-rCN",
            fileName = "strings_social.xml",
            localizedStrings = mapOf(
                "rotate_token" to "立即使当前 Bearer 令牌失效。已连接的 MCP 客户端需要新令牌才能重新连接。",
                "ptt_hint" to "启用按键通话时在空间语音中生效。耳机按键在后台也可用；音量减和音量加仅在前台生效，另一个音量键保持正常的系统音量控制。",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = baseStrings,
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertEquals(
            "Concise complete CJK translations must pass truncation guardrails",
            emptyList<String>(),
            zhViolations,
        )
    }

    @Test
    fun repairedTier1SafetyWarningsPreserveCompleteClausesAndMeaning() {
        val resDir = resolveAppFile("src/main/res")
        val factory = DocumentBuilderFactory.newInstance()

        fun loadString(localeDirName: String, catalogName: String, key: String): String {
            val xmlFile = resolveLocaleCatalogFile(resDir, localeDirName, catalogName)
            assertTrue("Expected XML catalog: ${xmlFile.path}", xmlFile.isFile)
            val doc = factory.newDocumentBuilder().parse(xmlFile)
            val children = doc.documentElement.childNodes
            for (i in 0 until children.length) {
                val node = children.item(i) as? Element ?: continue
                if (node.tagName == "string" && node.getAttribute("name") == key) {
                    return (node.textContent ?: "").trim()
                }
            }
            error("Missing <string name=\"$key\"> in $localeDirName/$catalogName")
        }

        // Arabic irreversibility notices must say "cannot be undone", never "unintentional" / "incorrect".
        val arGroupReturn = loadString("values-ar", "strings_settings.xml", "settings_parcel_admin_confirm_return_group_message")
        val arOthersReturn = loadString("values-ar", "strings_settings.xml", "settings_parcel_admin_confirm_return_others_message")
        val arDeleteChat = loadString("values-ar", "strings_social.xml", "social_presence_and_logs_delete_all_stored_local_chat")
        for (text in listOf(arGroupReturn, arOthersReturn, arDeleteChat)) {
            assertTrue("Expected Arabic irreversibility notice in: $text", "لا يمكن التراجع" in text)
            assertFalse("Must not contain inverted 'غير مقصود' in: $text", "غير مقصود" in text)
            assertFalse("Must not contain inverted 'غير صحيح' in: $text", "غير صحيح" in text)
        }

        // Arabic Trash deletion dialog must mention Trash (سلة المهملات).
        val arEmptyTrash = loadString("values-ar", "strings_social.xml", "social_info_permanently_delete_all_folders_and")
        assertTrue("Expected Trash reference in Arabic empty-trash dialog: $arEmptyTrash", "سلة المهملات" in arEmptyTrash)

        // Wi-Fi encryption warning in pt-rBR and es must have all 3 sentences.
        assertTrue(countSentences(loadString("values-pt-rBR", "strings_shell.xml", "shell_more_add_this_login_url_as")) >= 3)
        assertTrue(countSentences(loadString("values-es", "strings_shell.xml", "shell_more_add_this_login_url_as")) >= 3)
    }

    @Test
    fun allAppearanceSlidersTextureSlotsAndCategoriesMapToTranslatedResources() {
        val stringNameById = allModuleRStringNameById()

        // 1. All 169 VisualParams.ALL_SLIDERS
        assertEquals(169, VisualParams.ALL_SLIDERS.size)
        assertEquals(
            "PARAM_ID_HOVER must reuse appearance_wearable_shape_hover_label",
            R.string.appearance_wearable_shape_hover_label,
            visualParamLabelResOrNull(VisualParams.PARAM_ID_HOVER),
        )
        val sliderResIds = VisualParams.ALL_SLIDERS.map { spec ->
            val resId = visualParamLabelResOrNull(spec.id)
            assertNotNull("Missing visualParamLabelResOrNull for slider id=${spec.id} (${spec.label})", resId)
            assertTrue("Expected non-zero @StringRes for slider id=${spec.id}", resId!! != 0)
            assertEquals(
                "Pure-JVM visualParamLabel(null, spec) must fall back to canonical English label",
                spec.label,
                visualParamLabel(null, spec),
            )
            resId
        }
        assertEquals(
            "visualParamLabelResOrNull must map all 169 sliders to distinct string resources",
            VisualParams.ALL_SLIDERS.size,
            sliderResIds.toSet().size,
        )
        assertNull(visualParamLabelResOrNull(-999999))

        // 2. All 34 AvatarTextureSlots.WEARABLE_SLOTS
        assertEquals(34, AvatarTextureSlots.WEARABLE_SLOTS.size)
        val slotResIds = AvatarTextureSlots.WEARABLE_SLOTS.map { slot ->
            val resId = wearableTextureSlotLabelResOrNull(slot.teIndex)
            assertNotNull("Missing wearableTextureSlotLabelResOrNull for teIndex=${slot.teIndex} (${slot.label})", resId)
            assertTrue("Expected non-zero @StringRes for texture slot teIndex=${slot.teIndex}", resId!! != 0)
            resId
        }
        assertEquals(
            "wearableTextureSlotLabelResOrNull must map all 34 wearable texture slots to distinct string resources",
            AvatarTextureSlots.WEARABLE_SLOTS.size,
            slotResIds.toSet().size,
        )
        assertNull(wearableTextureSlotLabelResOrNull(-1))

        // 3. All 28 active appearance categories (9 shape + 4 physics + 15 non-physics wearable)
        // plus 2 legacy shape categories ("Arms", "Extremities") = 30 total mapped categories
        val activeCategories = (
            VisualParams.SLIDER_CATEGORIES +
                VisualParams.PHYSICS_CATEGORIES +
                VisualParams.ALL_SLIDERS.map { it.category }
            ).distinct()
        assertEquals(28, activeCategories.size)
        val allCategories = (activeCategories + listOf("Arms", "Extremities")).distinct()
        assertEquals(30, allCategories.size)
        val categoryResIds = allCategories.map { category ->
            val resId = appearanceCategoryLabelResOrNull(category)
            assertNotNull("Missing appearanceCategoryLabelResOrNull for category '$category'", resId)
            assertTrue("Expected non-zero @StringRes for category '$category'", resId!! != 0)
            assertEquals(
                "Pure-JVM appearanceCategoryLabel(null, category) must fall back to canonical English",
                category,
                appearanceCategoryLabel(null, category),
            )
            resId
        }
        assertEquals(
            "appearanceCategoryLabelResOrNull must map all 30 categories to distinct string resources",
            allCategories.size,
            categoryResIds.toSet().size,
        )
        assertNull(appearanceCategoryLabelResOrNull("Unknown Category"))

        // 4. Every mapped resource name must exist with non-blank text in base values/ and all 10 non-English locales
        val allRequiredNames = (sliderResIds + slotResIds + categoryResIds).map { resId ->
            assertNotNull("Could not resolve R.string name for id=$resId", stringNameById[resId])
            stringNameById.getValue(resId)
        }.toSet()

        val resDir = resolveAppFile("src/main/res")
        val localeDirs = listOf(
            "values",
            "values-ar",
            "values-de",
            "values-es",
            "values-fr",
            "values-it",
            "values-ja",
            "values-ko",
            "values-pt-rBR",
            "values-ru",
            "values-zh-rCN",
        )
        val moduleResDirs = allModuleResDirs()
        val missingOrBlank = mutableListOf<String>()
        val xmlFactory = DocumentBuilderFactory.newInstance()
        for (localeDirName in localeDirs) {
            val merged = mutableMapOf<String, String>()
            for (modResDir in moduleResDirs) {
                val dir = File(modResDir, localeDirName)
                val catalogFiles = dir.listFiles { file ->
                    file.isFile && file.name.startsWith("strings") && file.name.endsWith(".xml")
                }?.sortedBy { it.name }.orEmpty()
                for (xmlFile in catalogFiles) {
                    val doc = xmlFactory.newDocumentBuilder().parse(xmlFile)
                    val children = doc.documentElement.childNodes
                    for (i in 0 until children.length) {
                        val node = children.item(i) as? Element ?: continue
                        if (node.tagName == "string") {
                            merged[node.getAttribute("name")] = node.textContent ?: ""
                        }
                    }
                }
            }
            for (name in allRequiredNames) {
                val value = merged[name]
                if (value.isNullOrBlank()) {
                    missingOrBlank += "$localeDirName missing or blank <string name=\"$name\">"
                }
            }
        }
        assertTrue(
            "Appearance localization resources must be present and non-blank across all 11 locales:\n" +
                missingOrBlank.joinToString("\n"),
            missingOrBlank.isEmpty(),
        )
    }

    @Test
    fun combatLogEnumLabelResAndAllLocaleCatalogsAndLocaleFormattersGuardrails() {
        val mapped = CombatLogEventKind.entries.map { it.labelRes() }
        assertEquals(
            "Every CombatLogEventKind must map to a distinct non-zero @StringRes",
            CombatLogEventKind.entries.size,
            mapped.distinct().count { it != 0 },
        )

        val requiredKeys = listOf(
            "world_combat_log_detail_collision",
            "world_combat_log_detail_damage",
            "world_combat_log_detail_death",
            "world_combat_log_detail_heal",
            "world_combat_log_detail_reset",
            "world_combat_log_hp_format",
            "world_combat_log_hp_positive_format",
            "world_combat_log_source_detail_format",
        )
        val resDir = resolveAppFile("src/main/res")
        val allLocaleDirs = listOf(
            "values",
            "values-ar",
            "values-de",
            "values-es",
            "values-fr",
            "values-it",
            "values-ja",
            "values-ko",
            "values-pt-rBR",
            "values-ru",
            "values-zh-rCN",
        )
        val factory = DocumentBuilderFactory.newInstance()
        val missing = mutableListOf<String>()
        for (dirName in allLocaleDirs) {
            val xmlFile = resolveLocaleCatalogFile(resDir, dirName, "strings.xml")
            assertTrue("Missing XML catalog ${xmlFile.path}", xmlFile.isFile)
            val doc = factory.newDocumentBuilder().parse(xmlFile)
            val children = doc.documentElement.childNodes
            val present = mutableMapOf<String, String>()
            for (i in 0 until children.length) {
                val node = children.item(i) as? Element ?: continue
                if (node.tagName == "string") {
                    present[node.getAttribute("name")] = (node.textContent ?: "").trim()
                }
            }
            for (key in requiredKeys) {
                if (present[key].isNullOrBlank()) {
                    missing += "$dirName/strings.xml missing or blank <string name=\"$key\">"
                }
            }
        }
        assertEquals(
            "All combat log detail and HP format keys must exist across all 11 locales",
            emptyList<String>(),
            missing,
        )

        // Verify LocaleFormatters-backed rate, numeric field, pass hours, and distance helpers
        assertEquals("1,5", formatCombatRate(1.5f, Locale.GERMANY))
        assertEquals("1.5", formatCombatRate(1.5f, Locale.US))
        assertEquals("1,5", formatNumericField(1.5f, Locale.GERMANY))
        assertEquals("1.5", formatNumericField(1.5f, Locale.US))
        assertTrue(validateParcelPassInput(sellPasses = true, priceText = "10", hoursText = "1,5", locale = Locale.GERMANY).isValid)
        assertEquals(1.5f, parseOptionalDistanceMeters("1,5", Locale.GERMANY)!!, 0.001f)
        assertEquals("1,5", sanitizeDistanceInput("1,5", Locale.GERMANY))
    }

    @Test
    fun allStaticNamedViewerResourceKeysResolveInAppTableAndBaseXml() {
        val resDir = resolveAppFile("src/main/res").canonicalFile
        val repoRoot = checkNotNull(resDir.parentFile?.parentFile?.parentFile?.parentFile) {
            "Expected repository root ancestor for ${resDir.path}"
        }
        assertTrue(
            "Expected repository root with settings.gradle.kts at ${repoRoot.path}",
            File(repoRoot, "settings.gradle.kts").isFile,
        )

        // Decentralization moved string catalogs out of :app into feature/viewer
        // modules, so a named key may be defined in any module's base values
        // catalog; AppViewerUiNamedResources resolves it against that module's
        // R class. Collect definitions from every module, not just :app.
        val baseXmlFiles = repoRoot
            .listFiles()
            ?.filter { it.isDirectory }
            ?.flatMap { moduleDir ->
                File(moduleDir, "src/main/res/values")
                    .listFiles { file -> file.isFile && file.name.endsWith(".xml") }
                    ?.toList()
                    .orEmpty()
            }
            ?.sortedBy { it.path }
            .orEmpty()
        assertTrue("Expected base values XML catalogs under ${repoRoot.path}", baseXmlFiles.isNotEmpty())

        val factory = DocumentBuilderFactory.newInstance()
        val baseXmlStrings = mutableSetOf<String>()
        val baseXmlPlurals = mutableSetOf<String>()
        for (xmlFile in baseXmlFiles) {
            val doc = factory.newDocumentBuilder().parse(xmlFile)
            val children = doc.documentElement.childNodes
            for (i in 0 until children.length) {
                val node = children.item(i) as? Element ?: continue
                when (node.tagName) {
                    "string" -> baseXmlStrings += node.getAttribute("name")
                    "plurals" -> baseXmlPlurals += node.getAttribute("name")
                }
            }
        }

        val stringCallRegex = Regex(
            """\b(?:viewerStringResource|stringResByName)\s*\(\s*(?:name\s*=\s*)?"([a-z0-9_]+)"|\bgetStringByName\s*\(\s*(?:context\s*=\s*)?[^,()]+,\s*(?:name\s*=\s*)?"([a-z0-9_]+)"|\blabelResName\s*=\s*"([a-z0-9_]+)"""",
            setOf(RegexOption.MULTILINE, RegexOption.DOT_MATCHES_ALL),
        )
        val pluralCallRegex = Regex(
            """\b(?:viewerPluralStringResource|pluralResByName)\s*\(\s*(?:name\s*=\s*)?"([a-z0-9_]+)"|\bgetQuantityStringByName\s*\(\s*(?:context\s*=\s*)?[^,()]+,\s*(?:name\s*=\s*)?"([a-z0-9_]+)"""",
            setOf(RegexOption.MULTILINE, RegexOption.DOT_MATCHES_ALL),
        )

        val mainKotlinRoots = repoRoot
            .listFiles()
            ?.filter { it.isDirectory }
            ?.map { File(it, "src/main/kotlin") }
            ?.filter { it.isDirectory }
            ?.sortedBy { it.path }
            .orEmpty()
        assertTrue("Expected module src/main/kotlin roots under ${repoRoot.path}", mainKotlinRoots.isNotEmpty())

        val referencedStrings = linkedMapOf<String, MutableList<String>>()
        val referencedPlurals = linkedMapOf<String, MutableList<String>>()
        for (kotlinRoot in mainKotlinRoots) {
            kotlinRoot
                .walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .sortedBy { it.path }
                .forEach { ktFile ->
                    val relPath = ktFile.relativeTo(repoRoot).invariantSeparatorsPath
                    val content = readUtf8(ktFile)
                    for (match in stringCallRegex.findAll(content)) {
                        val key = match.groupValues[1]
                            .ifEmpty { match.groupValues[2] }
                            .ifEmpty { match.groupValues[3] }
                        referencedStrings.getOrPut(key) { mutableListOf() } += relPath
                    }
                    for (match in pluralCallRegex.findAll(content)) {
                        val key = match.groupValues[1].ifEmpty { match.groupValues[2] }
                        referencedPlurals.getOrPut(key) { mutableListOf() } += relPath
                    }
                }
        }

        assertTrue(
            "Expected > 1000 static named string resource keys across UI modules, found ${referencedStrings.size}",
            referencedStrings.size > 1000,
        )
        assertTrue(
            "Expected > 10 static named plural resource keys across UI modules, found ${referencedPlurals.size}",
            referencedPlurals.size > 10,
        )

        val missingStringsInTable = mutableListOf<String>()
        val missingStringsInXml = mutableListOf<String>()
        for ((key, files) in referencedStrings) {
            if (AppViewerUiNamedResources.resolveStringRes(key) == 0) {
                missingStringsInTable += "$key (referenced by ${files.distinct().joinToString(", ")})"
            }
            if (key !in baseXmlStrings) {
                missingStringsInXml += "$key (referenced by ${files.distinct().joinToString(", ")})"
            }
        }

        val missingPluralsInTable = mutableListOf<String>()
        val missingPluralsInXml = mutableListOf<String>()
        for ((key, files) in referencedPlurals) {
            if (AppViewerUiNamedResources.resolvePluralRes(key) == 0) {
                missingPluralsInTable += "$key (referenced by ${files.distinct().joinToString(", ")})"
            }
            if (key !in baseXmlPlurals) {
                missingPluralsInXml += "$key (referenced by ${files.distinct().joinToString(", ")})"
            }
        }

        assertEquals(
            "Every static named string key must be registered in AppViewerUiNamedResources",
            emptyList<String>(),
            missingStringsInTable,
        )
        assertEquals(
            "Every static named string key must exist in some module src/main/res/values/*.xml",
            emptyList<String>(),
            missingStringsInXml,
        )
        assertEquals(
            "Every static named plural key must be registered in AppViewerUiNamedResources",
            emptyList<String>(),
            missingPluralsInTable,
        )
        assertEquals(
            "Every static named plural key must exist in some module src/main/res/values/*.xml",
            emptyList<String>(),
            missingPluralsInXml,
        )

        assertEquals(0, AppViewerUiNamedResources.resolveStringRes("__nonexistent_named_string_key__"))
        assertEquals(0, AppViewerUiNamedResources.resolvePluralRes("__nonexistent_named_plural_key__"))

        val restoredStringKeys = listOf(
            "settings_developer_badge_keypad_forced_off",
            "shell_dev_keypad_mode_forced_off_subtitle",
            "shell_dev_keypad_mode_forced_off_summary",
            "shell_dev_keypad_mode_option_auto",
            "shell_dev_keypad_mode_option_force_on",
            "shell_dev_keypad_mode_option_force_off",
            "sound_ui_source_parent_muted",
            "sound_ui_source_silent_notification_tone",
            "settings_graphics_avatar_pbr_mode_summary_vulkan_below_1_2",
            "offline_outbox_encryption_unavailable",
            "offline_outbox_empty_content",
        )
        for (key in restoredStringKeys) {
            assertTrue(
                "Expected restored string key '$key' to resolve to a non-zero R.string ID",
                AppViewerUiNamedResources.resolveStringRes(key) != 0,
            )
        }
        assertTrue(
            "Expected restored plural key 'offline_outbox_queue_full' to resolve to a non-zero R.plurals ID",
            AppViewerUiNamedResources.resolvePluralRes("offline_outbox_queue_full") != 0,
        )

        // Dynamically built names the static scan cannot see: foliage species
        // labels interpolate the species ID, and Stargate sector labels feed
        // stringResByName through the enum's labelResName. Every concrete name
        // must resolve non-zero or stringResource(0) crashes at runtime.
        val dynamicStringKeys = buildList {
            for (speciesId in 0..20) add("world_build_foliage_tree_species_$speciesId")
            for (speciesId in 0..5) add("world_build_foliage_grass_species_$speciesId")
            addAll(
                listOf(
                    "shell_stargate_sector_armory",
                    "shell_stargate_sector_cartography",
                    "shell_stargate_sector_comms",
                    "shell_stargate_sector_command",
                    "shell_stargate_sector_contacts",
                    "shell_stargate_sector_gate_room",
                    "shell_stargate_sector_operations",
                ),
            )
            // Floorplan editor and local-lights names that previously resolved to 0.
            addAll(
                listOf(
                    "settings_graphics_local_attached_lights_synced",
                    "settings_graphics_local_attached_lights_title",
                    "settings_graphics_max_local_lights_auto",
                    "settings_graphics_max_local_lights_label",
                    "settings_graphics_max_local_lights_off",
                    "settings_graphics_max_local_lights_summary",
                    "settings_graphics_render_attached_lights_summary",
                    "settings_graphics_render_attached_lights_title",
                    "world_build_floorplan_auto_partition",
                    "world_build_floorplan_budget_summary",
                    "world_build_floorplan_canvas_cd",
                    "world_build_floorplan_ceiling_slab",
                    "world_build_floorplan_clear",
                    "world_build_floorplan_dimensions_summary",
                    "world_build_floorplan_editor_chip",
                    "world_build_floorplan_export_pfs",
                    "world_build_floorplan_floor_slab",
                    "world_build_floorplan_grid_badge",
                    "world_build_floorplan_insert_scene",
                    "world_build_floorplan_new_chain",
                    "world_build_floorplan_preflight_ready",
                    "world_build_floorplan_preset_room",
                    "world_build_floorplan_queue_outbox",
                    "world_build_floorplan_redo",
                    "world_build_floorplan_reset_view",
                    "world_build_floorplan_rez_plan",
                    "world_build_floorplan_rlva_blocked",
                    "world_build_floorplan_subtitle",
                    "world_build_floorplan_title",
                    "world_build_floorplan_tool_door",
                    "world_build_floorplan_tool_erase",
                    "world_build_floorplan_tool_pan",
                    "world_build_floorplan_tool_wall",
                    "world_build_floorplan_tool_window",
                    "world_build_floorplan_undo",
                    "world_build_floorplan_wall_height",
                    "world_build_floorplan_wall_thickness",
                ),
            )
        }
        for (key in dynamicStringKeys) {
            assertTrue(
                "Expected dynamic string key '$key' to resolve to a non-zero R.string ID",
                AppViewerUiNamedResources.resolveStringRes(key) != 0,
            )
            assertTrue(
                "Expected dynamic string key '$key' to exist in some module base values XML",
                key in baseXmlStrings,
            )
        }
    }

    @Test
    fun sharedGlossaryManifestAndCurlyApostropheGuardrailsRejectRegressionsAndExemptMarketplaceStock() {
        assertTrue("Expected shared glossary_rules.json to load rules", glossaryRules.isNotEmpty())

        data class BadGlossaryCase(
            val key: String,
            val locale: String,
            val baseText: String,
            val badText: String,
            val expectedCategory: String,
        )

        val badCases = listOf(
            BadGlossaryCase(
                key = "inventory_search_placeholder",
                locale = "values-ja",
                baseText = "Search all inventory…",
                badText = "すべての在庫を検索…",
                expectedCategory = "glossary_inventory_stock_mistranslation",
            ),
            BadGlossaryCase(
                key = "inventory_search_placeholder",
                locale = "values-ko",
                baseText = "Search all inventory…",
                badText = "모든 재고를 검색…",
                expectedCategory = "glossary_inventory_stock_mistranslation",
            ),
            BadGlossaryCase(
                key = "settings_estate_pathfinding_rebake_confirm_title",
                locale = "values-ko",
                baseText = "Rebake Region Navmesh",
                badText = "리전 내비메시 다시 굽기",
                expectedCategory = "glossary_bake_culinary_mistranslation",
            ),
            BadGlossaryCase(
                key = "commerce_upload_quoted_fee_remaining",
                locale = "values-ko",
                baseText = "Quoted Fee: %1\$s",
                badText = "인용된 요금: %1\$s",
                expectedCategory = "glossary_quote_citation_mistranslation",
            ),
            BadGlossaryCase(
                key = "shell_notification_center_from",
                locale = "values-ko",
                baseText = "From: %1\$s",
                badText = "부터: %1\$s",
                expectedCategory = "glossary_ko_from_prefix_mistranslation",
            ),
            BadGlossaryCase(
                key = "shell_update_up_to_date",
                locale = "values-zh-rCN",
                baseText = "You\\'re on the latest version — v%1\$s",
                badText = "最新版本是V%1\$s,请检查url=值 (帮助).",
                expectedCategory = "glossary_zh_nmt_hallucination",
            ),
            BadGlossaryCase(
                key = "shell_more_controller_l_stick_move_r",
                locale = "values-ar",
                baseText = "Controller: L-Stick Move",
                badText = "المراقب المالي: عصا اليسار للحركة",
                expectedCategory = "glossary_ar_domain_mistranslation",
            ),
            BadGlossaryCase(
                key = "settings_estate_tools_broadcast_region_notice_message",
                locale = "values-ar",
                baseText = "Broadcast Region Notice Message",
                badText = "جهاز إرسال",
                expectedCategory = "glossary_ar_domain_mistranslation",
            ),
        )
        for (case in badCases) {
            val violations = findSemanticQualityViolations(
                localeDirName = case.locale,
                fileName = "strings.xml",
                localizedStrings = mapOf(case.key to case.badText),
                localizedPlurals = emptyMap(),
                baseStrings = mapOf(case.key to case.baseText),
                basePlurals = emptyMap(),
                allowlist = emptyMap(),
            )
            assertTrue(
                "Expected [${case.expectedCategory}] for ${case.locale}/${case.key}, got: $violations",
                violations.any { "[${case.expectedCategory}]" in it },
            )
        }

        // Legitimate Marketplace stock keys remain exempt in both values-ja and values-ko.
        val jaMarketplaceViolations = findSemanticQualityViolations(
            localeDirName = "values-ja",
            fileName = "strings.xml",
            localizedStrings = mapOf("inventory_marketplace_sort_stock" to "在庫"),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf("inventory_marketplace_sort_stock" to "Inventory stock"),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertEquals(emptyList<String>(), jaMarketplaceViolations)

        val koMarketplaceViolations = findSemanticQualityViolations(
            localeDirName = "values-ko",
            fileName = "strings.xml",
            localizedStrings = mapOf("inventory_marketplace_action_sync_stock" to "재고 동기화"),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf("inventory_marketplace_action_sync_stock" to "Sync inventory stock"),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertEquals(emptyList<String>(), koMarketplaceViolations)

        // Backslash-escaped curly apostrophes (\’, U+2019) are rejected in strings and plurals;
        // unescaped ’ and even-backslash \\’ remain valid.
        val rawCurlyXml = """
            <resources>
                <string name="fr_bad">Connectez-vous d\’abord.</string>
                <string name="fr_ok">Connectez-vous d’abord.</string>
                <string name="ok_even_bs">Path \\’ok</string>
                <plurals name="plural_curly">
                    <item quantity="one">l\’objet</item>
                    <item quantity="other">les objets d’art</item>
                </plurals>
            </resources>
        """.trimIndent()
        val curlyViolations = findRawXmlEntityViolations("values-fr", "strings_shell.xml", rawCurlyXml)
        assertEquals(2, curlyViolations.size)
        assertTrue(curlyViolations.all { "[escaped_curly_apostrophe]" in it })
        assertTrue(curlyViolations.any { "string:fr_bad" in it })
        assertTrue(curlyViolations.any { "plurals:plural_curly[one]" in it })
    }

    @Test
    fun nonDiagnosticStringsDoNotExposeProtocolJargon() {
        // Synthetic violations must be caught while allowlisted diagnostic keys remain exempt.
        val syntheticCapViolation = findProtocolJargonViolations(
            text = "Uploads via SendUserReportWithScreenshot.",
            key = "synthetic_abuse_hint",
            location = "values/strings_shell.xml:string:synthetic_abuse_hint",
        )
        assertTrue("Expected violation for SendUserReportWithScreenshot", syntheticCapViolation.isNotEmpty())
        val syntheticPbrViolation = findProtocolJargonViolations(
            text = "PBR unavailable (ModifyMaterialParams missing).",
            key = "synthetic_pbr_hint",
            location = "values/strings.xml:string:synthetic_pbr_hint",
        )
        assertTrue("Expected violation for ModifyMaterialParams", syntheticPbrViolation.isNotEmpty())
        val syntheticPlainLanguageViolations = listOf(
            "Updated via EstateChangeInfo capability",
            "Push via ExtEnvironment",
            "AISv3 thumbnail sync unavailable",
            "Encrypted in Android Keystore with MFA hashes",
            "Archive missing LLSD manifest or linden_genepool XML",
            "Region session expired — capabilities endpoint returned HTTP 404/410",
            "Captures ANR exits and coroutine failures",
        )
        for (sample in syntheticPlainLanguageViolations) {
            assertTrue(
                "Expected jargon lint violation for: $sample",
                findProtocolJargonViolations(
                    text = sample,
                    key = "synthetic_user_facing_copy",
                    location = "values/strings.xml:string:synthetic_user_facing_copy",
                ).isNotEmpty(),
            )
        }
        assertEquals(
            emptyList<String>(),
            findProtocolJargonViolations(
                text = "UDP inbound",
                key = "diagnostics_udp_inbound_label",
                location = "values/strings.xml:string:diagnostics_udp_inbound_label",
            ),
        )
        assertEquals(
            emptyList<String>(),
            findProtocolJargonViolations(
                text = "Enabled — records fatal crashes, native exits/ANRs, coroutine failures, and shader compile errors.",
                key = "shell_dev_auto_capture_enabled_summary",
                location = "values/strings.xml:string:shell_dev_auto_capture_enabled_summary",
            ),
        )

        val resDirs = allModuleResDirs().map { resDir ->
            val moduleName = resDir.parentFile?.parentFile?.parentFile?.name ?: resDir.name
            moduleName to resDir
        }
        val localeDirs = listOf(
            "values",
            "values-ar",
            "values-de",
            "values-es",
            "values-fr",
            "values-it",
            "values-ja",
            "values-ko",
            "values-pt-rBR",
            "values-ru",
            "values-zh-rCN",
        )
        val violations = mutableListOf<String>()
        for ((moduleName, resDir) in resDirs) {
            if (!resDir.isDirectory) continue
            val xmlFiles = discoverBaseStringCatalogs(File(resDir, "values"))
            for (localeDirName in localeDirs) {
                val localeDir = File(resDir, localeDirName)
                if (!localeDir.isDirectory) continue
                for (fileName in xmlFiles) {
                    val xmlFile = File(localeDir, fileName)
                    if (!xmlFile.isFile) continue
                    val parsed = parseStringsXmlEntries(xmlFile)
                    for ((key, text) in parsed.strings) {
                        violations += findProtocolJargonViolations(
                            text = text,
                            key = key,
                            location = "$moduleName/$localeDirName/$fileName:string:$key",
                        )
                    }
                    for ((key, quantities) in parsed.plurals) {
                        for ((qty, itemText) in quantities) {
                            violations += findProtocolJargonViolations(
                                text = itemText,
                                key = key,
                                location = "$moduleName/$localeDirName/$fileName:plurals:$key[$qty]",
                            )
                        }
                    }
                }
            }
        }
        assertEquals(
            "Unallowlisted protocol jargon found in user-facing string resources:\n${violations.joinToString("\n")}",
            emptyList<String>(),
            violations,
        )
    }

    @Test
    fun featureAndUiComponentModulesComplyWithSharedGlossaryAndNonLatinEnglishLeakGuardrails() {
        assertEquals(listOf("Active"), findNonLatinEnglishUiLeakTokens("Active 역할 제목"))
        assertEquals(listOf("Download", "Physics", "Server"), findNonLatinEnglishUiLeakTokens("التأثير الأرضي: %1\$s ; Download %2\$s ; Physics %3\$s ; Server %4\$s"))
        assertEquals(
            emptyList<String>(),
            findNonLatinEnglishUiLeakTokens("Linkpoint Wi-Fi Lovense RLVa TAA MSAA 3D GPU HTTP HTTPS URL Second Life Marketplace"),
        )

        val featureModules = listOf(
            "feature-social",
            "feature-build-studio",
            "feature-world-tools",
            "feature-settings",
            "feature-inventory",
            "viewer-ui-components",
        )
        val tier1Locales = listOf(
            "values-ar",
            "values-de",
            "values-es",
            "values-fr",
            "values-it",
            "values-ja",
            "values-ko",
            "values-pt-rBR",
            "values-ru",
            "values-zh-rCN",
        )
        val violations = mutableListOf<String>()
        for (moduleName in featureModules) {
            val resDir = resolveModuleResDir(moduleName)
            if (!resDir.isDirectory) continue
            val valuesDir = File(resDir, "values")
            val xmlFiles = discoverBaseStringCatalogs(valuesDir)
            for (fileName in xmlFiles) {
                val baseParsed = parseStringsXmlEntries(File(valuesDir, fileName))
                for (localeDirName in tier1Locales) {
                    val xmlFile = File(File(resDir, localeDirName), fileName)
                    if (!xmlFile.isFile) continue
                    val locParsed = parseStringsXmlEntries(xmlFile)
                    for ((key, text) in locParsed.strings) {
                        val baseText = baseParsed.strings[key] ?: continue
                        val glossaryMatchText = if (localeDirName == "values-ar") {
                            arabicDiacriticsRegex.replace(text, "")
                        } else {
                            text
                        }
                        for (rule in glossaryRules) {
                            if (rule.localeDirName != "*" && rule.localeDirName != localeDirName) continue
                            if (rule.keyExcludePattern?.find(key) != null) continue
                            if (rule.basePattern.find(baseText) == null) continue
                            if (rule.baseExcludePattern?.find(baseText) != null) continue
                            if (rule.bannedPattern.find(glossaryMatchText) != null) {
                                violations += "$moduleName/$localeDirName/$fileName:string:$key [${rule.category}] (\"$text\")"
                            }
                        }
                        if (localeDirName in targetScriptRegexByLocale) {
                            val leakedTokens = findNonLatinEnglishUiLeakTokens(text)
                            if (leakedTokens.isNotEmpty()) {
                                violations += "$moduleName/$localeDirName/$fileName:string:$key [non_latin_english_ui_leak] (${leakedTokens.joinToString(", ")}) (\"$text\")"
                            }
                        }
                    }
                    for ((key, quantities) in locParsed.plurals) {
                        val baseOther = baseParsed.plurals[key]?.get("other") ?: continue
                        for ((qty, itemText) in quantities) {
                            val glossaryMatchText = if (localeDirName == "values-ar") {
                                arabicDiacriticsRegex.replace(itemText, "")
                            } else {
                                itemText
                            }
                            for (rule in glossaryRules) {
                                if (rule.localeDirName != "*" && rule.localeDirName != localeDirName) continue
                                if (rule.keyExcludePattern?.find(key) != null) continue
                                if (rule.basePattern.find(baseOther) == null) continue
                                if (rule.baseExcludePattern?.find(baseOther) != null) continue
                                if (rule.bannedPattern.find(glossaryMatchText) != null) {
                                    violations += "$moduleName/$localeDirName/$fileName:plurals:$key[$qty] [${rule.category}] (\"$itemText\")"
                                }
                            }
                            if (localeDirName in targetScriptRegexByLocale) {
                                val leakedTokens = findNonLatinEnglishUiLeakTokens(itemText)
                                if (leakedTokens.isNotEmpty()) {
                                    violations += "$moduleName/$localeDirName/$fileName:plurals:$key[$qty] [non_latin_english_ui_leak] (${leakedTokens.joinToString(", ")}) (\"$itemText\")"
                                }
                            }
                        }
                    }
                }
            }
        }
        assertEquals(
            "Glossary or non-Latin English UI leak violations in feature/UI-component catalogs:\n${violations.joinToString("\n")}",
            emptyList<String>(),
            violations,
        )
    }
}
