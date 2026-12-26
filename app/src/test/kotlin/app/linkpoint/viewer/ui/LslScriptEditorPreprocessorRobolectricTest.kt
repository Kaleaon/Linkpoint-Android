package app.linkpoint.viewer.ui

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.core.app.ActivityOptionsCompat
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.lsl.LslPreprocessorConfig
import app.linkpoint.core.lsl.LslPreprocessorDiagnostic
import app.linkpoint.core.lsl.LslPreprocessorDiagnosticCode
import app.linkpoint.core.lsl.LslPreprocessorDiagnosticSeverity
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.LslFolderCommit
import app.linkpoint.viewer.data.LslFolderPersistenceUncertainException
import app.linkpoint.viewer.data.NotificationToneUriValidator
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowContentResolver
import java.util.Locale
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class LslScriptEditorPreprocessorRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun localizedContext(locale: Locale): Context {
        val base = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val config = Configuration(base.resources.configuration).apply {
            setLocale(locale)
        }
        return base.createConfigurationContext(config)
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionConnectionState(app: TestLinkpointApp, state: ConnectionState) {
        val field = app.host.session.javaClass.getDeclaredField("_state")
        field.isAccessible = true
        val flow = field.get(app.host.session) as MutableStateFlow<ConnectionState>
        flow.value = state
    }

    private fun sampleScript(): InventoryItem = InventoryItem(
        id = UUID.fromString("33333333-4444-4555-8666-777777777777"),
        parentId = UUID.fromString("00000000-0000-4000-8000-000000000001"),
        name = "DoorController.lsl",
        assetType = 10,
        invType = 10,
        description = "",
        assetId = null,
    )

    @Test
    fun sourceAndPreprocessedTabsToggleAndRenderExpandedOutput() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.updateLslPreprocessorConfig {
            LslPreprocessorConfig(
                enabled = true,
                optimizerEnabled = true,
                switchStatementEnabled = true,
                lazyListsEnabled = true,
            )
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LslScriptEditorDialog(
                    host = app.host,
                    inventoryItem = sampleScript(),
                    onDismiss = {},
                    readOnly = false,
                    isNewScript = true,
                )
            }
        }
        composeRule.waitForIdle()

        // Tabs and Preprocessor toolbar control are visible for LSL scripts.
        val _ = composeRule.onNodeWithTag("lsl_editor_tab_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_tab_source").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_tab_preprocessed").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_preprocessor_options_button").assertIsDisplayed()

        // Enter source with a #define macro and switch to Preprocessed tab.
        val sourceInput = composeRule.onNodeWithTag("lsl_source_input")
        sourceInput.performTextClearance()
        sourceInput.performTextInput(
            "#define DOOR_CHANNEL 42\n" +
                "default { state_entry() { llSay(DOOR_CHANNEL, \"open\"); } }\n",
        )
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lsl_tab_preprocessed").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                val _ = composeRule.onNodeWithTag("lsl_preprocessed_code_text").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        // Summary strip with Optimizer/switch()/Lazy lists chips is visible on Preprocessed tab.
        val _ = composeRule.onNodeWithTag("lsl_preprocessor_summary_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_preproc_chip_optimizer").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_preproc_chip_switch").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_preproc_chip_lazy_lists").assertIsDisplayed()

        // Expanded code replaces DOOR_CHANNEL with 42 and shows read-only status bar.
        val _ = composeRule.onNodeWithTag("lsl_preprocessed_code_text").assertTextContains("42", substring = true)
        val _ = composeRule.onNodeWithTag("lsl_preprocessed_status_bar").assertIsDisplayed()

        // Toggle options popover and verify menu renders.
        val _ = composeRule.onNodeWithTag("lsl_preprocessor_options_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_preproc_menu_enable").assertIsDisplayed()
    }

    @Test
    fun settingsPanelTogglesUpdateHostPreprocessorConfig() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.updateLslPreprocessorConfig { LslPreprocessorConfig() }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LslPreprocessorSettingsPanel(
                    host = app.host,
                    accentColor = androidx.compose.material3.MaterialTheme.colorScheme.primary,
                    collapsible = false,
                    expanded = true,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag(SETTINGS_BUILD_LSL_PREPROCESSOR_PANEL_KEY).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_lsl_preproc_enabled_toggle").performClick()
        composeRule.waitForIdle()
        assertTrue(app.host.lslPreprocessorConfig.value.enabled)

        val _ = composeRule.onNodeWithTag("settings_lsl_preproc_optimizer_toggle").performClick()
        val _ = composeRule.onNodeWithTag("settings_lsl_preproc_switch_toggle").performClick()
        val _ = composeRule.onNodeWithTag("settings_lsl_preproc_lazy_lists_toggle").performClick()
        composeRule.waitForIdle()

        val cfg = app.host.lslPreprocessorConfig.value
        assertTrue(cfg.optimizerEnabled)
        assertTrue(cfg.switchStatementEnabled)
        assertTrue(cfg.lazyListsEnabled)
    }

    @Test
    fun formatLslPreprocessorDiagnosticLocalizesAllCodesAndSeveritiesInGermanAndJapanese() {
        val locales = listOf(Locale.GERMAN, Locale.JAPANESE)
        for (locale in locales) {
            val ctx = localizedContext(locale)
            val errPrefix = ctx.getString(R.string.world_lsl_preproc_severity_error)
            val warnPrefix = ctx.getString(R.string.world_lsl_preproc_severity_warning)

            for ((idx, code) in LslPreprocessorDiagnosticCode.entries.withIndex()) {
                val severity = if (code == LslPreprocessorDiagnosticCode.WARNING_DIRECTIVE) {
                    LslPreprocessorDiagnosticSeverity.WARNING
                } else {
                    LslPreprocessorDiagnosticSeverity.ERROR
                }
                val args = when (code) {
                    LslPreprocessorDiagnosticCode.UNKNOWN_DIRECTIVE -> listOf("bogus")

                    LslPreprocessorDiagnosticCode.UNTERMINATED_MACRO_PARAM_LIST,
                    LslPreprocessorDiagnosticCode.INVALID_MACRO_PARAM,
                    -> listOf("MY_MACRO")

                    LslPreprocessorDiagnosticCode.CIRCULAR_INCLUDE -> listOf("a.lsl -> b.lsl -> a.lsl")

                    LslPreprocessorDiagnosticCode.MAX_INCLUDE_DEPTH_EXCEEDED -> listOf("16", "deep.lsl")

                    LslPreprocessorDiagnosticCode.INCLUDE_NOT_FOUND -> listOf("missing.lsl")

                    LslPreprocessorDiagnosticCode.INCLUDE_NOT_FOUND_WITH_LOCATIONS -> listOf("missing.lsl", "Inventory")

                    LslPreprocessorDiagnosticCode.INCLUDE_LOAD_FAILED -> listOf("broken.lsl", "timeout")

                    LslPreprocessorDiagnosticCode.MACRO_ARG_COUNT_MISMATCH -> listOf("MUL", "2", "1")

                    LslPreprocessorDiagnosticCode.IF_EXPR_UNEXPECTED_TOKEN -> listOf("@")

                    LslPreprocessorDiagnosticCode.IF_EXPR_INVALID_HEX_LITERAL -> listOf("ZZ")

                    LslPreprocessorDiagnosticCode.IF_EXPR_INVALID_INT_LITERAL -> listOf("999999999999999999999")

                    LslPreprocessorDiagnosticCode.EXPANSION_CHAR_BUDGET_EXCEEDED -> listOf("131072")

                    LslPreprocessorDiagnosticCode.MAX_MACRO_EXPANSIONS_EXCEEDED -> listOf("4096", "BOMB")

                    LslPreprocessorDiagnosticCode.MAX_INCLUDE_EXPANSIONS_EXCEEDED -> listOf("64", "inc.lsl")

                    LslPreprocessorDiagnosticCode.SWITCH_EXPECTED_OPEN_BRACE,
                    LslPreprocessorDiagnosticCode.SWITCH_DUPLICATE_DEFAULT,
                    -> listOf("gState")

                    LslPreprocessorDiagnosticCode.OUTPUT_SIZE_LIMIT_EXCEEDED -> listOf("70000", "65536")

                    else -> emptyList()
                }
                val line = idx + 1
                val col = 1
                val diag = LslPreprocessorDiagnostic(
                    severity = severity,
                    message = "English fallback for $code",
                    line = line,
                    col = col,
                    file = "DoorController.lsl",
                    code = code,
                    args = args,
                )
                val formatted = formatLslPreprocessorDiagnostic(ctx, diag)
                val expectedPrefix = if (severity == LslPreprocessorDiagnosticSeverity.WARNING) warnPrefix else errPrefix
                assertTrue(
                    "Expected localized prefix for $code in $locale, got: $formatted",
                    formatted.startsWith("($line, $col) : $expectedPrefix [DoorController.lsl]: "),
                )
                assertFalse("Hardcoded English severity leaked: $formatted", formatted.contains("Preprocessor error"))
                assertFalse("Hardcoded English severity leaked: $formatted", formatted.contains("Preprocessor warning"))
                val parsed = LslScriptEditorLogic.parseCompileErrorLocation(formatted)
                assertNotNull("Jump target must remain parseable for $code in $locale: $formatted", parsed)
                assertEquals(line, parsed?.line)
                assertEquals(col, parsed?.col)
            }

            // User-authored #warning and #error text is preserved verbatim while prefix is localized.
            val userWarn = LslPreprocessorDiagnostic(
                severity = LslPreprocessorDiagnosticSeverity.WARNING,
                message = "Keep custom warning verbatim",
                line = 4,
                col = 1,
                file = "DoorController.lsl",
                code = LslPreprocessorDiagnosticCode.WARNING_DIRECTIVE,
                args = listOf("Keep custom warning verbatim"),
            )
            assertEquals(
                "(4, 1) : $warnPrefix [DoorController.lsl]: Keep custom warning verbatim",
                formatLslPreprocessorDiagnostic(ctx, userWarn),
            )
            val userErr = LslPreprocessorDiagnostic(
                severity = LslPreprocessorDiagnosticSeverity.ERROR,
                message = "Keep custom error verbatim",
                line = 7,
                col = 1,
                file = "DoorController.lsl",
                code = LslPreprocessorDiagnosticCode.ERROR_DIRECTIVE,
                args = listOf("Keep custom error verbatim"),
            )
            assertEquals(
                "(7, 1) : $errPrefix [DoorController.lsl]: Keep custom error verbatim",
                formatLslPreprocessorDiagnostic(ctx, userErr),
            )
        }
    }

    @Test
    fun previewBannerRendersLocalizedDiagnosticAndTapJumpsToSourceTab() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.updateLslPreprocessorConfig {
            LslPreprocessorConfig(enabled = true)
        }
        val jaContext = localizedContext(Locale.JAPANESE)
        val expectedSeverity = jaContext.getString(R.string.world_lsl_preproc_severity_error)
        val expectedMessage = jaContext.getString(R.string.world_lsl_preproc_diag_invalid_define_directive)

        composeRule.setContent {
            val registryOwner = requireNotNull(LocalActivityResultRegistryOwner.current)
            CompositionLocalProvider(
                LocalContext provides jaContext,
                LocalActivityResultRegistryOwner provides registryOwner,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    LslScriptEditorDialog(
                        host = app.host,
                        inventoryItem = sampleScript(),
                        onDismiss = {},
                        readOnly = false,
                        isNewScript = true,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val sourceInput = composeRule.onNodeWithTag("lsl_source_input")
        sourceInput.performTextClearance()
        sourceInput.performTextInput(
            "integer a = 1;\n" +
                "#define 123\n" +
                "default { state_entry() {} }\n",
        )
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lsl_tab_preprocessed").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                val _ = composeRule.onNodeWithTag("lsl_compile_error_row_0").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        val errorRow = composeRule.onNodeWithTag("lsl_compile_error_row_0")
        val _ = errorRow.assertTextContains("(2, 1) : $expectedSeverity", substring = true)
        val _ = errorRow.assertTextContains(expectedMessage, substring = true)

        // Tapping the localized error row jumps back to the Source tab.
        val _ = errorRow.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_source_input").assertIsDisplayed()
    }

    @Test
    fun saveFailureRendersLocalizedDiagnosticsAndReformatsOnLocaleSwitch() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.updateLslPreprocessorConfig {
            LslPreprocessorConfig(enabled = true)
        }
        setSessionConnectionState(app, ConnectionState.CONNECTED)
        try {
            val jaContext = localizedContext(Locale.JAPANESE)
            val esContext = localizedContext(Locale.forLanguageTag("es"))
            var activeContext by mutableStateOf(jaContext)

            composeRule.setContent {
                val registryOwner = requireNotNull(LocalActivityResultRegistryOwner.current)
                CompositionLocalProvider(
                    LocalContext provides activeContext,
                    LocalActivityResultRegistryOwner provides registryOwner,
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        LslScriptEditorDialog(
                            host = app.host,
                            inventoryItem = sampleScript(),
                            onDismiss = {},
                            readOnly = false,
                            isNewScript = true,
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val sourceInput = composeRule.onNodeWithTag("lsl_source_input")
            sourceInput.performTextClearance()
            sourceInput.performTextInput(
                "#define 123\n" +
                    "default { state_entry() {} }\n",
            )
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("lsl_save_compile_button").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    val _ = composeRule.onNodeWithTag("lsl_compile_error_row_0").assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }

            val jaMessage = jaContext.getString(R.string.world_lsl_preproc_diag_invalid_define_directive)
            val _ = composeRule.onNodeWithTag("lsl_compile_error_row_0").assertTextContains(jaMessage, substring = true)

            // Runtime locale switch reformats existing structured diagnostics without re-running preprocessor.
            activeContext = esContext
            composeRule.waitForIdle()

            val esMessage = esContext.getString(R.string.world_lsl_preproc_diag_invalid_define_directive)
            val _ = composeRule.onNodeWithTag("lsl_compile_error_row_0").assertTextContains(esMessage, substring = true)
        } finally {
            setSessionConnectionState(app, ConnectionState.DISCONNECTED)
        }
    }

    private fun clearAllPersistedUriPermissions(app: TestLinkpointApp) {
        val cr = app.contentResolver
        for (perm in cr.persistedUriPermissions.toList()) {
            val _ = runCatching {
                cr.releasePersistableUriPermission(perm.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }

    private fun fakeTreePickerRegistryOwner(nextUriProvider: () -> Uri?): ActivityResultRegistryOwner = object : ActivityResultRegistryOwner {
        override val activityResultRegistry: ActivityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                val _ = dispatchResult(requestCode, nextUriProvider())
            }
        }
    }

    @Test
    fun safGrantLifecycleReleasesOnlyNewExclusiveGrantsAndPreservesSameFolder() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val folderA = "content://com.android.externalstorage.documents/tree/primary%3ALslIncludesA".toUri()
        val folderB = "content://com.android.externalstorage.documents/tree/primary%3ALslIncludesB".toUri()
        clearAllPersistedUriPermissions(app)
        app.host.updateLslPreprocessorConfig { LslPreprocessorConfig(enabled = true) }
        try {
            // Selecting folder A takes its persistable grant and saves it.
            assertTrue(app.host.setLslLocalIncludeFolder(folderA).isSuccess)
            assertEquals(folderA.toString(), app.host.lslPreprocessorConfig.value.localIncludeFolderUri)
            assertTrue(app.host.hasPersistedLslIncludeFolderPermission(folderA.toString()))

            // Re-selecting the exact same folder keeps its grant active.
            assertTrue(app.host.setLslLocalIncludeFolder(folderA).isSuccess)
            assertEquals(folderA.toString(), app.host.lslPreprocessorConfig.value.localIncludeFolderUri)
            assertTrue(app.host.hasPersistedLslIncludeFolderPermission(folderA.toString()))

            // Replacing with folder B takes folder B's grant and releases folder A's grant.
            assertTrue(app.host.setLslLocalIncludeFolder(folderB).isSuccess)
            assertEquals(folderB.toString(), app.host.lslPreprocessorConfig.value.localIncludeFolderUri)
            assertTrue(app.host.hasPersistedLslIncludeFolderPermission(folderB.toString()))
            assertFalse(app.host.hasPersistedLslIncludeFolderPermission(folderA.toString()))
            assertEquals(listOf(folderB), app.contentResolver.persistedUriPermissions.map { it.uri })

            // Clearing releases folder B's grant and resets the configured URI.
            val _ = app.host.clearLslLocalIncludeFolder()
            assertNull(app.host.lslPreprocessorConfig.value.localIncludeFolderUri)
            assertFalse(app.host.hasPersistedLslIncludeFolderPermission(folderB.toString()))
            assertTrue(app.contentResolver.persistedUriPermissions.isEmpty())
        } finally {
            val _ = app.host.clearLslLocalIncludeFolder()
            clearAllPersistedUriPermissions(app)
        }
    }

    @Test
    fun settingsPanelPersistenceFailurePreservesPriorFolderAndShowsNotice() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val folderA = "content://com.android.externalstorage.documents/tree/primary%3ALslIncludesA".toUri()
        val folderB = "content://com.android.externalstorage.documents/tree/primary%3ALslIncludesB".toUri()
        val defaultTaker = app.host.takePersistableSafUriPermission
        clearAllPersistedUriPermissions(app)
        app.host.updateLslPreprocessorConfig { LslPreprocessorConfig(enabled = true) }
        try {
            assertTrue(app.host.setLslLocalIncludeFolder(folderA).isSuccess)
            app.host.takePersistableSafUriPermission = { uri, flags ->
                if (uri == folderB) {
                    throw SecurityException("Persistable grant denied for $uri")
                }
                defaultTaker(uri, flags)
            }

            var nextUri: Uri? = folderB
            val registryOwner = fakeTreePickerRegistryOwner { nextUri }

            composeRule.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        LslPreprocessorSettingsPanel(
                            host = app.host,
                            accentColor = androidx.compose.material3.MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("settings_lsl_preproc_pick_folder_button").performClick()
            composeRule.waitForIdle()

            // Prior folder and grant remain intact, and the localized persistence failure notice is displayed.
            assertEquals(folderA.toString(), app.host.lslPreprocessorConfig.value.localIncludeFolderUri)
            assertTrue(app.host.hasPersistedLslIncludeFolderPermission(folderA.toString()))
            assertFalse(app.host.hasPersistedLslIncludeFolderPermission(folderB.toString()))
            val expectedNotice = app.getString(R.string.settings_lsl_preproc_local_folder_persist_failed)
            val _ = composeRule.onNodeWithTag("settings_lsl_preproc_folder_notice")
                .assertIsDisplayed()
                .assertTextContains(expectedNotice)

            // Clear Folder button releases the grant and clears the notice.
            val _ = composeRule.onNodeWithTag("settings_lsl_preproc_clear_folder_button").performClick()
            composeRule.waitForIdle()

            assertNull(app.host.lslPreprocessorConfig.value.localIncludeFolderUri)
            assertFalse(app.host.hasPersistedLslIncludeFolderPermission(folderA.toString()))
            composeRule.onNodeWithTag("settings_lsl_preproc_folder_notice").assertDoesNotExist()
            nextUri = null
        } finally {
            app.host.takePersistableSafUriPermission = defaultTaker
            val _ = app.host.clearLslLocalIncludeFolder()
            clearAllPersistedUriPermissions(app)
        }
    }

    @Test
    fun settingsPanelShowsRevokedNoticeWhenGrantIsMissing() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val revokedFolder = "content://com.android.externalstorage.documents/tree/primary%3ARevokedIncludes".toUri()
        clearAllPersistedUriPermissions(app)
        app.host.updateLslPreprocessorConfig {
            LslPreprocessorConfig(
                enabled = true,
                localIncludeFolderUri = revokedFolder.toString(),
            )
        }
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    LslPreprocessorSettingsPanel(
                        host = app.host,
                        accentColor = androidx.compose.material3.MaterialTheme.colorScheme.primary,
                    )
                }
            }
            composeRule.waitForIdle()

            val expectedRevokedNotice = app.getString(R.string.settings_lsl_preproc_local_folder_permission_revoked)
            val _ = composeRule.onNodeWithTag("settings_lsl_preproc_folder_revoked_notice")
                .assertIsDisplayed()
                .assertTextContains(expectedRevokedNotice)
        } finally {
            val _ = app.host.clearLslLocalIncludeFolder()
            clearAllPersistedUriPermissions(app)
        }
    }

    @Test
    fun readSafLslIncludeThrowsSecurityExceptionWhenRevokedAndReturnsNullWhenFileAbsent() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val authority = "app.linkpoint.test.saf.includes"
        val treeUri = "content://$authority/tree/primary%3ALslIncludes".toUri()
        clearAllPersistedUriPermissions(app)
        try {
            // Configured URI without an active persisted grant must throw SecurityException.
            app.host.updateLslPreprocessorConfig {
                LslPreprocessorConfig(
                    enabled = true,
                    localIncludeFolderUri = treeUri.toString(),
                )
            }
            val _ = assertThrows(SecurityException::class.java) {
                val _ = app.host.readSafLslInclude("missing.lsl")
            }

            // With an active persisted grant and a provider that throws SecurityException on query,
            // readSafLslInclude rethrows SecurityException instead of returning null.
            assertTrue(app.host.setLslLocalIncludeFolder(treeUri).isSuccess)
            var throwOnQuery = true
            val provider = object : ContentProvider() {
                override fun onCreate(): Boolean = true
                override fun query(
                    uri: Uri,
                    projection: Array<out String>?,
                    selection: String?,
                    selectionArgs: Array<out String>?,
                    sortOrder: String?,
                ): Cursor {
                    if (throwOnQuery) {
                        throw SecurityException("SAF provider revoked read access")
                    }
                    return MatrixCursor(
                        arrayOf(
                            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                            DocumentsContract.Document.COLUMN_MIME_TYPE,
                        ),
                    )
                }

                override fun getType(uri: Uri): String? = null
                override fun insert(uri: Uri, values: ContentValues?): Uri? = null
                override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
                override fun update(
                    uri: Uri,
                    values: ContentValues?,
                    selection: String?,
                    selectionArgs: Array<out String>?,
                ): Int = 0
            }
            ShadowContentResolver.registerProviderInternal(authority, provider)

            val _ = assertThrows(SecurityException::class.java) {
                val _ = app.host.readSafLslInclude("missing.lsl")
            }

            // When the folder is readable and the file simply does not exist, readSafLslInclude
            // returns null so InventoryLslIncludeResolver falls back to agent inventory.
            throwOnQuery = false
            assertNull(app.host.readSafLslInclude("missing.lsl"))
        } finally {
            val _ = app.host.clearLslLocalIncludeFolder()
            clearAllPersistedUriPermissions(app)
        }
    }

    @Test
    fun existingAndLaterSharedSafReadGrantsAreNotRevokedByLslFolderChanges() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val legacy = "content://synthetic.saf/tree/legacy".toUri()
        val shared = "content://synthetic.saf/tree/shared".toUri()
        clearAllPersistedUriPermissions(app)
        app.host.updateLslPreprocessorConfig { LslPreprocessorConfig(enabled = true) }
        try {
            app.contentResolver.takePersistableUriPermission(legacy, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            assertTrue(app.host.setLslLocalIncludeFolder(legacy).isSuccess)
            assertTrue(app.host.setLslLocalIncludeFolder(shared).isSuccess)
            assertTrue(app.host.hasPersistedLslIncludeFolderPermission(legacy.toString()))
            // Real notification-tone grant path reuses the app-wide grant after LSL acquired it.
            assertTrue(NotificationToneUriValidator.takePersistableReadPermission(app, shared))
            assertTrue(app.host.clearLslLocalIncludeFolder().isSuccess)
            assertNull(app.host.lslPreprocessorConfig.value.localIncludeFolderUri)
            assertTrue(app.host.hasPersistedLslIncludeFolderPermission(shared.toString()))
        } finally {
            val _ = app.host.clearLslLocalIncludeFolder()
            clearAllPersistedUriPermissions(app)
        }
    }

    @Test
    fun stalePickerAndFailedDurableFolderSaveKeepPreviousSelectionAndGrant() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val first = "content://synthetic.saf/tree/first".toUri()
        val next = "content://synthetic.saf/tree/next".toUri()
        val ambiguous = "content://synthetic.saf/tree/ambiguous".toUri()
        val commit = app.host.commitLslIncludeFolderUri
        val take = app.host.takePersistableSafUriPermission
        clearAllPersistedUriPermissions(app)
        app.host.updateLslPreprocessorConfig { LslPreprocessorConfig(enabled = true) }
        try {
            val staleVersion = app.host.captureLslFolderSelectionVersion()
            assertTrue(app.host.setLslLocalIncludeFolder(first).isSuccess)
            assertTrue(app.host.setLslLocalIncludeFolder(next, staleVersion, null).isFailure)
            assertFalse(app.host.hasPersistedLslIncludeFolderPermission(next.toString()))
            app.host.takePersistableSafUriPermission = { _, _ -> throw IllegalArgumentException("unsupported synthetic provider") }
            assertTrue(app.host.setLslLocalIncludeFolder(next).isFailure)
            app.host.takePersistableSafUriPermission = take

            app.host.commitLslIncludeFolderUri = { LslFolderCommit.RESTORED }
            assertTrue(app.host.setLslLocalIncludeFolder(next).isFailure)
            assertFalse(app.host.hasPersistedLslIncludeFolderPermission(next.toString()))
            assertTrue(app.host.clearLslLocalIncludeFolder().isFailure)
            assertEquals(first.toString(), app.host.lslPreprocessorConfig.value.localIncludeFolderUri)
            assertTrue(app.host.hasPersistedLslIncludeFolderPermission(first.toString()))

            app.host.commitLslIncludeFolderUri = { LslFolderCommit.UNCERTAIN }
            assertTrue(app.host.setLslLocalIncludeFolder(ambiguous).exceptionOrNull() is LslFolderPersistenceUncertainException)
            assertTrue(app.host.hasPersistedLslIncludeFolderPermission(ambiguous.toString()))
            assertEquals(first.toString(), app.host.lslPreprocessorConfig.value.localIncludeFolderUri)
        } finally {
            app.host.commitLslIncludeFolderUri = commit
            app.host.takePersistableSafUriPermission = take
            val _ = app.host.clearLslLocalIncludeFolder()
            clearAllPersistedUriPermissions(app)
        }
    }

    @Test
    fun stalePreprocessingFolderFailsClosedWithoutLeakingUriIntoDiagnostic() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val first = "content://synthetic.saf/tree/original".toUri()
        val next = "content://synthetic.saf/tree/replacement".toUri()
        clearAllPersistedUriPermissions(app)
        app.host.updateLslPreprocessorConfig { LslPreprocessorConfig(enabled = true) }
        try {
            assertTrue(app.host.setLslLocalIncludeFolder(first).isSuccess)
            assertTrue(app.host.setLslLocalIncludeFolder(next).isSuccess)
            val stale = assertThrows(SecurityException::class.java) {
                val _ = app.host.readSafLslInclude("absent.lsl", first.toString())
            }
            assertFalse(stale.message.orEmpty().contains(first.toString()))
            assertFalse(stale.message.orEmpty().contains(next.toString()))
            assertTrue(stale.message.orEmpty().contains("retry preprocessing"))
        } finally {
            val _ = app.host.clearLslLocalIncludeFolder()
            clearAllPersistedUriPermissions(app)
        }
    }
}
