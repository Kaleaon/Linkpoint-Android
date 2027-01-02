package app.linkpoint.viewer.ui

import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.UiSourceRootManifest
import app.linkpoint.viewer.isExplicitSlimExport
import app.linkpoint.viewer.theme.CustomThemeCodec
import app.linkpoint.viewer.theme.EditableThemeToken
import app.linkpoint.viewer.theme.ThemeContrastPair
import app.linkpoint.viewer.theme.ThemeContrastWarning
import app.linkpoint.viewer.theme.ThemeValidationError
import app.linkpoint.viewer.world.labelRes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import java.nio.file.Files
import javax.xml.parsers.DocumentBuilderFactory

internal fun readUtf8(file: File): String = Files.readString(file.toPath())

internal fun loadPackageSource(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName)

internal fun loadSymbolSource(moduleDir: String, packageName: String, symbol: String): String = KotlinPackageSourceLookup.readSymbolSource(moduleDir, packageName, symbol)

internal fun parseEnglishPassthroughAllowlist(file: File): Map<String, Set<String>> {
    val sections = linkedMapOf<String, MutableSet<String>>()
    var currentSection: String? = null
    file.readLines().forEachIndexed { idx, rawLine ->
        val line = rawLine.trim()
        if (line.isEmpty() || line.startsWith("#")) return@forEachIndexed
        if (line.startsWith("[") && line.endsWith("]")) {
            val sectionName = line.substring(1, line.length - 1).trim()
            currentSection = sectionName
            sections.putIfAbsent(sectionName, linkedSetOf())
        } else {
            val section = requireNotNull(currentSection) {
                "Allowlist entry before section header at ${file.name}:${idx + 1}: $line"
            }
            sections.getValue(section).add(line)
        }
    }
    return sections
}

internal fun scanLocaleUsViolations(
    repoRoot: File,
    roots: List<File>,
): List<String> {
    val localeUsRegex = Regex("""\bLocale\.US\b""")
    val violations = mutableListOf<String>()
    for ((relative, file) in UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, roots)) {
        file.readLines().forEachIndexed { idx, line ->
            val lineNumber = idx + 1
            if (localeUsRegex.containsMatchIn(line)) {
                violations += "$relative:$lineNumber: ${line.trim()}"
            }
        }
    }
    return violations
}

class UiLocalizationCoverageTest : UiLocalizationCoverageTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty(defaultSeconds = 120L)

    @Test
    fun composeUiStringLocalizationCoverageMeetsTarget() {
        val repoRoot = UiSourceRootManifest.resolveRepoRoot()
        val viewerRoots = UiSourceRootManifest.resolveViewerRoots(repoRoot)
        val uiRoots = UiSourceRootManifest.resolveUiDirs(repoRoot)
        assertTrue("Manifest viewer roots must not be empty", viewerRoots.isNotEmpty())
        assertTrue("Manifest UI roots must not be empty", uiRoots.isNotEmpty())

        val ktFiles = UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, viewerRoots)
        assertTrue("Expected Kotlin files across manifest viewer roots", ktFiles.size >= 55)

        var localizedCount = 0
        var hardcodedEnglishCount = 0
        var conditionalHardcodedCount = 0
        var localVarHardcodedCount = 0
        var uploadFlowLocalVarCount = 0
        var rawMappedEnumLabelCount = 0
        var hardcodedUiFallbackCount = 0
        val offenders = mutableListOf<String>()
        val conditionalOffenders = mutableListOf<String>()
        val localVarOffenders = mutableListOf<String>()
        val uploadFlowLocalVarOffenders = mutableListOf<String>()
        val rawMappedEnumLabelOffenders = mutableListOf<String>()
        val hardcodedUiFallbackOffenders = mutableListOf<String>()
        val uploadFlowFiles = setOf(
            "AssetUploadPreviewCards.kt",
            "AssetUploadBulkQueue.kt",
            "AssetUploadBulkIngestionAndQuotes.kt",
            "AssetUploadBulkController.kt",
            "MeshUploadDialog.kt",
        )
        val uiCanonicalPrefixes = uiRoots.map { it.canonicalPath + File.separator }

        for ((repoRelPath, file) in ktFiles) {
            val src = file.readText()
            localizedCount += localizedCallRegex.findAll(src).count()
            for (raw in findNonExemptTextLiterals(src)) {
                hardcodedEnglishCount++
                if (offenders.size < 15) {
                    offenders += "$repoRelPath: \"$raw\""
                }
            }
            for (raw in findNonExemptConditionalTextLiterals(src)) {
                conditionalHardcodedCount++
                if (conditionalOffenders.size < 15) {
                    conditionalOffenders += "$repoRelPath: \"$raw\""
                }
            }
            for (raw in findNonExemptLocalVariableTextLiterals(src)) {
                localVarHardcodedCount++
                if (localVarOffenders.size < 15) {
                    localVarOffenders += "$repoRelPath: $raw"
                }
                if (file.name in uploadFlowFiles) {
                    uploadFlowLocalVarCount++
                    uploadFlowLocalVarOffenders += "$repoRelPath: $raw"
                }
            }
            for (raw in findRawMappedEnumLabelFormatArgs(src)) {
                rawMappedEnumLabelCount++
                if (rawMappedEnumLabelOffenders.size < 15) {
                    rawMappedEnumLabelOffenders += "$repoRelPath: $raw"
                }
            }
            val canonicalPath = file.canonicalPath
            if (uiCanonicalPrefixes.any { canonicalPath.startsWith(it) }) {
                for (raw in findHardcodedUiFallbackLiterals(src)) {
                    hardcodedUiFallbackCount++
                    if (hardcodedUiFallbackOffenders.size < 15) {
                        hardcodedUiFallbackOffenders += "$repoRelPath: $raw"
                    }
                }
            }
        }

        val total = localizedCount + hardcodedEnglishCount
        assertTrue("Expected localized string calls across viewer files", total > 0)
        val coverage = localizedCount.toDouble() / total.toDouble()
        val maxAllowed = 0
        val maxLocalVarRatchet = 9

        assertTrue(
            "Upload-flow files must have zero hardcoded local-variable Text literals " +
                "(found $uploadFlowLocalVarCount): $uploadFlowLocalVarOffenders",
            uploadFlowLocalVarCount == 0,
        )
        assertTrue(
            "Mapped core enums (PrimPreset, McpToolCategory, WearableType) must use @StringRes labelRes() " +
                "instead of raw .label in formatted UI strings (found $rawMappedEnumLabelCount): " +
                "$rawMappedEnumLabelOffenders",
            rawMappedEnumLabelCount == 0,
        )
        assertTrue(
            "UI files must not hardcode English fallback nouns in ifBlank or ?: expressions " +
                "(found $hardcodedUiFallbackCount): $hardcodedUiFallbackOffenders",
            hardcodedUiFallbackCount == 0,
        )

        assertTrue(
            "Hardcoded English Text literals exceeded guardrail of $maxAllowed " +
                "(coverage=${"%.2f".format(coverage * 100.0)}%, $localizedCount / $total; " +
                "$hardcodedEnglishCount hardcoded English Text literals; " +
                "$conditionalHardcodedCount conditional/dynamic Text literals; " +
                "$localVarHardcodedCount/$maxLocalVarRatchet local-variable Text literals). " +
                "Sample offenders: $offenders; conditional offenders: $conditionalOffenders; " +
                "local-variable offenders: $localVarOffenders",
            hardcodedEnglishCount <= maxAllowed &&
                conditionalHardcodedCount == 0 &&
                localVarHardcodedCount <= maxLocalVarRatchet,
        )
    }

    @Test
    fun coreSurfacesUseStringResourcesAndDebugEnablesPseudoLocales() {
        // GraphicsSettingsSection/GraphicsSettingsTabs/RenderEngineStatusCard moved to feature-settings.
        val uiPackageSrc = KotlinPackageSourceLookup.readPackageSources(
            "app" to "app.linkpoint.viewer.ui",
            "feature-settings" to "app.linkpoint.viewer.ui",
        )
        assertTrue("NavDestination enum must expose @StringRes labelRes", uiPackageSrc.contains("val labelRes: Int"))
        assertTrue("Root must resolve strings via stringResource", uiPackageSrc.contains("stringResource("))

        assertTrue("GraphicsSettingsSection must resolve engine.displayNameRes", uiPackageSrc.contains("stringResource(engine.displayNameRes)"))
        assertTrue("GraphicsSettingsSection must resolve engine.subtitleRes", uiPackageSrc.contains("stringResource(engine.subtitleRes)"))
        assertTrue("GraphicsSettingsSection must format RenderFallbackReason via formatLocalized", uiPackageSrc.contains("fallbackReason.formatLocalized()"))

        val worldSrc = listOf(
            "src/main/kotlin/app/linkpoint/viewer/ui/WorldScreen.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/WorldTopCenterBannerSlot.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/WorldZenToggleAndRenderReasons.kt",
        ).joinToString("\n") { resolveAppFile(it).readText() }
        assertTrue("WorldScreen must define RenderFallbackReason.formatLocalized", worldSrc.contains("fun RenderFallbackReason.formatLocalized()"))
        assertTrue("WorldScreen fallback banner must format fallbackReason via stringResource", worldSrc.contains("R.string.render_fallback_running_gles"))
        assertFalse(
            "WorldScreen fallback banner must not hardcode raw English fallback sentence",
            worldSrc.contains("Running on OpenGL ES (\${renderBackendStatus.detectedGlesLabel})."),
        )

        for (surfacePath in listOf(
            "src/main/kotlin/app/linkpoint/viewer/ui/AnimationExplorerPanel.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/AreaSearchPanel.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/AreaSearchFilterSheet.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/AreaSearchResultRow.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/ChatTranscriptList.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/CustomThemeStudioSection.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/GestureEditorDialog.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/GestureStepEditorDialogs.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/GesturesScreen.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/GridSearchScreen.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/GridSearchFiltersSection.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/GridSearchResultsSection.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/GridSearchInspectorSheets.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/GroupAndSecondarySheetsSection.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/EventInspectorSheetSection.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/GridSearchDetailDialogs.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/InventoryScreen.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/InventoryScreenActionRunners.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/GroupsScreen.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/InventoryActionBottomSheet.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/InventoryContentListSection.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/InventoryFolderAndItemRows.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/InventoryLandmarkInspectorSheet.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/InventoryFilterSheet.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/InventoryActionSheetRows.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/InventoryActionSheetHeaderAndClipboard.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/GroupsRolesSubView.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/InventoryDestinationFolderPickerDialog.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/GroupsActiveTitleBanner.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/GroupsListAndDialogsHost.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/GroupDetailView.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/GroupDetailItems.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/GroupActiveRoleCard.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/GridSplashPanel.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/LindenPaymentModal.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/ObjectBuySheet.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/PipBoyInventoryTerminal.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/PipBoyInventoryInspectorPane.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/PipBoyInventoryRowsAndControls.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/PipBoyInventoryCommandBar.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/components/SkinSwitchControl.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/update/UpdateGate.kt",
        )) {
            val file = resolveAppFile(surfacePath)
            val src = file.readText()
            assertTrue("${file.name} must resolve UI strings via stringResource(", src.contains("stringResource("))
            val hardcoded = findNonExemptTextLiterals(src)
            assertTrue(
                "${file.name} must contain zero non-exempt hardcoded English Text literals (found ${hardcoded.size}: ${hardcoded.take(5)})",
                hardcoded.isEmpty(),
            )
            val buildStringOffenders = findNonExemptBuildStringLiterals(src)
            assertTrue(
                "${file.name} must contain zero non-exempt hardcoded English buildString literals (found ${buildStringOffenders.size}: ${buildStringOffenders.take(5)})",
                buildStringOffenders.isEmpty(),
            )
            val chipLabelOffenders = findChipLabelTextCalls(src)
            assertTrue(
                "${file.name} must not render raw chip.label inside Text(...) (found ${chipLabelOffenders.size}: ${chipLabelOffenders.take(5)})",
                chipLabelOffenders.isEmpty(),
            )
            val assetTypeOffenders = findOmittedContextAssetTypeLabelCalls(src)
            assertTrue(
                "${file.name} must pass Context to InventoryActionLogic.assetTypeLabel (found ${assetTypeOffenders.size}: ${assetTypeOffenders.take(5)})",
                assetTypeOffenders.isEmpty(),
            )
        }

        val gradleSrc = resolveAppFile("build.gradle.kts").readText()
        assertTrue("Debug buildType must enable pseudolocales (en-rXA)", gradleSrc.contains("isPseudoLocalesEnabled = true"))
    }

    @Test
    fun wrapperAccessibilityAndSnackbarHardcodedLiteralsStayWithinRatchet() {
        val repoRoot = UiSourceRootManifest.resolveRepoRoot()
        val viewerRoots = UiSourceRootManifest.resolveViewerRoots(repoRoot)
        assertTrue("Manifest viewer roots must not be empty", viewerRoots.isNotEmpty())

        val ktFiles = UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, viewerRoots)

        var totalHardcoded = 0
        val breakdown = linkedMapOf<String, Int>().apply {
            for (spec in monitoredWrapperSpecs) {
                put(spec.callName, 0)
            }
            put("contentDescription", 0)
            put("paneTitle", 0)
            put("stateDescription", 0)
            put("onClickLabel", 0)
        }
        val sampleOffenders = mutableListOf<String>()

        for ((repoRelPath, file) in ktFiles) {
            val src = file.readText()
            val fileHits = findWrapperAndAccessibilityHardcodedLiterals(src)
            for ((category, literals) in fileHits) {
                for (literal in literals) {
                    totalHardcoded++
                    breakdown[category] = breakdown.getValue(category) + 1
                    if (sampleOffenders.size < 20) {
                        sampleOffenders += "$repoRelPath/$category: $literal"
                    }
                }
            }
        }

        val maxAllowed = 0
        assertTrue(
            "Hardcoded English literals in wrapper composables, accessibility semantics, and showSnackbar " +
                "exceeded ratchet ceiling of $maxAllowed (found $totalHardcoded; breakdown=$breakdown; " +
                "samples=$sampleOffenders). " +
                "Extract new strings to values/strings_*.xml instead of adding hardcoded English literals.",
            totalHardcoded <= maxAllowed,
        )
    }

    @Test
    fun tier1LocalePacksHaveFullKeyPluralAndPlaceholderParity() {
        val gradleFile = resolveAppFile("build.gradle.kts")
        assertTrue("Expected app/build.gradle.kts at ${gradleFile.path}", gradleFile.isFile)
        val gradleText = gradleFile.readText()
        assertTrue(
            "app/build.gradle.kts must enable automatic per-app localeConfig generation (generateLocaleConfig = true)",
            Regex("""generateLocaleConfig\s*=\s*true""").containsMatchIn(gradleText),
        )

        val resDir = resolveAppFile("src/main/res")
        val resourcesProps = File(resDir, "resources.properties")
        assertTrue("Expected app/src/main/res/resources.properties", resourcesProps.isFile)
        assertTrue(
            "app/src/main/res/resources.properties must declare unqualifiedResLocale=en",
            resourcesProps.readLines().any { it.trim() == "unqualifiedResLocale=en" },
        )

        val baseDir = File(resDir, "values")
        val xmlFiles = discoverBaseStringCatalogs(baseDir)
        assertTier1CatalogParity(resDir, xmlFiles)
    }

    @Test
    fun indirectEnumLabelAndUiFallbackScannersDetectLeaksAndAllowLocalizedForms() {
        val leakyEnumSrc = """
            val a = resources.getString(R.string.world_build_studio_status_changed_shape, preset.label)
            val b = stringResource(R.string.settings_mcp_hud_wants_to_run, pending.clientName, pending.toolTitle, pending.category.label)
            val c = LocalizedStringSpec(R.string.core_notice_rlva_remove_wearable_restricted, listOf(wearableType.label))
            val d = LocalizedStringSpec(R.string.core_notice_cannot_remove_required_body_part_named, listOf(type.label))
        """.trimIndent()
        val enumHits = findRawMappedEnumLabelFormatArgs(leakyEnumSrc)
        assertEquals(4, enumHits.size)

        val localizedEnumSrc = """
            val a = resources.getString(R.string.world_build_studio_status_changed_shape, resources.getString(preset.labelRes()))
            val b = stringResource(R.string.settings_mcp_hud_wants_to_run, pending.clientName, pending.toolTitle, stringResource(pending.category.labelRes()))
            val c = LocalizedStringSpec(R.string.core_notice_rlva_remove_wearable_restricted, listOf(LocalizedStringSpec(wearableType.labelRes())))
        """.trimIndent()
        assertEquals(emptyList<String>(), findRawMappedEnumLabelFormatArgs(localizedEnumSrc))

        val leakyFallbackSrc = """
            val a = name.ifBlank { "Resident" }
            val b = dest.name.ifBlank { "My Inventory" }
            val c = label ?: "Folder"
        """.trimIndent()
        assertEquals(3, findHardcodedUiFallbackLiterals(leakyFallbackSrc).size)

        val localizedFallbackSrc = """
            val a = name.ifBlank { residentFallback }
            val b = dest.name.ifBlank { ctx.getString(FeatureInventoryR.string.inventory_picker_root_my_inventory) }
            val c = label ?: folderFallback
        """.trimIndent()
        assertEquals(emptyList<String>(), findHardcodedUiFallbackLiterals(localizedFallbackSrc))
    }

    @Test
    fun modelLayerUsesStringResAndSealedRenderFallbackReason() {
        val engineSrc = loadPackage("viewer-contracts", "app.linkpoint.viewer.world")
        assertTrue("RenderEngineBackend must expose @StringRes displayNameRes", engineSrc.contains("displayNameRes: Int"))
        assertTrue("RenderEngineBackend must expose @StringRes subtitleRes", engineSrc.contains("subtitleRes: Int"))
        assertTrue("WorldRenderEngine must annotate resource IDs with @StringRes", engineSrc.contains("StringRes"))
        assertFalse(
            "RenderEngineBackend must not embed raw English summary prose",
            engineSrc.contains("Physically based PBR materials"),
        )

        // RenderFallbackReason lives in viewer-contracts; probe usages stay in world.
        val probeSrc = KotlinPackageSourceLookup.readPackageSources(
            "viewer-contracts" to "app.linkpoint.viewer.world",
            "world" to "app.linkpoint.viewer.world",
        )
        assertTrue("RenderBackendProbe must define sealed RenderFallbackReason", probeSrc.contains("sealed interface RenderFallbackReason"))
        assertTrue("RenderFallbackReason must include GlesVersionTooLow", probeSrc.contains("data class GlesVersionTooLow("))
        assertTrue("RenderFallbackReason must include FilamentInitFailed", probeSrc.contains("data class FilamentInitFailed("))
        assertFalse(
            "RenderBackendProbe must not embed raw English GLES fallback sentences",
            probeSrc.contains("This device reports OpenGL ES"),
        )
        assertFalse(
            "RenderBackendProbe must not embed raw English Filament init failure sentences",
            probeSrc.contains("Filament could not initialize on this GPU"),
        )

        // CustomTheme model layer uses @StringRes IDs and typed ThemeValidationError without Context.
        assertTrue(
            "EditableThemeToken must expose non-zero @StringRes labelRes",
            CustomThemeCodec.EDITABLE_THEME_TOKENS.isNotEmpty() &&
                CustomThemeCodec.EDITABLE_THEME_TOKENS.all { it.labelRes != 0 },
        )
        assertTrue(
            "ThemeContrastPair must expose non-zero @StringRes labelRes",
            CustomThemeCodec.CUSTOM_THEME_CONTRAST_PAIRS.isNotEmpty() &&
                CustomThemeCodec.CUSTOM_THEME_CONTRAST_PAIRS.all { it.labelRes != 0 },
        )
        assertEquals(
            Int::class.java,
            EditableThemeToken::class.java.getDeclaredField("labelRes").type,
        )
        assertEquals(
            Int::class.java,
            ThemeContrastPair::class.java.getDeclaredField("labelRes").type,
        )
        assertEquals(
            Int::class.java,
            ThemeContrastWarning::class.java.getDeclaredField("labelRes").type,
        )
        val validationErrors = CustomThemeCodec.validateThemeJson("").errors
        assertEquals(listOf(ThemeValidationError.EmptyInput), validationErrors)
        val validationErrorVariants = ThemeValidationError::class.java.declaredClasses
            .filter { ThemeValidationError::class.java.isAssignableFrom(it) }
        assertTrue(
            "ThemeValidationError must be an interface declaring all 9 error variants",
            ThemeValidationError::class.java.isInterface && validationErrorVariants.size == 9,
        )

        // PBR pack upload model layer exposes @StringRes stage/slot IDs and typed failure reasons.
        assertTrue(
            "PbrPackMapSlot must expose non-zero @StringRes labelRes for every slot",
            PbrPackMapSlot.entries.isNotEmpty() && PbrPackMapSlot.entries.all { it.labelRes != 0 },
        )
        assertEquals(
            Int::class.java,
            PbrPackMapSlot::class.java.getDeclaredField("labelRes").type,
        )
        assertFalse(
            "PbrPackMapSlot must not declare a hardcoded English label field",
            PbrPackMapSlot::class.java.declaredFields.any { it.name == "label" },
        )
        assertTrue(
            "PbrPackUploadStage must expose non-zero @StringRes labelRes for every stage",
            PbrPackUploadStage.entries.size == 4 && PbrPackUploadStage.entries.all { it.labelRes != 0 },
        )
        assertEquals(
            Int::class.java,
            PbrPackUploadStage::class.java.getDeclaredField("labelRes").type,
        )
        val pbrFailureVariants = PbrPackUploadFailureReason::class.java.declaredClasses
            .filter { PbrPackUploadFailureReason::class.java.isAssignableFrom(it) }
        assertTrue(
            "PbrPackUploadFailureReason must be a sealed interface declaring all 5 failure variants",
            PbrPackUploadFailureReason::class.java.isInterface && pbrFailureVariants.size == 5,
        )
        val samplePbrReasons: List<PbrPackUploadFailureReason> = listOf(
            PbrPackUploadFailureReason.MissingTextureQuote,
            PbrPackUploadFailureReason.MissingTexturePayload,
            PbrPackUploadFailureReason.IncompleteTextureSet,
            PbrPackUploadFailureReason.MissingMaterialQuote,
            PbrPackUploadFailureReason.TransportError(IllegalStateException("test")),
        )
        assertTrue(
            "All PbrPackUploadFailureReason variants must resolve non-zero @StringRes messageRes",
            samplePbrReasons.all { it.messageRes != 0 },
        )
    }

    @Test
    fun assetTypeFilterChipsExposeStringResourcesAndIndirectLocalizationDetectorsCatchRegressions() {
        assertEquals(
            "Expected all 10 ASSET_TYPE_FILTER_CHIPS entries",
            10,
            InventoryActionLogic.ASSET_TYPE_FILTER_CHIPS.size,
        )
        assertTrue(
            "Every AssetTypeFilterChip must carry a non-zero @StringRes labelRes",
            InventoryActionLogic.ASSET_TYPE_FILTER_CHIPS.all { it.labelRes != 0 },
        )
        assertEquals(
            Int::class.java,
            AssetTypeFilterChip::class.java.getDeclaredField("labelRes").type,
        )

        val badBuildString = """
            val subtitle = buildString {
                append("Worn · layer")
                append(" · ")
                append("Attached · ")
            }
        """.trimIndent()
        assertEquals(
            listOf("Worn · layer", "Attached · "),
            findNonExemptBuildStringLiterals(badBuildString),
        )
        assertTrue(
            findNonExemptBuildStringLiterals(
                """
                val subtitle = buildString {
                    append(localizedLabel)
                    append(" · ")
                }
                """.trimIndent(),
            ).isEmpty(),
        )

        val badChipText = """
            ThemedChip(label = { Text(chip.label, maxLines = 1) })
        """.trimIndent()
        assertEquals(listOf("chip.label"), findChipLabelTextCalls(badChipText))
        assertTrue(
            findChipLabelTextCalls("""ThemedChip(label = { Text(stringResource(chip.labelRes)) })""").isEmpty(),
        )

        val badAssetTypeCalls = """
            val a = InventoryActionLogic.assetTypeLabel(inv, item)
            val b = InventoryActionLogic.assetTypeLabel(item.assetType)
            val c = InventoryActionLogic.assetTypeLabelEnglish(item.assetType)
        """.trimIndent()
        assertEquals(3, findOmittedContextAssetTypeLabelCalls(badAssetTypeCalls).size)
        assertTrue(
            findOmittedContextAssetTypeLabelCalls(
                """
                val a = InventoryActionLogic.assetTypeLabel(inv, item, context)
                val b = InventoryActionLogic.assetTypeLabel(item.assetType, LocalContext.current)
                val c = InventoryActionLogic.assetTypeLabel(inv, item, ctx)
                """.trimIndent(),
            ).isEmpty(),
        )
    }

    @Test
    fun expandedGuardrailCatchesAllNewAccessibilityAndWrapperConstructs() {
        assertTrue(
            "Interpolated phrase starting with exempt token must be flagged as non-exempt English",
            isNonExemptEnglishLiteral("Select \$objName"),
        )
        assertFalse(
            "Standalone exempt token 'Select' must remain exempt",
            isNonExemptEnglishLiteral("Select"),
        )

        val syntheticCases = mapOf(
            "contentDescription" to """Icon(Icons.Filled.PlayArrow, contentDescription = if (playing) "Pause" else "Play")""",
            "paneTitle" to """Modifier.semantics { paneTitle = if (failed) "Teleport failed" else "Teleport progress" }""",
            "stateDescription" to """Modifier.semantics { stateDescription = if (expanded) "Expanded" else "Minimized" }""",
            "onClickLabel" to """Modifier.clickable(onClickLabel = "Switch to shout range") {}""",
            "CustomAccessibilityAction" to """CustomAccessibilityAction("Select ${'$'}objName") { true }""",
            "onClick" to """Modifier.semantics { onClick(label = "Map Left Trigger") { true } }""",
            "LinkpointLoadingState" to """LinkpointLoadingState(label = "Loading pick details…")""",
            "LinkpointStateBlock" to """LinkpointStateBlock(message = "Waiting for region data.")""",
            "ConfirmDestructiveDialog" to """ConfirmDestructiveDialog(title = "Delete item", message = "Are you sure?", confirmLabel = "Delete", onConfirm = {}, onDismiss = {})""",
            "ThemedInlineStatusBanner" to """ThemedInlineStatusBanner(message = "Connection lost.")""",
            "TranscriptList" to """TranscriptList(messages = emptyList(), emptyMessage = "Nothing yet.", clipboardLabel = "Chat", rowTestTagPrefix = "row_")""",
            "DirectionalPadButton" to """DirectionalPadButton("Forward", onPress = {}, onRelease = {})""",
            "FlagToggle" to """FlagToggle("Physical", checked = false, enabled = true, onToggle = {})""",
            "PipBoyTelemetryCell" to """PipBoyTelemetryCell("POWER", "ON")""",
            "EepSliderRow" to """EepSliderRow("Day Length", value = 4f, range = 1f..24f, onChange = {})""",
            "SubViewEntry" to """SubViewEntry("land", "Land & L${'$'}")""",
            "ShapeSlider" to """ShapeSlider("Height", value = 50, onChange = {})""",
            "SettingsAccentBadge" to """SettingsAccentBadge(text = if (enabled) "3D HUD: ON" else "3D HUD: OFF", accent = Color.Green)""",
            "TelemetryStatRow" to """TelemetryStatRow("Source Format", "RIFF WAVE (.wav)")""",
            "runConnectedSessionAction" to """runConnectedSessionAction(host, disconnectedMessage = "Not connected to grid.") {}""",
        )

        for ((expectedCategory, snippet) in syntheticCases) {
            val hits = findWrapperAndAccessibilityHardcodedLiterals(snippet)
            assertTrue(
                "Expected synthetic hardcoded literal for '$expectedCategory' to be flagged, got $hits",
                hits[expectedCategory].orEmpty().isNotEmpty(),
            )
        }

        val subViewShortLabelHits = findWrapperAndAccessibilityHardcodedLiterals(
            """SubViewEntry(id = "marketplace", labelRes = FeatureInventoryR.string.inventory_tab_marketplace, shortLabel = "Marketplace")""",
        )
        assertTrue(
            "Expected hardcoded SubViewEntry shortLabel to be flagged, got $subViewShortLabelHits",
            subViewShortLabelHits["SubViewEntry"].orEmpty().isNotEmpty(),
        )

        val telemetryNamedValueHits = findWrapperAndAccessibilityHardcodedLiterals(
            """TelemetryStatRow(label = stringResource(R.string.commerce_upload_stat_format), value = "Encoding…")""",
        )
        assertTrue(
            "Expected hardcoded TelemetryStatRow value to be flagged, got $telemetryNamedValueHits",
            telemetryNamedValueHits["TelemetryStatRow"].orEmpty().isNotEmpty(),
        )

        val localWhenBindingSnippet = """
            @Composable
            fun SampleTray(uploading: Boolean) {
                val confirmLabel = when {
                    uploading -> "Uploading…"
                    else -> "Confirm Free Upload"
                }
                Text(text = confirmLabel)
            }
        """.trimIndent()
        val localWhenHits = findNonExemptLocalVariableTextLiterals(localWhenBindingSnippet)
        assertTrue(
            "Expected local val when-expression bound to Text(text = confirmLabel) to be flagged, got $localWhenHits",
            localWhenHits.size == 2,
        )

        val destructuredBindingSnippet = """
            @Composable
            fun SampleBadge(stage: Int) {
                val (label, tint) = when (stage) {
                    0 -> "Idle" to Color.Gray
                    else -> "Error" to Color.Red
                }
                Text(text = label, color = tint)
            }
        """.trimIndent()
        val destructuredHits = findNonExemptLocalVariableTextLiterals(destructuredBindingSnippet)
        assertTrue(
            "Expected destructured local val (label, tint) bound to Text(text = label) to be flagged, got $destructuredHits",
            destructuredHits.size == 2,
        )

        val localizedLocalBindingSnippet = """
            @Composable
            fun CleanTray(uploading: Boolean) {
                val confirmLabel = if (uploading) {
                    stringResource(R.string.upload_quote_badge_uploading)
                } else {
                    stringResource(R.string.commerce_upload_cta_confirm_free)
                }
                Text(text = confirmLabel)
            }
        """.trimIndent()
        assertTrue(
            "Expected localized local val binding to pass cleanly",
            findNonExemptLocalVariableTextLiterals(localizedLocalBindingSnippet).isEmpty(),
        )
    }

    @Test
    fun domainStringResourcesAreValidPositionalAndCompletePlurals() {
        val valuesDir = resolveAppFile("src/main/res/values")
        val allXmlFiles = discoverBaseStringCatalogs(valuesDir)

        val factory = DocumentBuilderFactory.newInstance()
        val seenKeys = mutableMapOf<String, String>()
        val unnumberedFormatRegex = Regex("""(?<!%)%(?!%|\d+\$)[sdfoxegac]""")

        var totalStrings = 0
        var totalPlurals = 0

        for (fileName in allXmlFiles) {
            val xmlFile = File(valuesDir, fileName)
            assertTrue("Expected string resource file: ${xmlFile.path}", xmlFile.isFile)
            val doc = factory.newDocumentBuilder().parse(xmlFile)
            val children = doc.documentElement.childNodes
            val orderedEntries = mutableListOf<Pair<String, String>>()
            for (i in 0 until children.length) {
                val node = children.item(i) as? Element ?: continue
                val name = node.getAttribute("name")
                assertTrue("Resource in $fileName must have a name", name.isNotBlank())
                orderedEntries += name to node.tagName
                val keyId = "${node.tagName}:$name"
                val prev = seenKeys.put(keyId, fileName)
                assertTrue("Duplicate resource $keyId in $prev and $fileName", prev == null)

                when (node.tagName) {
                    "string" -> {
                        totalStrings++
                        val text = node.textContent ?: ""
                        if (node.getAttribute("formatted") != "false") {
                            assertFalse(
                                "Unnumbered format specifier in $fileName/$name: \"$text\"",
                                unnumberedFormatRegex.containsMatchIn(text),
                            )
                        }
                    }

                    "plurals" -> {
                        totalPlurals++
                        val items = node.getElementsByTagName("item")
                        val quantities = mutableSetOf<String>()
                        for (j in 0 until items.length) {
                            val item = items.item(j) as Element
                            quantities += item.getAttribute("quantity")
                            val text = item.textContent ?: ""
                            assertFalse(
                                "Unnumbered format specifier in plurals $fileName/$name: \"$text\"",
                                unnumberedFormatRegex.containsMatchIn(text),
                            )
                        }
                        assertTrue("Plurals $fileName/$name must define 'one' quantity", "one" in quantities)
                        assertTrue("Plurals $fileName/$name must define 'other' quantity", "other" in quantities)
                    }
                }
            }
            val outOfOrder = findOutOfOrderKeys(orderedEntries)
            assertTrue(
                "Keys in values/$fileName are not alphabetically sorted (${outOfOrder.take(5)}). " +
                    "Run: python3 tools/ci/sort_string_catalogs.py --fix",
                outOfOrder.isEmpty(),
            )
        }

        assertTrue("Expected >= 400 extracted strings across domain XML files (found $totalStrings)", totalStrings >= 400)
        assertTrue("Expected >= 5 plurals entries across XML files (found $totalPlurals)", totalPlurals >= 5)
    }

    @Test
    fun settingsCatalogHasFullTier1ParityAndSemanticQuality() {
        val resDir = resolveAppFile("src/main/res")
        Assume.assumeTrue(
            "Split values/strings_settings.xml required for isolated settings catalog parity",
            !isExplicitSlimExport(resDir),
        )
        assertTier1CatalogParity(resDir, listOf("strings_settings.xml"))
    }

    @Test
    fun antiEnglishPassthroughValidatorRejectsCopiedEnglishStringsAndPlurals() {
        val baseStrings = mapOf(
            "sample_greeting" to "Welcome to Second Life",
            "sample_brand" to "Second Life",
            "sample_case_punct" to "Close purchase preview",
            "sample_trailing_period" to "Beacon",
            "sample_punctuation_template" to "%1\$s. %2\$s",
        )
        val basePlurals = mapOf(
            "sample_items" to setOf("%1\$d item", "%1\$d items"),
            "sample_cognate_plural" to setOf("%1\$d participant", "%1\$d participants"),
        )
        val allowlist = mapOf(
            "global" to setOf("string:sample_brand"),
            "values-fr" to setOf("plurals:sample_cognate_plural[one]"),
        )

        val violations = findEnglishPassthroughViolations(
            localeDirName = "values-fr",
            fileName = "strings.xml",
            localizedStrings = mapOf(
                "sample_greeting" to "Welcome to Second Life",
                "sample_brand" to "Second Life",
                "sample_case_punct" to "Close Purchase Preview",
                "sample_trailing_period" to "Beacon.",
                "sample_punctuation_template" to "%1\$s. %2\$s",
            ),
            localizedPlurals = mapOf(
                "sample_items" to mapOf("one" to "%1\$d item", "other" to "%1\$d objets"),
                "sample_cognate_plural" to mapOf("one" to "%1\$d participant", "other" to "%1\$d participants"),
            ),
            baseStrings = baseStrings,
            basePlurals = basePlurals,
            allowlist = allowlist,
        )

        assertEquals(
            listOf(
                "values-fr/strings.xml:string:sample_greeting (\"Welcome to Second Life\")",
                "values-fr/strings.xml:string:sample_case_punct (\"Close Purchase Preview\")",
                "values-fr/strings.xml:string:sample_trailing_period (\"Beacon.\")",
                "values-fr/strings.xml:plurals:sample_items[one] (\"%1\$d item\")",
                "values-fr/strings.xml:plurals:sample_cognate_plural[other] (\"%1\$d participants\")",
            ),
            violations,
        )
    }

    @Test
    fun semanticQualityValidatorsRejectAllCorruptionClasses() {
        val rawXml = """
            <resources>
                <string name="bad_amp">Conexión &amp;amp; fondo</string>
                <string name="bad_gt">Sonidos &amp;gt; texto</string>
                <string name="bad_lt">A &amp;lt; B</string>
                <string name="bad_quot">&amp;quot;Hola&amp;quot;</string>
                <string name="bad_apos">l&amp;apos;état</string>
                <string name="good_entity">Conexión &amp; fondo</string>
            </resources>
        """.trimIndent()
        val entityViolations = findRawXmlEntityViolations("values-es", "strings_settings.xml", rawXml)
        assertEquals(5, entityViolations.size)
        assertTrue(entityViolations.all { "[double_escaped_entity]" in it })
        assertTrue(entityViolations.any { "bad_amp" in it })
        assertTrue(entityViolations.any { "bad_gt" in it })
        assertTrue(entityViolations.any { "bad_lt" in it })
        assertTrue(entityViolations.any { "bad_quot" in it })
        assertTrue(entityViolations.any { "bad_apos" in it })

        val esViolations = findSemanticQualityViolations(
            localeDirName = "values-es",
            fileName = "strings_settings.xml",
            localizedStrings = mapOf(
                "amp_quote" to "Conexión \\\" Antecedentes \\\"",
                "downgraded_wss" to "URL cifrada (ws://)",
                "placeholder_only" to "(%1\$s)",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "amp_quote" to "Connection & Background",
                "downgraded_wss" to "Encrypted URL (wss://)",
                "placeholder_only" to "Allowed (%1\$s)",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertTrue(esViolations.any { "[amp_to_quote]" in it && "amp_quote" in it })
        assertTrue(esViolations.any { "[uri_scheme:wss://]" in it && "downgraded_wss" in it })
        assertTrue(esViolations.any { "[placeholder_only]" in it && "placeholder_only" in it })

        val deCaseViolations = findSemanticQualityViolations(
            localeDirName = "values-de",
            fileName = "strings_shell.xml",
            localizedStrings = mapOf(
                "scheme_case" to "Tippen Sie auf Secondlife:// oder Hop://",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "scheme_case" to "Tap secondlife:// or hop://",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertTrue(deCaseViolations.any { "[uri_scheme:secondlife://]" in it })
        assertTrue(deCaseViolations.any { "[uri_scheme:hop://]" in it })

        val koViolations = findSemanticQualityViolations(
            localeDirName = "values-ko",
            fileName = "strings.xml",
            localizedStrings = mapOf(
                "unk_token" to "중간 ⁇",
                "hearts" to "ღ♥ღ❤️❤️❤️❤️ღ♥ღ",
                "asterisks" to "* * *",
                "word_loop" to "배터리 보호기가 활성화된 동안 일시적으로 일시적으로 일시적으로 중지됩니다.",
                "char_loop" to "의 의 의",
                "missing_script" to "Rebaking …",
                "mangled_wss" to "TLS (https:// 또는 wsss://)",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "unk_token" to "Med",
                "hearts" to "Animations",
                "asterisks" to "Connection",
                "word_loop" to "Paused while Battery Saver is enabled.",
                "char_loop" to "Owner",
                "missing_script" to "Rebaking…",
                "mangled_wss" to "TLS (https:// or wss://)",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertTrue(koViolations.any { "[u2047_unk]" in it && "unk_token" in it })
        assertTrue(koViolations.any { "[symbol_hallucination]" in it && "hearts" in it })
        assertTrue(koViolations.any { "[asterisk_only]" in it && "asterisks" in it })
        assertTrue(koViolations.any { "[repetition_loop]" in it && "word_loop" in it })
        assertTrue(koViolations.any { "[repetition_loop]" in it && "char_loop" in it })
        assertTrue(koViolations.any { "[missing_target_script]" in it && "missing_script" in it })
        assertTrue(koViolations.any { "[uri_scheme:wss://]" in it && "mangled_wss" in it })

        val jaViolations = findSemanticQualityViolations(
            localeDirName = "values-ja",
            fileName = "strings_world.xml",
            localizedStrings = mapOf(
                "paren_echo" to "COPY(COPY) COPY(COPY)",
                "chunk_loop" to "カムカムカム",
                "sep_char_loop" to "ノ ン ン ン",
                "whole_dup" to "すべて すべて",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "paren_echo" to "COPY",
                "chunk_loop" to "Cam",
                "sep_char_loop" to "N",
                "whole_dup" to "All",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertTrue(jaViolations.any { "[paren_echo]" in it && "paren_echo" in it })
        assertTrue(jaViolations.any { "[repetition_loop]" in it && "chunk_loop" in it })
        assertTrue(jaViolations.any { "[repetition_loop]" in it && "sep_char_loop" in it })
        assertTrue(jaViolations.any { "[repetition_loop]" in it && "whole_dup" in it })

        val zhViolations = findSemanticQualityViolations(
            localeDirName = "values-zh-rCN",
            fileName = "strings_settings.xml",
            localizedStrings = mapOf(
                "filament_loop" to "物理基底为PBR材料，相接相接相接相接",
                "cjk_2x_loop" to "神通神通",
                "embedded_en" to "加入%1\$s的会员费为L$%2\$s. Tap Virtuary Jong to go.",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "filament_loop" to "Physically based PBR materials",
                "cjk_2x_loop" to "Avatars",
                "embedded_en" to "Joining %1\$s has a membership fee of L$%2\$s. Tap Confirm Join to proceed.",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertTrue(zhViolations.any { "[repetition_loop]" in it && "filament_loop" in it })
        assertTrue(zhViolations.any { "[repetition_loop]" in it && "cjk_2x_loop" in it })
        assertTrue(zhViolations.any { "[embedded_english]" in it && "embedded_en" in it })

        val ptAndArViolations = findSemanticQualityViolations(
            localeDirName = "values-pt-rBR",
            fileName = "strings_world.xml",
            localizedStrings = mapOf(
                "case_insensitive_2x" to "Vamos, vamos.",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "case_insensitive_2x" to "Tap: Walk · Hold: TP",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertTrue(ptAndArViolations.any { "[repetition_loop]" in it && "case_insensitive_2x" in it })

        val arRtlArrowViolations = findSemanticQualityViolations(
            localeDirName = "values-ar",
            fileName = "strings_commerce.xml",
            localizedStrings = mapOf(
                "unflipped_arrow" to "الرسوم المقدّرة: %1\$s  →  المتبقي: %2\$s",
                "embedded_en_ar" to "المنطقة: %1\$s m2 · Not currently marked for sale",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "unflipped_arrow" to "Quoted Fee: %1\$s  →  Remaining: %2\$s",
                "embedded_en_ar" to "Area: %1\$s m² · Not currently marked for sale",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertTrue(arRtlArrowViolations.any { "[unflipped_rtl_arrow]" in it && "unflipped_arrow" in it })
        assertTrue(arRtlArrowViolations.any { "[embedded_english]" in it && "embedded_en_ar" in it })

        val koMarketplaceExemptViolations = findSemanticQualityViolations(
            localeDirName = "values-ko",
            fileName = "strings.xml",
            localizedStrings = mapOf(
                "exempt_marketplace" to "Second Life Marketplace에서 \"%1\$s\" (ID #%2\$d)을(를) 활성화하시겠습니까?",
                "non_exempt_english" to "Second Life Marketplace에서 Activate this listing now",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "exempt_marketplace" to "Activate \"%1\$s\" (ID #%2\$d) on Second Life Marketplace?",
                "non_exempt_english" to "Activate this listing on Second Life Marketplace?",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertTrue(koMarketplaceExemptViolations.none { "exempt_marketplace" in it })
        assertTrue(koMarketplaceExemptViolations.any { "[embedded_english]" in it && "non_exempt_english" in it })

        val jaPrivacyShieldViolations = findSemanticQualityViolations(
            localeDirName = "values-ja",
            fileName = "strings_social.xml",
            localizedStrings = mapOf(
                "exempt_compound" to "返信は送信されませんでした — プライバシーシールドまたはRLVaによってブロックされました。",
                "genuine_loop" to "返信は送信されませんでした — シーシーまたはRLVaによってブロックされました。",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "exempt_compound" to "Reply not sent — blocked by Privacy Shield or RLVa.",
                "genuine_loop" to "Reply not sent — blocked by Privacy Shield or RLVa.",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertTrue(jaPrivacyShieldViolations.none { "exempt_compound" in it })
        assertTrue(jaPrivacyShieldViolations.any { "[repetition_loop]" in it && "genuine_loop" in it })
    }

    @Test
    fun semanticQualityValidatorsEnforceGlossaryAndArabicPrefixGuardrails() {
        val arBadViolations = findSemanticQualityViolations(
            localeDirName = "values-ar",
            fileName = "strings_settings.xml",
            localizedStrings = mapOf(
                "alif_prefix" to "(أ) تتطلب أوضاع تنعيم الحواف محرك Filament PBR",
                "aa_visa" to "وسائل مكافحة التأشيرات تتطلب محرك Filament PBR",
                "uv_rays" to "تحويل الأشعة فوق البنفسجية والمواد إلى glTF",
                "umbrella_shader" to "تجمع المظلات الذكية المحلية .filamat",
                "insect_bugs" to "لا توجد تقارير حشرية بعد",
                "pastry_paste" to "افتح مجلد الخامات أو المعجنات",
                "free_storage" to "عندما تهبط المخازن مجاناً إلى ما دون العتبة",
                "sim_catalyst" to "في انتظار تأكيد المحفز…",
                "parcel_package" to "ليس لديك إذن لتحرير هذا الطرد",
                "cache_hideout" to "تحذف جميع الملفات المخبأة في %1\$s.",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "alif_prefix" to "Anti-aliasing modes require the Filament PBR engine",
                "aa_visa" to "Anti-aliasing modes require the Filament PBR engine",
                "uv_rays" to "Converting UVs and materials to glTF",
                "umbrella_shader" to "Custom .mat shaders compile natively into .filamat",
                "insect_bugs" to "No bug reports captured yet.",
                "pastry_paste" to "Open your Textures folder or paste a texture UUID below.",
                "free_storage" to "Evicts files when free storage drops below threshold",
                "sim_catalyst" to "Waiting for simulator confirmation…",
                "parcel_package" to "You do not have permission to edit this parcel.",
                "cache_hideout" to "Deletes all cached files in %1\$s.",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertTrue(arBadViolations.any { "[arabic_hallucinated_alif_prefix]" in it && "alif_prefix" in it })
        assertTrue(arBadViolations.any { "[glossary_jargon_mistranslation]" in it && "aa_visa" in it })
        assertTrue(arBadViolations.any { "[glossary_jargon_mistranslation]" in it && "uv_rays" in it })
        assertTrue(arBadViolations.any { "[glossary_jargon_mistranslation]" in it && "umbrella_shader" in it })
        assertTrue(arBadViolations.any { "[glossary_jargon_mistranslation]" in it && "insect_bugs" in it })
        assertTrue(arBadViolations.any { "[glossary_jargon_mistranslation]" in it && "pastry_paste" in it })
        assertTrue(arBadViolations.any { "[glossary_free_or_headroom_mistranslation]" in it && "free_storage" in it })
        assertTrue(arBadViolations.any { "[glossary_ar_domain_mistranslation]" in it && "sim_catalyst" in it })
        assertTrue(arBadViolations.any { "[glossary_ar_domain_mistranslation]" in it && "parcel_package" in it })
        assertTrue(arBadViolations.any { "[glossary_ar_domain_mistranslation]" in it && "cache_hideout" in it })

        // Valid Arabic domain terms and legitimate non-corrupt uses must pass.
        val arGoodViolations = findSemanticQualityViolations(
            localeDirName = "values-ar",
            fileName = "strings_settings.xml",
            localizedStrings = mapOf(
                "valid_eject_on_parcel" to "طرد وتجميد المقيمين في القطع",
                "valid_free_upload" to "رفع مجاني",
                "valid_hideout_non_cache" to "اكتشف المخبأ السري في الجزيرة",
                "valid_domain_terms" to "تم حفظ خصائص قطعة الأرض بتأكيد من المحاكي في ذاكرة التخزين المؤقت.",
                "valid_aa" to "تتطلب أوضاع تنعيم الحواف محرك Filament PBR",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "valid_eject_on_parcel" to "Eject and freeze residents on parcels",
                "valid_free_upload" to "Free Upload",
                "valid_hideout_non_cache" to "Discover the secret hideout on the island",
                "valid_domain_terms" to "Saved parcel properties confirmed by simulator in cache.",
                "valid_aa" to "Anti-aliasing modes require the Filament PBR engine",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertEquals(emptyList<String>(), arGoodViolations)

        // Broadened Arabic insect-stem (حشر) guardrails for bug reports and joysticks.
        val arInsectBad = findSemanticQualityViolations(
            localeDirName = "values-ar",
            fileName = "strings_shell.xml",
            localizedStrings = mapOf(
                "insect_bugs_plural" to "تقرير حشرات",
                "insect_bugs_def" to "تقارير التشخيص عن الحشرات",
                "insect_joystick" to "حشرة فرح الحركة الافتراضية",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "insect_bugs_plural" to "Send bug report",
                "insect_bugs_def" to "Diagnostics & bug reports",
                "insect_joystick" to "Virtual movement joystick",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertEquals(
            setOf(
                """values-ar/strings_shell.xml:string:insect_bugs_plural [glossary_jargon_mistranslation] ("تقرير حشرات")""",
                """values-ar/strings_shell.xml:string:insect_bugs_def [glossary_jargon_mistranslation] ("تقارير التشخيص عن الحشرات")""",
                """values-ar/strings_shell.xml:string:insect_joystick [glossary_jargon_mistranslation] ("حشرة فرح الحركة الافتراضية")""",
            ),
            arInsectBad.toSet(),
        )

        // Unbalanced or inverted parentheses must fail across strings and plurals while valid clarifications pass.
        val parenBadAr = findSemanticQualityViolations(
            localeDirName = "values-ar",
            fileName = "strings_commerce.xml",
            localizedStrings = mapOf(
                "inverted_parens" to "المحتويات )غير متاحة(",
                "unclosed_parens" to "(أضف (غريد",
            ),
            localizedPlurals = mapOf(
                "broken_plural" to mapOf(
                    "zero" to "%1\$d عنصر",
                    "one" to "عنصر واحد (%1\$d",
                    "two" to "عنصران (%1\$d)",
                    "few" to "%1\$d عناصر",
                    "many" to "%1\$d عنصرًا",
                    "other" to "%1\$d عنصر",
                ),
            ),
            baseStrings = mapOf(
                "inverted_parens" to "Contents (unavailable)",
                "unclosed_parens" to "Add Grid",
            ),
            basePlurals = mapOf(
                "broken_plural" to "%1\$d items",
            ),
            allowlist = emptyMap(),
        )
        assertEquals(
            setOf(
                """values-ar/strings_commerce.xml:string:inverted_parens [unbalanced_parentheses] ("المحتويات )غير متاحة(")""",
                """values-ar/strings_commerce.xml:string:unclosed_parens [unbalanced_parentheses] ("(أضف (غريد")""",
                """values-ar/strings_commerce.xml:plurals:broken_plural[one] [unbalanced_parentheses] ("عنصر واحد (%1${'$'}d")""",
            ),
            parenBadAr.toSet(),
        )

        val parenBadEs = findSemanticQualityViolations(
            localeDirName = "values-es",
            fileName = "strings_world.xml",
            localizedStrings = mapOf(
                "size_section" to "Tamaño m)",
                "inverted_es" to ")text(",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "size_section" to "Size (m)",
                "inverted_es" to "Preview (draft)",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertEquals(
            setOf(
                """values-es/strings_world.xml:string:size_section [unbalanced_parentheses] ("Tamaño m)")""",
                """values-es/strings_world.xml:string:inverted_es [unbalanced_parentheses] (")text(")""",
            ),
            parenBadEs.toSet(),
        )

        val parenGoodAr = findSemanticQualityViolations(
            localeDirName = "values-ar",
            fileName = "strings.xml",
            localizedStrings = mapOf(
                "valid_lod" to "عامل تفاصيل الشبكة (LOD)",
                "valid_pack_size" to "حزمة غير متصلة (~30 ميغابايت)",
                "valid_joystick" to "عصا التحكم الافتراضية للحركة",
                "valid_bug_report" to "إرسال تقرير خطأ",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "valid_lod" to "Mesh LOD Factor",
                "valid_pack_size" to "~30 MB offline pack",
                "valid_joystick" to "Virtual movement joystick",
                "valid_bug_report" to "Send bug report",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertEquals(emptyList<String>(), parenGoodAr)

        val zhBadViolations = findSemanticQualityViolations(
            localeDirName = "values-zh-rCN",
            fileName = "strings_commerce.xml",
            localizedStrings = mapOf(
                "zh_geom_uv" to "将 Collada XML 几何美图和紫外线转换为 glTF",
                "zh_rig" to "扫描钻机绑定形状矩阵",
                "zh_aa" to "反变异模式需要 Filament PBR 引擎",
                "zh_shader" to "自定义 .mat 遮蔽器",
                "zh_headroom" to "最小自由磁盘空间前厅：%1\$s",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "zh_geom_uv" to "Converting Collada XML geometries and UVs to glTF",
                "zh_rig" to "Scans rig bind-shape matrices",
                "zh_aa" to "Anti-aliasing modes require the Filament PBR engine",
                "zh_shader" to "Custom .mat shaders",
                "zh_headroom" to "Minimum Free Disk Space Headroom: %1\$s",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertTrue(zhBadViolations.any { "[glossary_jargon_mistranslation]" in it && "zh_geom_uv" in it })
        assertTrue(zhBadViolations.any { "[glossary_jargon_mistranslation]" in it && "zh_rig" in it })
        assertTrue(zhBadViolations.any { "[glossary_jargon_mistranslation]" in it && "zh_aa" in it })
        assertTrue(zhBadViolations.any { "[glossary_jargon_mistranslation]" in it && "zh_shader" in it })
        assertTrue(zhBadViolations.any { "[glossary_free_or_headroom_mistranslation]" in it && "zh_headroom" in it })

        // Legitimate non-UV ultraviolet reference in Chinese must pass.
        val zhGoodViolations = findSemanticQualityViolations(
            localeDirName = "values-zh-rCN",
            fileName = "strings_world.xml",
            localizedStrings = mapOf(
                "ultraviolet_light" to "环境紫外线强度",
                "valid_headroom" to "最小可用磁盘空间余量：%1\$s",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "ultraviolet_light" to "Ambient ultraviolet intensity",
                "valid_headroom" to "Minimum Free Disk Space Headroom: %1\$s",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertEquals(emptyList<String>(), zhGoodViolations)

        // Multi-locale Free Orbit / free storage / Headroom rejections
        val jaBad = findSemanticQualityViolations(
            localeDirName = "values-ja",
            fileName = "strings.xml",
            localizedStrings = mapOf("free_orbit" to "無料の軌道"),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf("free_orbit" to "Free Orbit"),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertTrue(jaBad.any { "[glossary_free_or_headroom_mistranslation]" in it })

        val koBad = findSemanticQualityViolations(
            localeDirName = "values-ko",
            fileName = "strings.xml",
            localizedStrings = mapOf("free_orbit" to "무료 궤도"),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf("free_orbit" to "Free Orbit"),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertTrue(koBad.any { "[glossary_free_or_headroom_mistranslation]" in it })

        val frBad = findSemanticQualityViolations(
            localeDirName = "values-fr",
            fileName = "strings_settings.xml",
            localizedStrings = mapOf("headroom" to "Salle de tête d'espace disque libre minimum : %1\$s"),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf("headroom" to "Minimum Free Disk Space Headroom: %1\$s"),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertTrue(frBad.any { "[glossary_free_or_headroom_mistranslation]" in it })
    }

    @Test
    fun semanticQualityValidatorsRejectPhysicalEquilibriumInFinancialBalanceStrings() {
        val badCases = listOf(
            Triple("values-de", "Insufficient balance: you need %1\$s but have %2\$s.", "Unzureichendes Gleichgewicht: Sie benötigen %1\$s, haben aber %2\$s."),
            Triple("values-es", "Insufficient balance: short by L$ %1\$s", "Equilibrio insuficiente: faltan L$ %1\$s"),
            Triple("values-fr", "Refresh Balance", "Restaurer l'équilibre"),
            Triple("values-pt-rBR", "Balance: %1\$s", "Equilíbrio: %1\$s"),
            Triple("values-zh-rCN", "Live balance & session transfer log", "实时平衡会话传输日志"),
            Triple("values-ar", "Insufficient balance: you need %1\$s but have %2\$s.", "توازن غير كاف: تحتاج إلى %1\$s ولكن لديك %2\$s."),
        )
        for ((localeDirName, baseText, badLocalizedText) in badCases) {
            val violations = findSemanticQualityViolations(
                localeDirName = localeDirName,
                fileName = "strings_commerce.xml",
                localizedStrings = mapOf("sample_balance" to badLocalizedText),
                localizedPlurals = emptyMap(),
                baseStrings = mapOf("sample_balance" to baseText),
                basePlurals = emptyMap(),
                allowlist = emptyMap(),
            )
            assertEquals(
                "Expected [glossary_financial_balance_mistranslation] for $localeDirName",
                listOf("$localeDirName/strings_commerce.xml:string:sample_balance [glossary_financial_balance_mistranslation] (\"$badLocalizedText\")"),
                violations,
            )
        }

        // Non-financial balance strings (photography white balance & graphics tuning) must pass.
        val goodNonFinancialCases = listOf(
            Triple("values-zh-rCN", "White Balance", "白平衡"),
            Triple("values-ar", "White Balance", "توازن اللون الأبيض"),
            Triple(
                "values-fr",
                "Caps decoded world and avatar texture size (clamped to GPU hardware limits) to balance sharpness and memory",
                "Limite la taille décodée des textures du monde et des avatars (selon les limites du GPU) pour équilibrer netteté et mémoire",
            ),
            Triple(
                "values-zh-rCN",
                "Caps decoded world and avatar texture size (clamped to GPU hardware limits) to balance sharpness and memory",
                "限制世界与化身纹理的解码尺寸（受 GPU 硬件上限约束），以平衡清晰度与内存占用",
            ),
            Triple(
                "values-fr",
                "Dynamically balances frame latency and tearing prevention from live display refresh rate, battery/thermal state, and GPU load",
                "Équilibre dynamiquement latence d'image et anti-déchirement selon le taux de rafraîchissement, la batterie/chaleur et la charge GPU",
            ),
        )
        for ((localeDirName, baseText, goodLocalizedText) in goodNonFinancialCases) {
            val violations = findSemanticQualityViolations(
                localeDirName = localeDirName,
                fileName = "strings_world.xml",
                localizedStrings = mapOf("non_financial_balance" to goodLocalizedText),
                localizedPlurals = emptyMap(),
                baseStrings = mapOf("non_financial_balance" to baseText),
                basePlurals = emptyMap(),
                allowlist = emptyMap(),
            )
            assertEquals(
                "Non-financial balance string should pass for $localeDirName",
                emptyList<String>(),
                violations,
            )
        }
    }

    @Test
    fun semanticQualityValidatorsRejectPostalPackageTermsInLandParcelStrings() {
        val badCases = listOf(
            Triple("values-de", "Loading parcel details…", "Angaben zum Ladepaket …"),
            Triple("values-de", "Waiting for parcel data from the region…", "Warten auf Paketdaten aus der Region…"),
            Triple("values-ko", "Loading parcel details…", "선적 소포 세부사항…"),
            Triple("values-ja", "Loading parcel details…", "積み荷の小包の細部…"),
            Triple("values-zh-rCN", "Loading parcel details…", "正在装入包裹细节…"),
            Triple("values-fr", "Loading parcel details…", "Chargement des détails du colis…"),
            Triple("values-es", "Loading parcel details…", "Cargando detalles del paquete…"),
            Triple("values-pt-rBR", "Loading parcel details…", "Carregando detalhes de encomendas…"),
            Triple("values-pt-rBR", "You do not have permission to edit this parcel.", "Você não tem permissão para editar este pacote."),
        )
        for ((localeDirName, baseText, badLocalizedText) in badCases) {
            val violations = findSemanticQualityViolations(
                localeDirName = localeDirName,
                fileName = "strings_settings.xml",
                localizedStrings = mapOf("sample_parcel" to badLocalizedText),
                localizedPlurals = emptyMap(),
                baseStrings = mapOf("sample_parcel" to baseText),
                basePlurals = emptyMap(),
                allowlist = emptyMap(),
            )
            assertEquals(
                "Expected [glossary_parcel_mistranslation] for $localeDirName",
                listOf("$localeDirName/strings_settings.xml:string:sample_parcel [glossary_parcel_mistranslation] (\"$badLocalizedText\")"),
                violations,
            )
        }

        val goodCases = listOf(
            Triple("values-de", "Loading parcel details…", "Parzellendetails werden geladen…"),
            Triple("values-ko", "Loading parcel details…", "구획 세부 정보 불러오는 중…"),
            Triple("values-ja", "Loading parcel details…", "区画の詳細を読み込み中…"),
            Triple("values-zh-rCN", "Loading parcel details…", "正在加载地块详情…"),
            Triple("values-fr", "Loading parcel details…", "Chargement des détails de la parcelle…"),
            Triple("values-es", "Loading parcel details…", "Cargando detalles de la parcela…"),
            Triple("values-pt-rBR", "Loading parcel details…", "Carregando detalhes da parcela…"),
            // Network packet/package strings mentioning parcels must not trigger false positives.
            Triple("values-de", "UDP packet rate for parcel updates", "UDP-Paketrate für Parzellenaktualisierungen"),
            Triple("values-es", "UDP packet rate for parcel updates", "Tasa de paquetes UDP para actualizaciones de la parcela"),
        )
        for ((localeDirName, baseText, goodLocalizedText) in goodCases) {
            val violations = findSemanticQualityViolations(
                localeDirName = localeDirName,
                fileName = "strings_settings.xml",
                localizedStrings = mapOf("valid_parcel" to goodLocalizedText),
                localizedPlurals = emptyMap(),
                baseStrings = mapOf("valid_parcel" to baseText),
                basePlurals = emptyMap(),
                allowlist = emptyMap(),
            )
            assertEquals(
                "Valid parcel or packet string should pass for $localeDirName",
                emptyList<String>(),
                violations,
            )
        }
    }

    @Test
    fun semanticQualityValidatorsEnforceSecondLifeDomainGlossaryAndArabicDiacriticStripping() {
        data class BadDomainCase(
            val localeDirName: String,
            val baseText: String,
            val badLocalizedText: String,
            val expectedCategories: List<String>,
        )

        val badCases = listOf(
            BadDomainCase("values-ar", "Baking appearance…", "جارٍ خَبز المظهر…", listOf("glossary_bake_culinary_mistranslation")),
            BadDomainCase("values-de", "Baking appearance…", "Aussehen wird gebacken…", listOf("glossary_bake_culinary_mistranslation")),
            BadDomainCase("values-es", "Baking appearance…", "Horneando apariencia…", listOf("glossary_bake_culinary_mistranslation")),
            BadDomainCase("values-fr", "Baking appearance…", "Cuisson de l'apparence…", listOf("glossary_bake_culinary_mistranslation")),
            BadDomainCase(
                "values-pt-rBR",
                "Requesting grid bake…",
                "Solicitando grelha de bolo…",
                listOf("glossary_bake_culinary_mistranslation", "glossary_grid_grill_mistranslation"),
            ),
            BadDomainCase("values-zh-rCN", "Requesting grid bake…", "正在请求网格烘烤…", listOf("glossary_bake_culinary_mistranslation")),
            BadDomainCase("values-ar", "Save to Device", "أنقذْ الجهاز", listOf("glossary_save_rescue_mistranslation")),
            BadDomainCase("values-ar", "Clear saved passwords?", "مسح كلمات السر المُنقذة؟", listOf("glossary_save_rescue_mistranslation")),
            BadDomainCase("values-de", "Saving…", "Rettung…", listOf("glossary_save_rescue_mistranslation")),
            BadDomainCase("values-es", "Saving…", "Salvando…", listOf("glossary_save_rescue_mistranslation")),
            BadDomainCase("values-de", "Wear / Add", "Abnutzung/Zufügen", listOf("glossary_wear_abrasion_mistranslation")),
            BadDomainCase(
                "values-es",
                "Saving wearable…",
                "Salvar el desgaste…",
                listOf("glossary_save_rescue_mistranslation", "glossary_wear_abrasion_mistranslation"),
            ),
            BadDomainCase("values-fr", "Outfits, wear & shape", "Combinaisons, usure et forme", listOf("glossary_wear_abrasion_mistranslation")),
            BadDomainCase("values-ja", "Wear / Add", "摩耗/加えて下さい", listOf("glossary_wear_abrasion_mistranslation")),
            BadDomainCase("values-pt-rBR", "New Wearable Name", "Novo nome de desgaste", listOf("glossary_wear_abrasion_mistranslation")),
            BadDomainCase("values-zh-rCN", "No worn wearables or attachments found.", "未找到已磨损的可穿戴物或附件。", listOf("glossary_wear_abrasion_mistranslation")),
            BadDomainCase("values-es", "Grid Access", "Acceso a la parrilla", listOf("glossary_grid_grill_mistranslation")),
            BadDomainCase("values-pt-rBR", "Grid", "Grelha", listOf("glossary_grid_grill_mistranslation")),
            BadDomainCase("values-ar", "About Bio (Second Life · %1\$s/511)", "بشأن البيولوجي (Second Life · %1\$s/511)", listOf("glossary_bio_biology_mistranslation")),
            BadDomainCase("values-fr", "First Life Bio (%1\$s/254)", "Premier cycle biologique (%1\$s/254)", listOf("glossary_bio_biology_mistranslation")),
            BadDomainCase("values-ko", "First Life Bio (%1\$s/254)", "첫번째 생활 생물 (%1\$s/254)", listOf("glossary_bio_biology_mistranslation")),
            BadDomainCase("values-zh-rCN", "First Life Bio (%1\$s/254)", "第一生命生物(%1\$s/254)", listOf("glossary_bio_biology_mistranslation")),
            BadDomainCase("values-ar", "Physically based PBR materials and bloom", "مواد PBR وزهرة", listOf("glossary_bloom_flower_mistranslation")),
            BadDomainCase("values-de", "Physically based PBR materials and bloom", "PBR-Materialien und Blüte", listOf("glossary_bloom_flower_mistranslation")),
            BadDomainCase("values-es", "Physically based PBR materials and bloom", "Materiales PBR y florecer", listOf("glossary_bloom_flower_mistranslation")),
            BadDomainCase("values-fr", "Bloom Strength", "Résistance à la floraison", listOf("glossary_bloom_flower_mistranslation")),
            BadDomainCase("values-ja", "Physically based PBR materials and bloom", "PBRマテリアルおよび花", listOf("glossary_bloom_flower_mistranslation")),
            BadDomainCase("values-pt-rBR", "Physically based PBR materials and bloom", "Materiais PBR e florescer", listOf("glossary_bloom_flower_mistranslation")),
            BadDomainCase("values-es", "F fly", "F mosca", listOf("glossary_fly_insect_mistranslation")),
            BadDomainCase("values-fr", "F fly", "F mouche", listOf("glossary_fly_insect_mistranslation")),
            BadDomainCase("values-pt-rBR", "F fly", "F mosca", listOf("glossary_fly_insect_mistranslation")),
            BadDomainCase("values-ar", "Encoding JPEG2000 & requesting fee quote…", "ترميز JPEG2000 وطلب الاقتباس من الرسوم…", listOf("glossary_quote_citation_mistranslation")),
            BadDomainCase("values-de", "Fee: Quote on upload", "Gebühr: Zitat zum Upload", listOf("glossary_quote_citation_mistranslation")),
            BadDomainCase("values-fr", "Fee: Quote on upload", "Frais : Citation lors du téléversement", listOf("glossary_quote_citation_mistranslation")),
            BadDomainCase("values-zh-rCN", "Fee: Quote on upload", "费用：上传时引用", listOf("glossary_quote_citation_mistranslation")),
        )
        for ((localeDirName, baseText, badLocalizedText, expectedCategories) in badCases) {
            val violations = findSemanticQualityViolations(
                localeDirName = localeDirName,
                fileName = "strings_settings.xml",
                localizedStrings = mapOf("sample_domain" to badLocalizedText),
                localizedPlurals = emptyMap(),
                baseStrings = mapOf("sample_domain" to baseText),
                basePlurals = emptyMap(),
                allowlist = emptyMap(),
            )
            assertEquals(
                "Expected $expectedCategories for $localeDirName (\"$badLocalizedText\")",
                expectedCategories.map { category ->
                    "$localeDirName/strings_settings.xml:string:sample_domain [$category] (\"$badLocalizedText\")"
                },
                violations,
            )
        }

        // Standard 3D graphics baking terms and accurate domain translations must pass with zero false positives.
        val goodCases = listOf(
            Triple("values-zh-rCN", "Baking appearance…", "正在烘焙外观…"),
            Triple("values-ru", "Baking appearance…", "Запекание внешности…"),
            Triple("values-ko", "Baking appearance…", "외형 굽기 중…"),
            Triple("values-ar", "Baking appearance…", "جارٍ معالجة المظهر…"),
            Triple("values-ar", "Save to Device", "حفظ على الجهاز"),
            Triple("values-pt-rBR", "Requesting grid bake…", "Solicitando bake no grid…"),
            Triple("values-de", "Wear / Add", "Anziehen / Hinzufügen"),
            Triple("values-es", "F fly", "F volar"),
            Triple("values-fr", "Bloom Strength", "Intensité du bloom"),
            Triple("values-zh-rCN", "Fee: Quote on upload", "费用：上传时报价"),
        )
        for ((localeDirName, baseText, goodLocalizedText) in goodCases) {
            val violations = findSemanticQualityViolations(
                localeDirName = localeDirName,
                fileName = "strings_settings.xml",
                localizedStrings = mapOf("sample_domain_ok" to goodLocalizedText),
                localizedPlurals = emptyMap(),
                baseStrings = mapOf("sample_domain_ok" to baseText),
                basePlurals = emptyMap(),
                allowlist = emptyMap(),
            )
            assertEquals(
                "Valid domain translation should pass for $localeDirName (\"$goodLocalizedText\")",
                emptyList<String>(),
                violations,
            )
        }
    }

    @Test
    fun semanticQualityValidatorsEnforceMaturityBleedContactSheetLovenseAndArrowPathGlossaryRules() {
        data class BadGlossaryCase(
            val keyName: String,
            val localeDirName: String,
            val baseText: String,
            val badLocalizedText: String,
            val expectedCategory: String,
        )

        val badCases = listOf(
            BadGlossaryCase(
                keyName = "enum_graphics_settings_tab_general",
                localeDirName = "values-ko",
                baseText = "General",
                badLocalizedText = "전체 이용가 (G)",
                expectedCategory = "glossary_maturity_badge_bleed",
            ),
            BadGlossaryCase(
                keyName = "enum_parcel_admin_tab_general",
                localeDirName = "values-ja",
                baseText = "General",
                badLocalizedText = "一般 (G)",
                expectedCategory = "glossary_maturity_badge_bleed",
            ),
            BadGlossaryCase(
                keyName = "enum_parcel_admin_tab_general",
                localeDirName = "values-zh-rCN",
                baseText = "General",
                badLocalizedText = "普通 (G)",
                expectedCategory = "glossary_maturity_badge_bleed",
            ),
            BadGlossaryCase(
                keyName = "contact_sheet_title",
                localeDirName = "values-ar",
                baseText = "Contact Sheet",
                badLocalizedText = "لوحة الاتصال",
                expectedCategory = "glossary_contact_sheet_mistranslation",
            ),
            BadGlossaryCase(
                keyName = "settings_lovense_no_toys_yet",
                localeDirName = "values-ar",
                baseText = "No toys discovered yet. Use Settings → Lovense Haptics → Discover Toys (GetToys).",
                badLocalizedText = "لم يتم اكتشاف أي ألعاب بعد. استخدم \"ستينينغز\" ← أجهزة Lovense اللمسية ← اكتشاف الألعاب (GetToys).",
                expectedCategory = "glossary_lovense_setup_mistranslation",
            ),
            BadGlossaryCase(
                keyName = "settings_lovense_no_toys_yet",
                localeDirName = "values-ja",
                baseText = "No toys discovered yet. Use Settings → Lovense Haptics → Discover Toys (GetToys).",
                badLocalizedText = "未発見のおもちゃはありません。設定 → Lovenseハプティックス → おもちゃを発見 (GetToys)。",
                expectedCategory = "glossary_lovense_setup_mistranslation",
            ),
            BadGlossaryCase(
                keyName = "settings_lovense_no_toys_yet",
                localeDirName = "values-zh-rCN",
                baseText = "No toys discovered yet. Use Settings → Lovense Haptics → Discover Toys (GetToys).",
                badLocalizedText = "尚未发现任何玩具。请使用设置 ^ Lovense Haptics → 发现玩具 (GetToys)。",
                expectedCategory = "glossary_arrow_path_corruption",
            ),
        )
        for ((keyName, localeDirName, baseText, badLocalizedText, expectedCategory) in badCases) {
            val violations = findSemanticQualityViolations(
                localeDirName = localeDirName,
                fileName = "strings_settings.xml",
                localizedStrings = mapOf(keyName to badLocalizedText),
                localizedPlurals = emptyMap(),
                baseStrings = mapOf(keyName to baseText),
                basePlurals = emptyMap(),
                allowlist = emptyMap(),
            )
            val expectedViolation =
                "$localeDirName/strings_settings.xml:string:$keyName [$expectedCategory] (\"$badLocalizedText\")"
            assertTrue(
                "Expected [$expectedCategory] for $localeDirName:$keyName (\"$badLocalizedText\"), got: $violations",
                expectedViolation in violations,
            )
        }

        // Maturity keys keep (G) / 전체 이용가, and fixed strings pass cleanly.
        data class GoodGlossaryCase(
            val keyName: String,
            val localeDirName: String,
            val baseText: String,
            val goodLocalizedText: String,
        )

        val goodCases = listOf(
            GoodGlossaryCase("enum_maturity_rating_general", "values-ko", "General", "전체 이용가 (G)"),
            GoodGlossaryCase("enum_maturity_rating_general", "values-ja", "General", "一般 (G)"),
            GoodGlossaryCase("enum_maturity_rating_general", "values-zh-rCN", "General", "普通 (G)"),
            GoodGlossaryCase("enum_graphics_settings_tab_general", "values-ko", "General", "일반"),
            GoodGlossaryCase("enum_parcel_admin_tab_general", "values-ja", "General", "一般"),
            GoodGlossaryCase("enum_parcel_admin_tab_general", "values-zh-rCN", "General", "通用"),
            GoodGlossaryCase("contact_sheet_title", "values-ar", "Contact Sheet", "لوحة الصور المصغّرة"),
            GoodGlossaryCase(
                "settings_lovense_no_toys_yet",
                "values-ar",
                "No toys discovered yet. Use Settings → Lovense Haptics → Discover Toys (GetToys).",
                "لم يتم اكتشاف أي ألعاب بعد. استخدم الإعدادات ← أجهزة Lovense اللمسية ← اكتشاف الألعاب (GetToys).",
            ),
            GoodGlossaryCase(
                "settings_lovense_no_toys_yet",
                "values-ja",
                "No toys discovered yet. Use Settings → Lovense Haptics → Discover Toys (GetToys).",
                "おもちゃはまだ見つかっていません。設定 → Lovenseハプティックス → おもちゃを発見 (GetToys) を使用してください。",
            ),
            GoodGlossaryCase(
                "settings_lovense_no_toys_yet",
                "values-zh-rCN",
                "No toys discovered yet. Use Settings → Lovense Haptics → Discover Toys (GetToys).",
                "尚未发现任何玩具。请使用设置 → Lovense Haptics → 发现玩具 (GetToys)。",
            ),
        )
        for ((keyName, localeDirName, baseText, goodLocalizedText) in goodCases) {
            val violations = findSemanticQualityViolations(
                localeDirName = localeDirName,
                fileName = "strings_settings.xml",
                localizedStrings = mapOf(keyName to goodLocalizedText),
                localizedPlurals = emptyMap(),
                baseStrings = mapOf(keyName to baseText),
                basePlurals = emptyMap(),
                allowlist = emptyMap(),
            )
            assertEquals(
                "Valid localization should pass for $localeDirName:$keyName (\"$goodLocalizedText\")",
                emptyList<String>(),
                violations,
            )
        }
    }

    @Test
    fun zhCnGuardrailsFlagQuoteCitationsTrailingNameSeparatorsAndNmtHallucinations() {
        data class BadZhCase(
            val baseText: String,
            val badLocalizedText: String,
            val expectedCategory: String,
        )

        val badCases = listOf(
            BadZhCase("Quoted Fee: %1\$s  →  Remaining: %2\$s", "引文使用过时参数coauthors (帮助) %1\$s – 剩余: %2\$s", "glossary_quote_citation_mistranslation"),
            BadZhCase("Quoting…", "引文为…", "glossary_quote_citation_mistranslation"),
            BadZhCase("Unmute Mic", "解密密克语Name", "zh_trailing_name_artifact"),
            BadZhCase("Enabled · %1\$s · Cap %2\$d/20", "已启用 ^ %1\$s → Cap %2\$d/20", "zh_separator_corruption"),
            BadZhCase("XMB™ Cross Media · Grid Access", "XMBTM 跨媒体 \\ 网格访问", "zh_separator_corruption"),
            BadZhCase("Ambient Occlusion (SSAO)", "环境渗透(SASAO)", "glossary_zh_nmt_hallucination"),
            BadZhCase("Keystore Bearer token and rate limiting", "Keystore Bearer sorder 以及限制人均IP畜力率", "glossary_zh_nmt_hallucination"),
            BadZhCase("Relays OwnerSay haptic commands", "转发所有者Say hoptic 命令", "glossary_zh_nmt_hallucination"),
            BadZhCase("RestrainedLove API (RLVa) is disabled.", "restractLove API (RLVa) 默认禁用。", "glossary_zh_nmt_hallucination"),
            BadZhCase("Preset name (e.g. Clubbing, Photography)", "预设名称(如 Clubbbing, Photology)", "glossary_zh_nmt_hallucination"),
            BadZhCase("ModifyMaterialParams capability missing", "缺少MeterialParams能力", "glossary_zh_nmt_hallucination"),
            BadZhCase("Store Caches in App-Private Storage", "在 App-Privated 存储中保存缓存", "glossary_zh_nmt_hallucination"),
            BadZhCase("Store your current Draw Distance", "存储您的当前 Draw District", "glossary_zh_nmt_hallucination"),
            BadZhCase("Delete In-World Object?", "删除 Inter- World 对象？", "glossary_zh_nmt_hallucination"),
            BadZhCase("SSAO is paused while Battery Saver is active.", "SSAO 在电池自救器活动时被暂停。", "glossary_zh_nmt_hallucination"),
            BadZhCase("Derender (Perm)", "德伦德(Perm)", "glossary_zh_nmt_hallucination"),
            BadZhCase("Tap to inspect group", "磁带检查组", "glossary_zh_nmt_hallucination"),
        )
        for ((baseText, badLocalizedText, expectedCategory) in badCases) {
            val violations = findSemanticQualityViolations(
                localeDirName = "values-zh-rCN",
                fileName = "strings_settings.xml",
                localizedStrings = mapOf("sample_zh" to badLocalizedText),
                localizedPlurals = emptyMap(),
                baseStrings = mapOf("sample_zh" to baseText),
                basePlurals = emptyMap(),
                allowlist = emptyMap(),
            )
            assertTrue(
                "Expected [$expectedCategory] for \"$badLocalizedText\", got: $violations",
                violations.any { "string:sample_zh [$expectedCategory]" in it },
            )
        }

        val goodCases = listOf(
            "Quoted Fee: %1\$s  →  Remaining: %2\$s" to "报价费用：%1\$s  →  剩余：%2\$s",
            "Quoting…" to "正在报价…",
            "Preset Name" to "预设 Name",
            "\"Sale type: %1\$s · \"" to "\\\"销售类型：%1\$s · \\\"",
            "Ambient Occlusion (SSAO)" to "环境光遮蔽 (SSAO)",
            "Tap to inspect group" to "点击查看群组",
            "Insert audio cassette" to "插入音频磁带",
        )
        for ((baseText, goodLocalizedText) in goodCases) {
            val violations = findSemanticQualityViolations(
                localeDirName = "values-zh-rCN",
                fileName = "strings_settings.xml",
                localizedStrings = mapOf("sample_zh_ok" to goodLocalizedText),
                localizedPlurals = emptyMap(),
                baseStrings = mapOf("sample_zh_ok" to baseText),
                basePlurals = emptyMap(),
                allowlist = emptyMap(),
            )
            assertEquals(
                "Valid Simplified Chinese translation should pass (\"$goodLocalizedText\")",
                emptyList<String>(),
                violations,
            )
        }
    }
}
