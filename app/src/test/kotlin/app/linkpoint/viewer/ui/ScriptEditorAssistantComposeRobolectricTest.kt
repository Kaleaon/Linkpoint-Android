package app.linkpoint.viewer.ui

import android.Manifest
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.voice.ChatVoiceDictationController
import app.linkpoint.viewer.voice.SpeechRecognitionCallback
import app.linkpoint.viewer.voice.SpeechRecognizerClient
import app.linkpoint.viewer.voice.VoiceMicCoordinator
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class ScriptEditorAssistantComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeSpeechRecognizerClient : SpeechRecognizerClient {
        var activeCallback: SpeechRecognitionCallback? = null
        var startCount = 0
        var cancelCount = 0
        var destroyCount = 0

        override fun setCallback(callback: SpeechRecognitionCallback?) {
            activeCallback = callback
        }

        override fun startListening(languageTag: String?) {
            startCount++
            activeCallback?.onReadyForSpeech()
        }

        override fun stopListening() = Unit

        override fun cancel() {
            cancelCount++
        }

        override fun destroy() {
            destroyCount++
        }
    }

    private class FakeVoiceMicCoordinator(
        var live: Boolean = true,
        var sessionActive: Boolean = true,
    ) : VoiceMicCoordinator {
        var muted: Boolean = false
        val muteTransitions = mutableListOf<Boolean>()

        override fun isVoiceMicLive(): Boolean = live && !muted

        override fun isVoiceSessionActive(): Boolean = sessionActive

        override fun setVoiceMicMuted(muted: Boolean) {
            this.muted = muted
            muteTransitions.add(muted)
        }
    }

    private fun sampleScript(): InventoryItem = InventoryItem(
        id = UUID.fromString("22222222-3333-4444-8555-666666666666"),
        parentId = UUID.fromString("00000000-0000-4000-8000-000000000001"),
        name = "DoorController.lsl",
        assetType = 10,
        invType = 10,
        description = "",
        assetId = null,
    )

    @Suppress("UNCHECKED_CAST")
    private fun setSessionConnectionState(app: TestLinkpointApp, state: ConnectionState) {
        val field = app.host.session.javaClass.getDeclaredField("_state")
        field.isAccessible = true
        (field.get(app.host.session) as MutableStateFlow<ConnectionState>).value = state
    }

    @Test
    fun autocompleteInsertsFunctionWithParensAndShowsSignatureHint() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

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

        val sourceInput = composeRule.onNodeWithTag("lsl_source_input")
        sourceInput.performTextReplacement("default\n{\n    state_entry()\n    {\n        llSetT")
        composeRule.waitForIdle()

        // Autocomplete bar appears above symbol bar with llSetText chip
        val _ = composeRule.onNodeWithTag("lsl_autocomplete_bar").assertIsDisplayed()
        val setTextChip = composeRule.onNodeWithTag("lsl_completion_llSetText")
        val _ = setTextChip.assertIsDisplayed()
        val _ = setTextChip.assertHeightIsAtLeast(48.dp)

        // Tapping chip inserts llSetText() with cursor inside parens and opens signature hint bar
        val _ = setTextChip.performClick()
        composeRule.waitForIdle()

        val _ = sourceInput.assertTextContains("llSetText()", substring = true)
        val sigBar = composeRule.onNodeWithTag("lsl_signature_hint_bar")
        val _ = sigBar.assertIsDisplayed()
        val _ = sigBar.assertTextContains("llSetText(string text, vector color, float alpha)", substring = true)
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun lintBadgeExpandsDiagnosticsAndPreSaveGatesUpload() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setSessionConnectionState(app, ConnectionState.CONNECTED)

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

        // Introduce unclosed brace and wrong argument count
        val sourceInput = composeRule.onNodeWithTag("lsl_source_input")
        sourceInput.performTextReplacement("default\n{\n    state_entry()\n    {\n        llSay(0);\n    }\n")
        composeRule.mainClock.advanceTimeBy(400L)
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(
                hasTestTag("lsl_lint_badge") and !hasText("No issues", substring = true, ignoreCase = true),
            ).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()

        val lintBadge = composeRule.onNodeWithTag("lsl_lint_badge")
        val _ = lintBadge.assertIsDisplayed()
        val _ = lintBadge.assertHeightIsAtLeast(48.dp)

        // Tapping lint badge expands local diagnostics in lsl_status_banner
        val _ = lintBadge.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_status_banner").assertIsDisplayed()
        val firstRow = composeRule.onNodeWithTag("lsl_local_lint_row_0")
        val _ = firstRow.assertIsDisplayed()
        val _ = firstRow.assertHeightIsAtLeast(48.dp)

        // Tapping diagnostic row executes jump-to-line without crashing
        val _ = firstRow.performClick()
        composeRule.waitForIdle()

        // Tapping Save & Compile with local errors gates upload and shows Upload anyway button
        val _ = composeRule.onNodeWithTag("lsl_save_compile_button").performClick()
        composeRule.waitForIdle()
        val uploadAnyway = composeRule.onNodeWithTag("lsl_upload_anyway_button")
        val _ = uploadAnyway.assertIsDisplayed()
        val _ = uploadAnyway.assertHeightIsAtLeast(48.dp)
        // Save button stays enabled (not stuck in saving state) because upload was gated
        val _ = composeRule.onNodeWithTag("lsl_save_compile_button").assertIsEnabled()

        setSessionConnectionState(app, ConnectionState.DISCONNECTED)
    }

    @Test
    fun toolbarDictationMutesSpatialVoiceInsertsFormattedTextAndSupportsUndoRedo() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val fakeClient = FakeSpeechRecognizerClient()
        val fakeVoiceMic = FakeVoiceMicCoordinator(live = true, sessionActive = true)
        val controller = ChatVoiceDictationController(
            clientFactory = { fakeClient },
            voiceMicCoordinator = fakeVoiceMic,
        )
        val hooks = ComposerDictationTestHooks(
            isAvailable = true,
            controllerFactory = { controller },
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalComposerDictationTestHooks provides hooks) {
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

        // Place cursor inside a string literal
        val sourceInput = composeRule.onNodeWithTag("lsl_source_input")
        sourceInput.performTextReplacement("llSay(0, \"")
        composeRule.waitForIdle()

        val micBtn = composeRule.onNodeWithTag("lsl_dictate_button")
        val _ = micBtn.assertIsDisplayed()
        val _ = micBtn.assertWidthIsAtLeast(48.dp)
        val _ = micBtn.assertHeightIsAtLeast(48.dp)

        // Start dictation -> spatial voice mic is temporarily muted
        val _ = micBtn.performClick()
        composeRule.waitForIdle()
        assertEquals(1, fakeClient.startCount)
        assertTrue("Expected spatial voice mic to be muted during dictation", fakeVoiceMic.muted)

        // Stream partial and final result with quotes -> escaped inside string literal
        composeRule.runOnUiThread {
            fakeClient.activeCallback?.onPartialResults("Door")
        }
        composeRule.waitForIdle()
        val _ = sourceInput.assertTextContains("llSay(0, \"Door", substring = true)

        composeRule.runOnUiThread {
            fakeClient.activeCallback?.onResults("Door \"open\"")
        }
        composeRule.waitForIdle()
        assertFalse("Expected spatial voice mic to be restored after dictation", fakeVoiceMic.muted)
        assertEquals(listOf(true, false), fakeVoiceMic.muteTransitions)
        val _ = sourceInput.assertTextContains("llSay(0, \"Door \\\"open\\\"", substring = true)

        // Undo reverts the dictated insertion; Redo restores it
        val undoBtn = composeRule.onNodeWithTag("lsl_undo_button")
        val _ = undoBtn.assertIsEnabled()
        val _ = undoBtn.performClick()
        composeRule.waitForIdle()
        val redoBtn = composeRule.onNodeWithTag("lsl_redo_button")
        val _ = redoBtn.assertIsEnabled()
        val _ = redoBtn.performClick()
        composeRule.waitForIdle()
        val _ = sourceInput.assertTextContains("llSay(0, \"Door \\\"open\\\"", substring = true)
    }

    @Test
    fun liveLargeScriptRemainsDirtyAndEditableWhenDraftBackupIsEvicted() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val script = mutableStateOf(sampleScript())
        var dismissed = false
        // Cross the inline limit without exceeding the draft cache or import limit.
        val source = "// unsaved live script marker\n" +
            ("// " + "x".repeat(76) + "\n").repeat(220)
        assertTrue(source.length > LslScriptEditorLogic.INLINE_SAVEABLE_SOURCE_MAX_CHARS)

        setSessionConnectionState(app, ConnectionState.CONNECTED)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    LslScriptEditorDialog(
                        host = app.host,
                        inventoryItem = script.value,
                        onDismiss = { dismissed = true },
                        readOnly = false,
                        isNewScript = true,
                    )
                }
            }
            composeRule.waitForIdle()
            val input = composeRule.onNodeWithTag("lsl_source_input")
            input.performTextReplacement(source)
            composeRule.waitForIdle()
            assertEquals(source, app.host.scriptEditorDrafts.get(script.value.id))

            composeRule.runOnUiThread {
                // Actual bounded LRU evicts this editor's backup when other drafts arrive.
                repeat(ScriptEditorDraftStore.DEFAULT_MAX_ENTRIES) {
                    app.host.scriptEditorDrafts.put(UUID.randomUUID(), source)
                }
                assertNull(app.host.scriptEditorDrafts.get(script.value.id))
                script.value = script.value.copy(name = "Renamed.lsl")
            }
            composeRule.waitForIdle()
            val _ = input.assertTextContains("unsaved live script marker", substring = true)
            val _ = composeRule.onNodeWithTag("lsl_save_compile_button").assertIsEnabled()

            // A same-item asset metadata change reruns the load effect, but may not replace live edits.
            composeRule.runOnUiThread {
                script.value = script.value.copy(assetId = UUID.randomUUID())
            }
            composeRule.waitForIdle()
            val _ = input.assertTextContains("unsaved live script marker", substring = true)
            val _ = composeRule.onNodeWithTag("lsl_save_compile_button").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("lsl_close_button").performClick()
            composeRule.waitForIdle()
            assertFalse(dismissed)
            val _ = composeRule.onNodeWithTag("lsl_discard_confirm").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("lsl_discard_cancel").performClick()
            composeRule.waitForIdle()
            assertFalse(dismissed)
            val _ = input.assertTextContains("unsaved live script marker", substring = true)
        } finally {
            setSessionConnectionState(app, ConnectionState.DISCONNECTED)
            app.host.scriptEditorDrafts.clear()
        }
    }

    @Test
    fun readOnlyModeHidesDictationAutocompleteAndSignatureBars() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val fakeClient = FakeSpeechRecognizerClient()
        val controller = ChatVoiceDictationController(clientFactory = { fakeClient })
        val hooks = ComposerDictationTestHooks(isAvailable = true, controllerFactory = { controller })

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalComposerDictationTestHooks provides hooks) {
                    LslScriptEditorDialog(
                        host = app.host,
                        inventoryItem = sampleScript(),
                        onDismiss = {},
                        readOnly = true,
                        isNewScript = false,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("lsl_dictate_button").assertDoesNotExist()
        composeRule.onNodeWithTag("lsl_autocomplete_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("lsl_signature_hint_bar").assertDoesNotExist()
    }

    @Test
    fun manualEditDuringActiveDictationCancelsDictationPreservesEditAndIgnoresLateCallbacks() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val fakeClient = FakeSpeechRecognizerClient()
        val fakeVoiceMic = FakeVoiceMicCoordinator(live = true, sessionActive = true)
        val controller = ChatVoiceDictationController(
            clientFactory = { fakeClient },
            voiceMicCoordinator = fakeVoiceMic,
        )
        val hooks = ComposerDictationTestHooks(
            isAvailable = true,
            controllerFactory = { controller },
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalComposerDictationTestHooks provides hooks) {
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
        sourceInput.performTextReplacement("llSay(0, \"Base\");")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lsl_dictate_button").performClick()
        composeRule.waitForIdle()
        assertTrue(fakeVoiceMic.muted)

        composeRule.runOnUiThread {
            fakeClient.activeCallback?.onPartialResults("PartialDictation")
        }
        composeRule.waitForIdle()
        val _ = sourceInput.assertTextContains("PartialDictation", substring = true)

        // Manual edit during active dictation cancels dictation and preserves the manual edit
        val manualText = "llSay(0, \"ManualEdit\");"
        sourceInput.performTextReplacement(manualText)
        composeRule.waitForIdle()

        assertEquals(1, fakeClient.cancelCount)
        assertFalse("Expected spatial voice mic to be restored on manual edit cancel", fakeVoiceMic.muted)
        val _ = sourceInput.assertTextContains(manualText, substring = true)

        // Late dictation callbacks from the cancelled session must be ignored
        composeRule.runOnUiThread {
            fakeClient.activeCallback?.onPartialResults("LatePartial")
            fakeClient.activeCallback?.onResults("LateFinal")
        }
        composeRule.waitForIdle()
        val _ = sourceInput.assertTextContains(manualText, substring = true)
        val semanticsText = sourceInput.fetchSemanticsNode().config.toString()
        assertFalse(semanticsText.contains("LatePartial"))
        assertFalse(semanticsText.contains("LateFinal"))
    }

    @Test
    fun undoAndRedoDuringActiveDictationCancelDictationAndDiscardPartialPreview() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val fakeClient = FakeSpeechRecognizerClient()
        val controller = ChatVoiceDictationController(clientFactory = { fakeClient })
        val hooks = ComposerDictationTestHooks(isAvailable = true, controllerFactory = { controller })

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalComposerDictationTestHooks provides hooks) {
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
        val firstEdit = "llSay(0, \"First\");"
        val secondEdit = "llSay(0, \"Second\");"
        sourceInput.performTextReplacement(firstEdit)
        composeRule.waitForIdle()
        sourceInput.performTextReplacement(secondEdit)
        composeRule.waitForIdle()

        // Start dictation and stream a partial preview
        val _ = composeRule.onNodeWithTag("lsl_dictate_button").performClick()
        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            fakeClient.activeCallback?.onPartialResults("PartialNoise")
        }
        composeRule.waitForIdle()
        val _ = sourceInput.assertTextContains("PartialNoise", substring = true)

        // Undo cancels dictation, discards preview, and restores firstEdit
        val _ = composeRule.onNodeWithTag("lsl_undo_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, fakeClient.cancelCount)
        val _ = sourceInput.assertTextContains(firstEdit, substring = true)
        assertFalse(sourceInput.fetchSemanticsNode().config.toString().contains("PartialNoise"))

        // Start dictation again and stream another partial preview
        val _ = composeRule.onNodeWithTag("lsl_dictate_button").performClick()
        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            fakeClient.activeCallback?.onPartialResults("SecondNoise")
        }
        composeRule.waitForIdle()
        val _ = sourceInput.assertTextContains("SecondNoise", substring = true)

        // Redo cancels dictation, discards preview, and restores secondEdit
        val _ = composeRule.onNodeWithTag("lsl_redo_button").performClick()
        composeRule.waitForIdle()
        assertEquals(2, fakeClient.cancelCount)
        val _ = sourceInput.assertTextContains(secondEdit, substring = true)
        assertFalse(sourceInput.fetchSemanticsNode().config.toString().contains("SecondNoise"))
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun simulatorSaveDuringActiveDictationRestoresBaseSourceUploadsExactSourceAndUpdatesInitialSource() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val fakeClient = FakeSpeechRecognizerClient()
        val controller = ChatVoiceDictationController(clientFactory = { fakeClient })
        val hooks = ComposerDictationTestHooks(isAvailable = true, controllerFactory = { controller })

        val session = app.host.session
        val httpField = session.javaClass.getDeclaredField("http").apply { isAccessible = true }
        val capsField = session.javaClass.getDeclaredField("_capabilities").apply { isAccessible = true }
        val originalHttp = httpField.get(session)
        val capsFlow = capsField.get(session) as MutableStateFlow<Map<String, String>>
        val originalCaps = capsFlow.value

        val uploadedSources = mutableListOf<String>()
        val uploaderUrl = "https://sim.example.test/upload/script"
        val capUrl = "https://sim.example.test/cap/update-script"
        val fakeHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = request("GET", url, null, null, headers, timeoutMs)

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                capUrl -> HttpResponse(
                    status = 200,
                    headers = emptyMap(),
                    body = Llsd.toXml(mapOf("uploader" to uploaderUrl, "state" to "upload")).toByteArray(),
                )

                uploaderUrl -> {
                    uploadedSources.add(body?.toString(Charsets.UTF_8).orEmpty())
                    HttpResponse(
                        status = 200,
                        headers = emptyMap(),
                        body = Llsd.toXml(
                            mapOf(
                                "state" to "complete",
                                "compiled" to true,
                                "running" to true,
                                "errors" to emptyList<String>(),
                                "new_asset" to UUID.randomUUID(),
                            ),
                        ).toByteArray(),
                    )
                }

                else -> HttpResponse(status = 404, headers = emptyMap(), body = ByteArray(0))
            }
        }

        try {
            httpField.set(session, fakeHttp)
            capsFlow.value = mapOf("UpdateScriptAgent" to capUrl)
            setSessionConnectionState(app, ConnectionState.CONNECTED)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(LocalComposerDictationTestHooks provides hooks) {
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

            val validScript = "default\n{\n    state_entry()\n    {\n        llSay(0, \"Saved\");\n    }\n}"
            val sourceInput = composeRule.onNodeWithTag("lsl_source_input")
            sourceInput.performTextReplacement(validScript)
            composeRule.waitForIdle()

            // Start dictation and inject an unconfirmed partial transcript that would also break LSL syntax
            val _ = composeRule.onNodeWithTag("lsl_dictate_button").performClick()
            composeRule.waitForIdle()
            composeRule.runOnUiThread {
                fakeClient.activeCallback?.onPartialResults("UNCOMMITTED_PARTIAL")
            }
            composeRule.waitForIdle()
            val _ = sourceInput.assertTextContains("UNCOMMITTED_PARTIAL", substring = true)

            // Tap Save & Compile while dictation is active
            val _ = composeRule.onNodeWithTag("lsl_save_compile_button").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                uploadedSources.isNotEmpty()
            }
            composeRule.waitForIdle()

            assertEquals(1, fakeClient.cancelCount)
            assertEquals(listOf(validScript), uploadedSources)
            val _ = sourceInput.assertTextContains(validScript, substring = true)
            assertFalse(sourceInput.fetchSemanticsNode().config.toString().contains("UNCOMMITTED_PARTIAL"))
            // Compile success sets initialSource = sourceToSave, clearing dirty state and showing compiled banner
            val _ = composeRule.onNodeWithTag("lsl_status_banner").assertIsDisplayed()
        } finally {
            httpField.set(session, originalHttp)
            capsFlow.value = originalCaps
            setSessionConnectionState(app, ConnectionState.DISCONNECTED)
        }
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun lagHealthBadgeAppliesUndoableQuickFixAndDoesNotBlockSaveCompile() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val httpField = session.javaClass.getDeclaredField("http")
        httpField.isAccessible = true
        val originalHttp = httpField.get(session) as Http
        val capsField = session.javaClass.getDeclaredField("_capabilities")
        capsField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val capsFlow = capsField.get(session) as MutableStateFlow<Map<String, String>>
        val originalCaps = capsFlow.value
        val capUrl = "https://sim.example.test/cap/update-script-agent"
        val uploaderUrl = "https://sim.example.test/cap/uploader/lag-warning-test"
        val uploadedSources = mutableListOf<String>()

        val fakeHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(status = 404, headers = emptyMap(), body = ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                capUrl -> HttpResponse(
                    status = 200,
                    headers = emptyMap(),
                    body = Llsd.toXml(mapOf("uploader" to uploaderUrl, "state" to "upload")).toByteArray(),
                )

                uploaderUrl -> {
                    uploadedSources.add(body.toString(Charsets.UTF_8))
                    HttpResponse(
                        status = 200,
                        headers = emptyMap(),
                        body = Llsd.toXml(
                            mapOf(
                                "state" to "complete",
                                "compiled" to true,
                                "running" to true,
                                "errors" to emptyList<String>(),
                                "new_asset" to UUID.randomUUID(),
                            ),
                        ).toByteArray(),
                    )
                }

                else -> HttpResponse(status = 404, headers = emptyMap(), body = ByteArray(0))
            }
        }

        try {
            httpField.set(session, fakeHttp)
            capsFlow.value = mapOf("UpdateScriptAgent" to capUrl)
            setSessionConnectionState(app, ConnectionState.CONNECTED)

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

            val warningScript = """
                default
                {
                    state_entry()
                    {
                        llListen(0, "", NULL_KEY, "");
                        llSetTimerEvent(0.1);
                    }
                }
            """.trimIndent()
            val sourceInput = composeRule.onNodeWithTag("lsl_source_input")
            sourceInput.performTextReplacement(warningScript)
            composeRule.mainClock.advanceTimeBy(400L)
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodes(
                    hasTestTag("lsl_lint_badge") and hasText("Lag Health", substring = true, ignoreCase = true),
                ).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()

            val lintBadge = composeRule.onNodeWithTag("lsl_lint_badge")
            val _ = lintBadge.assertIsDisplayed()
            val _ = lintBadge.assertHeightIsAtLeast(48.dp)
            val _ = lintBadge.assertTextContains("Lag Health · 2", substring = true)

            // Expand Lag Health diagnostics panel and inspect one-tap Quick Fix button
            val _ = lintBadge.performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("lsl_status_banner").assertIsDisplayed()
            val quickFixBtn = composeRule.onNodeWithTag("lsl_lint_quick_fix_0")
            val _ = quickFixBtn.assertIsDisplayed()
            val _ = quickFixBtn.assertHeightIsAtLeast(48.dp)

            // Tapping Quick Fix patches llListen to llGetOwner() and lowers warning count to 1
            val _ = quickFixBtn.performClick()
            composeRule.mainClock.advanceTimeBy(400L)
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodes(
                    hasTestTag("lsl_lint_badge") and hasText("Lag Health · 1", substring = true),
                ).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()
            val _ = sourceInput.assertTextContains("llListen(0, \"\", llGetOwner(), \"\");", substring = true)

            // Undo reverses the quick-fix patch cleanly
            val _ = composeRule.onNodeWithTag("lsl_undo_button").performClick()
            composeRule.mainClock.advanceTimeBy(400L)
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodes(
                    hasTestTag("lsl_lint_badge") and hasText("Lag Health · 2", substring = true),
                ).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()
            val _ = sourceInput.assertTextContains("llListen(0, \"\", NULL_KEY, \"\");", substring = true)

            // Save & Compile succeeds unblocked when only performance warnings exist
            val _ = composeRule.onNodeWithTag("lsl_save_compile_button").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                uploadedSources.isNotEmpty()
            }
            composeRule.waitForIdle()
            assertEquals(1, uploadedSources.size)
            assertTrue(
                "Upload-anyway gate must not appear for warnings-only scripts",
                composeRule.onAllNodes(hasTestTag("lsl_upload_anyway_button")).fetchSemanticsNodes().isEmpty(),
            )
            // Lag Health badge remains visible after compiling with warnings
            val _ = lintBadge.assertTextContains("Lag Health · 2", substring = true)
        } finally {
            httpField.set(session, originalHttp)
            capsFlow.value = originalCaps
            setSessionConnectionState(app, ConnectionState.DISCONNECTED)
        }
    }
}
