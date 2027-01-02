package app.linkpoint.viewer.ui

import app.linkpoint.core.UiInteractionAudioScanner
import app.linkpoint.viewer.isExplicitSlimExport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import java.io.File

/**
 * Zero-raw static audit guardrail ensuring every interactive control in
 * `app/src/main/kotlin/app/linkpoint/viewer/` and `wear/src/main/kotlin/app/linkpoint/wear/ui/`
 * routes through audio-aware modifiers/primitives (`Modifier.audioClickable`,
 * `Modifier.audioCombinedClickable`, `Modifier.audioSelectable`, `Modifier.audioToggleable`,
 * `Themed*`, `WearAudio*`) and that discrete `detectTapGestures` / `.onKeyEvent` handlers emit
 * UI interaction audio or carry an explicit reviewed quiet marker.
 */
class UiInteractionAudioAuditTest {

    @Test
    fun zeroRawClickableSelectableOrToggleableInUiScreens() {
        val violations = if (isExplicitSlimExport(File("."))) {
            UiInteractionAudioScanner.scanDirectory(UiInteractionAudioScanner.resolveLocalViewerRoot())
        } else {
            val viewerRoots = UiInteractionAudioScanner.resolveViewerRoots()
            UiInteractionAudioScanner.scanDirectories(viewerRoots)
        }

        assertTrue(
            "UI interaction audio violations found across viewer roots:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun everyAllowedAudioPrimitiveFileExistsAcrossScannedViewerRoots() {
        Assume.assumeTrue(
            "Full repository checkout required to verify ALLOWED_AUDIO_PRIMITIVE_FILES across sibling modules",
            !isExplicitSlimExport(File(".")),
        )
        val viewerRoots = UiInteractionAudioScanner.resolveViewerRoots()
        val missingPrimitiveFiles = UiInteractionAudioScanner.findMissingAllowedAudioPrimitiveFiles(viewerRoots)

        assertTrue(
            "ALLOWED_AUDIO_PRIMITIVE_FILES entries not found on disk across scanned viewer roots " +
                "${viewerRoots.map { it.invariantSeparatorsPath }}:\n" +
                missingPrimitiveFiles.joinToString("\n"),
            missingPrimitiveFiles.isEmpty(),
        )
    }

    @Test
    fun zeroRawInteractiveControlsInWearUiScreens() {
        Assume.assumeTrue(
            "Full repository checkout required for optional :wear UI audio audit",
            !isExplicitSlimExport(File(".")),
        )
        val wearUiRoot = UiInteractionAudioScanner.resolveWearUiRoot()
        val violations = UiInteractionAudioScanner.scanWearDirectory(wearUiRoot)

        assertTrue(
            "Wear UI interaction audio violations found in wear/src/main/kotlin/app/linkpoint/wear/ui/:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun scannerRejectsRawModifiersInUiScreensAndRequiresNarrowMarkersInPrimitiveFiles() {
        val screenWithViolations =
            """
            package app.linkpoint.viewer.ui
            import androidx.compose.ui.Modifier
            fun SampleScreen() {
                val a = Modifier.clickable(role = Role.Button) { }
                val b = Modifier.combinedClickable(role = Role.Button, onClick = { }, onLongClick = { })
                val c = Modifier.selectable(selected = false, role = Role.Tab) { }
                val d = Modifier.toggleable(value = true, role = Role.Switch) { }
                val e = Modifier.audioClickable(role = Role.Button) { }
                val f = Modifier.audioCombinedClickable(
                    role = Role.Button,
                    onClickLabel = "Open",
                    onLongClickLabel = "Select",
                    onClick = { },
                    onLongClick = { },
                )
                val g = Modifier.audioSelectable(selected = false, role = Role.Tab) { }
                val h = Modifier.audioToggleable(value = true, role = Role.Switch) { }
                // Modifier.clickable { }
                // Modifier.combinedClickable(onClick = {})
                val literal = ".toggleable(value = false)"
            }
            """.trimIndent()

        val violations = UiInteractionAudioScanner.scanSource("SampleScreen.kt", screenWithViolations)
        assertEquals(
            listOf("clickable", "combinedClickable", "selectable", "toggleable"),
            violations.map { it.modifierName },
        )

        // Previously whole-file-exempt primitive files must now flag unannotated raw modifiers.
        for (allowedFile in UiInteractionAudioScanner.ALLOWED_AUDIO_PRIMITIVE_FILES) {
            assertEquals(
                "Unannotated raw modifiers inside primitive $allowedFile must be flagged",
                listOf("clickable", "combinedClickable", "selectable", "toggleable"),
                UiInteractionAudioScanner.scanSource(allowedFile, screenWithViolations).map { it.modifierName },
            )
        }

        // Narrow line-scoped `// ui-audio-primitive:` markers are honored inside primitive files only.
        val annotatedPrimitive =
            """
            package app.linkpoint.viewer.ui.components
            import androidx.compose.ui.Modifier
            fun PrimitiveWrapper() {
                // ui-audio-primitive: wrapper dispatches UI audio
                val a = Modifier.clickable(role = Role.Button) { }
                // ui-audio-primitive: wrapper dispatches UI audio
                Button(onClick = {}) {}
            }
            """.trimIndent()

        for (allowedFile in UiInteractionAudioScanner.ALLOWED_AUDIO_PRIMITIVE_FILES) {
            assertTrue(
                "Line-annotated primitive $allowedFile must pass",
                UiInteractionAudioScanner.scanSource(allowedFile, annotatedPrimitive).isEmpty(),
            )
            assertTrue(
                "Line-annotated primitive ui/$allowedFile must pass",
                UiInteractionAudioScanner.scanSource("ui/$allowedFile", annotatedPrimitive).isEmpty(),
            )
        }
        assertEquals(
            "ui-audio-primitive marker must NOT bypass scanner in non-primitive screen files",
            listOf("clickable", "Button"),
            UiInteractionAudioScanner.scanSource("RegularScreen.kt", annotatedPrimitive).map { it.modifierName },
        )
    }

    @Test
    fun scannerRejectsRawSwitchAndClickableOrToggleableSurfaceWhileAllowingNonInteractiveSurface() {
        val screenWithMaterialControls =
            """
            package app.linkpoint.viewer.ui
            import androidx.compose.material3.Surface
            import androidx.compose.material3.Switch
            import androidx.compose.ui.Modifier
            fun SampleControlsScreen() {
                Switch(
                    checked = true,
                    onCheckedChange = {},
                )
                Surface(
                    onClick = {},
                    modifier = Modifier,
                ) {
                }
                Surface(
                    checked = true,
                    onCheckedChange = {},
                    modifier = Modifier,
                ) {
                }
                Surface(
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.audioClickable(onClick = {}),
                ) {
                }
                Surface(
                    shape = MaterialTheme.shapes.small,
                ) {
                }
                ThemedSwitch(
                    checked = true,
                    onCheckedChange = {},
                )
                // Switch(checked = false, onCheckedChange = {})
                // Surface(onClick = {}) {}
                val literal = "Switch(checked = true) Surface(onClick = {}) Surface(onCheckedChange = {})"
            }
            """.trimIndent()

        val violations = UiInteractionAudioScanner.scanSource("SampleControlsScreen.kt", screenWithMaterialControls)
        assertEquals(
            listOf(
                UiInteractionAudioScanner.RAW_SWITCH_VIOLATION,
                UiInteractionAudioScanner.CLICKABLE_SURFACE_VIOLATION,
                UiInteractionAudioScanner.TOGGLEABLE_SURFACE_VIOLATION,
            ),
            violations.map { it.modifierName },
        )

        val nonClickableSurfaceOnly =
            """
            package app.linkpoint.viewer.ui
            import androidx.compose.material3.Surface
            import androidx.compose.ui.Modifier
            fun DecorativeSurfaceScreen() {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.audioSelectable(selected = true, onClick = {}),
                ) {
                }
            }
            """.trimIndent()
        assertTrue(
            "Non-clickable Surface with audioSelectable modifier must not be flagged",
            UiInteractionAudioScanner.scanSource("DecorativeSurfaceScreen.kt", nonClickableSurfaceOnly).isEmpty(),
        )
    }

    @Test
    fun scannerRejectsAllExpandedRawControlsOverlaysAndDirectSkinSlider() {
        val screenWithAllRawControls =
            """
            package app.linkpoint.viewer.ui
            import androidx.compose.ui.Modifier
            fun SampleExpandedScreen() {
                Button(onClick = {}) {}
                IconButton(onClick = {}) {}
                FilledTonalButton(onClick = {}) {}
                OutlinedButton(onClick = {}) {}
                TextButton(onClick = {}) {}
                FloatingActionButton(onClick = {}) {}
                SmallFloatingActionButton(onClick = {}) {}
                LargeFloatingActionButton(onClick = {}) {}
                ExtendedFloatingActionButton(onClick = {}) {}
                FilledIconToggleButton(checked = true, onCheckedChange = {}) {}
                FilledTonalIconToggleButton(checked = true, onCheckedChange = {}) {}
                OutlinedIconToggleButton(checked = true, onCheckedChange = {}) {}
                Checkbox(checked = true, onCheckedChange = {})
                RadioButton(selected = true, onClick = {})
                FilterChip(selected = true, onClick = {}, label = {})
                ElevatedFilterChip(selected = true, onClick = {}, label = {})
                AssistChip(onClick = {}, label = {})
                ElevatedAssistChip(onClick = {}, label = {})
                ElevatedSuggestionChip(onClick = {}, label = {})
                LeadingIconTab(selected = true, onClick = {}, text = {}, icon = {})
                Slider(value = 0.5f, onValueChange = {})
                DropdownMenu(expanded = true, onDismissRequest = {}) {}
                DropdownMenuItem(text = {}, onClick = {})
                AlertDialog(onDismissRequest = {}, confirmButton = {})
                ModalBottomSheet(onDismissRequest = {}) {}
                NavigationBarItem(selected = true, onClick = {}, icon = {})
                NavigationRailItem(selected = true, onClick = {}, icon = {})
                Card(onClick = {}, modifier = Modifier) {}
                ElevatedCard(onClick = {}, modifier = Modifier) {}
                OutlinedCard(onClick = {}, modifier = Modifier) {}
                Popup(onDismissRequest = {}) {}
                Dialog(onDismissRequest = {}) {}
                SkinSlider(value = 0.5f, onValueChange = {})
            }
            """.trimIndent()

        val violations = UiInteractionAudioScanner.scanSource("SampleExpandedScreen.kt", screenWithAllRawControls)
        assertEquals(
            listOf(
                "Button",
                "IconButton",
                "FilledTonalButton",
                "OutlinedButton",
                "TextButton",
                "FloatingActionButton",
                "SmallFloatingActionButton",
                "LargeFloatingActionButton",
                "ExtendedFloatingActionButton",
                "FilledIconToggleButton",
                "FilledTonalIconToggleButton",
                "OutlinedIconToggleButton",
                "Checkbox",
                "RadioButton",
                "FilterChip",
                "ElevatedFilterChip",
                "AssistChip",
                "ElevatedAssistChip",
                "ElevatedSuggestionChip",
                "LeadingIconTab",
                "Slider",
                "DropdownMenu",
                "DropdownMenuItem",
                "AlertDialog",
                "ModalBottomSheet",
                "NavigationBarItem",
                "NavigationRailItem",
                UiInteractionAudioScanner.CLICKABLE_CARD_VIOLATION,
                UiInteractionAudioScanner.CLICKABLE_ELEVATED_CARD_VIOLATION,
                UiInteractionAudioScanner.CLICKABLE_OUTLINED_CARD_VIOLATION,
                UiInteractionAudioScanner.RAW_POPUP_VIOLATION,
                UiInteractionAudioScanner.RAW_DIALOG_VIOLATION,
                UiInteractionAudioScanner.DIRECT_SKIN_SLIDER_VIOLATION,
            ),
            violations.map { it.modifierName },
        )
        assertTrue(
            "Every violation message must point to a Themed* replacement: $violations",
            violations.all { it.toString().contains("Themed") },
        )
    }

    @Test
    fun scannerAllowsNonClickableCardsSharedThemedWrappersAndMaskedCommentsOrStrings() {
        val cleanScreen =
            """
            package app.linkpoint.viewer.ui
            import androidx.compose.ui.Modifier
            fun CleanScreen() {
                Card(shape = MaterialTheme.shapes.medium) {}
                ElevatedCard(shape = MaterialTheme.shapes.medium) {}
                OutlinedCard(shape = MaterialTheme.shapes.medium) {}
                Card(
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.audioClickable(onClick = {}),
                ) {}
                ThemedButton(onClick = {}) {}
                ThemedIconButton(onClick = {}) {}
                ThemedFloatingActionButton(onClick = {}) {}
                ThemedCheckbox(checked = true, onCheckedChange = {})
                ThemedRadioButton(selected = true, onClick = {})
                ThemedFilterChip(selected = true, onClick = {}, label = {})
                ThemedAssistChip(onClick = {}, label = {})
                ThemedSlider(value = 0.5f, onValueChange = {})
                ThemedLabeledSlider(label = "Volume", value = 0.5f, onValueChange = {})
                ThemedDropdownMenu(expanded = true, onDismissRequest = {}) {}
                ThemedDropdownMenuItem(text = {}, onClick = {})
                ThemedDialog(onDismissRequest = {}) {}
                ThemedBottomSheet(onDismissRequest = {}) {}
                ThemedPopup(onDismissRequest = {}) {}
                ThemedNavigationBarItem(selected = true, onClick = {}, icon = {})
                ThemedNavigationRailItem(selected = true, onClick = {}, icon = {})
                // Button(onClick = {}) {} Popup(onDismissRequest = {}) {} SkinSlider(value = 0f, onValueChange = {})
                /*
                 * Dialog(onDismissRequest = {}) {}
                 * Card(onClick = {}) {}
                 * NavigationBarItem(selected = true, onClick = {}, icon = {})
                 */
                val singleLine = "IconButton(onClick = {}) Slider(value = 0f, onValueChange = {})"
                val tripleQuoted = ""${'"'}
                    ModalBottomSheet(onDismissRequest = {}) {}
                    NavigationRailItem(selected = false, onClick = {}, icon = {})
                ""${'"'}
            }
            """.trimIndent()

        val violations = UiInteractionAudioScanner.scanSource("CleanScreen.kt", cleanScreen)
        assertTrue(
            "Clean screen with non-clickable Cards, Themed* controls, and masked comments/strings must have zero violations: $violations",
            violations.isEmpty(),
        )
    }

    @Test
    fun scannerFlagsSilentTapGesturesAndKeyEventsAndDoubleFiringChainsWhileAllowingDragAndTransform() {
        val gestureSample =
            """
            package app.linkpoint.viewer.ui
            import androidx.compose.ui.Modifier
            fun GestureSample(performUiAudio: (UiInteractionSound) -> Unit) {
                val silentTap = Modifier.pointerInput(Unit) {
                    detectTapGestures(onTap = { doThing() })
                }
                val silentKey = Modifier.onKeyEvent { event ->
                    doKey(event)
                    true
                }
                val doubleFire = Modifier
                    .pointerInput(Unit) {
                        detectTapGestures { offset ->
                            performUiAudio(UiInteractionSound.BUTTON_TAP)
                            selectPoint(offset)
                        }
                    }
                    .semantics { contentDescription = "Tile" }
                    .audioClickable(onClick = { selectCenter() })
                val reverseDoubleFire = Modifier
                    .audioClickable(onClick = { selectCenter() })
                    .pointerInput(Unit) {
                        detectTapGestures { offset ->
                            performUiAudio(UiInteractionSound.BUTTON_TAP)
                            selectPoint(offset)
                        }
                    }
                val audioWiredTap = Modifier.pointerInput(Unit) {
                    detectTapGestures(onLongPress = {
                        performUiAudio(UiInteractionSound.BUTTON_TAP)
                        openMenu()
                    })
                }
                val quietTap = Modifier.pointerInput(Unit) {
                    // ui-audio-quiet: consumes interior modal taps
                    detectTapGestures {}
                }
                val quietKey = Modifier
                    // ui-audio-quiet: Escape returns focus to viewport
                    .onKeyEvent { event -> returnFocus(event) }
                val continuousDrag = Modifier.pointerInput(Unit) {
                    detectDragGestures { _, _ -> }
                }
                val continuousTransform = Modifier.pointerInput(Unit) {
                    detectTransformGestures { _, _, _, _ -> }
                }
            }
            """.trimIndent()

        val violations = UiInteractionAudioScanner.scanSource("GestureSample.kt", gestureSample)
        assertEquals(
            listOf(
                UiInteractionAudioScanner.SILENT_TAP_GESTURE_VIOLATION,
                UiInteractionAudioScanner.SILENT_KEY_EVENT_VIOLATION,
                UiInteractionAudioScanner.DOUBLE_FIRING_GESTURE_VIOLATION,
                UiInteractionAudioScanner.DOUBLE_FIRING_GESTURE_VIOLATION,
            ),
            violations.map { it.modifierName },
        )
    }

    @Test
    fun scannerRequiresActualAudioInvocationRatherThanAnEnumOrDispatcherReference() {
        val sample = """
            fun GestureSample() {
                Modifier.pointerInput(Unit) {
                    detectTapGestures { log(UiInteractionSound.BUTTON_TAP) }
                }
                Modifier.onKeyEvent { event ->
                    val callback = LocalUiAudioFeedback.current
                    doKey(event)
                    true
                }
                Modifier.pointerInput(Unit) {
                    detectTapGestures { latestPerformUiAudio(UiInteractionSound.BUTTON_TAP) }
                }
                Modifier.onKeyEvent {
                    currentPerformUiAudio.invoke(UiInteractionSound.BUTTON_TAP)
                    true
                }
                Modifier.pointerInput(Unit) {
                    detectTapGestures { view.playSoundEffect(SoundEffectConstants.CLICK) }
                }
            }
        """.trimIndent()

        assertEquals(
            listOf(
                UiInteractionAudioScanner.SILENT_TAP_GESTURE_VIOLATION,
                UiInteractionAudioScanner.SILENT_KEY_EVENT_VIOLATION,
            ),
            UiInteractionAudioScanner.scanSource("GestureSample.kt", sample).map { it.modifierName },
        )
    }

    @Test
    fun scannerOnlyHonorsRealScopedLineCommentsNotStringOrBlockCommentMarkers() {
        val gestures = """
            fun GestureSample() {
                Modifier.pointerInput(Unit) {
                    val quoted = "// ui-audio-quiet: merely a string"
                    detectTapGestures {}
                    /* // ui-audio-quiet: a nested block comment */
                    detectTapGestures {}
                    detectTapGestures { show("// ui-audio-quiet: same line string") }
                    // ui-audio-quiet: deliberately consumes a tap
                    detectTapGestures {}
                    detectTapGestures {} // ui-audio-quiet: deliberately consumes this tap
                    detectTapGestures {}
                }
            }
        """.trimIndent()
        val violations = UiInteractionAudioScanner.scanSource("GestureSample.kt", gestures)
        assertEquals(listOf(4, 6, 7, 11), violations.map { it.lineNumber })
        assertTrue(violations.all { it.modifierName == UiInteractionAudioScanner.SILENT_TAP_GESTURE_VIOLATION })

        val primitive = """
            fun PrimitiveSample() {
                val quoted = "// ui-audio-primitive: merely a string"
                Button(onClick = {}) {}
                /* // ui-audio-primitive: block comment */
                Button(onClick = {}) {}
                // ui-audio-primitive: genuine wrapper
                Button(onClick = {}) {}
                Button(onClick = {}) {} // ui-audio-primitive: genuine wrapper
                Button(onClick = {}) {}
            }
        """.trimIndent()
        assertEquals(
            listOf(3, 5, 9),
            UiInteractionAudioScanner.scanSource("components/LinkpointUiAudio.kt", primitive).map { it.lineNumber },
        )
        assertEquals(
            listOf(3, 5, 9),
            UiInteractionAudioScanner.scanWearSource("WearUiAudio.kt", primitive).map { it.lineNumber },
        )
        for (nested in listOf("nested/WearUiAudio.kt", "ui/WearUiAudio.kt")) {
            assertEquals(
                listOf(3, 5, 7, 8, 9),
                UiInteractionAudioScanner.scanWearSource(nested, primitive).map { it.lineNumber },
            )
        }
    }

    @Test
    fun scannerEnforcesWearComposeRulesAndNarrowWearPrimitiveMarkers() {
        val wearScreen =
            """
            package app.linkpoint.wear.ui
            fun SampleWearScreen() {
                Button(onClick = {}, label = {})
                CompactButton(onClick = {}, label = {})
                Chip(onClick = {}, label = {})
                ToggleButton(checked = true, onCheckedChange = {}) {}
                TitleCard(onClick = { refresh() }, title = {}) {}
                TitleCard(onClick = {}, enabled = false, title = {}) {}
                WearAudioButton(onClick = {}, label = {})
                WearAudioCompactButton(onClick = {}, label = {})
                WearAudioTitleCard(onClick = { refresh() }, title = {}) {}
            }
            """.trimIndent()

        val violations = UiInteractionAudioScanner.scanWearSource("SampleWearScreen.kt", wearScreen)
        assertEquals(
            listOf(
                "Button",
                "CompactButton",
                "Chip",
                "ToggleButton",
                UiInteractionAudioScanner.CLICKABLE_WEAR_TITLE_CARD_VIOLATION,
            ),
            violations.map { it.modifierName },
        )
        assertTrue(
            "Wear violations must recommend WearAudio* wrappers: $violations",
            violations.all { it.toString().contains("WearAudio") },
        )

        val unannotatedWearPrimitive = "fun WearAudioButton() { Button(onClick = {}, label = {}) }"
        assertEquals(
            "Unannotated Button inside WearUiAudio.kt must be flagged",
            listOf("Button"),
            UiInteractionAudioScanner.scanWearSource("WearUiAudio.kt", unannotatedWearPrimitive)
                .map { it.modifierName },
        )

        val annotatedWearPrimitive =
            """
            fun WearAudioButton() {
                // ui-audio-primitive: wraps Wear Button with click audio
                Button(onClick = {}, label = {})
            }
            """.trimIndent()
        assertTrue(
            "Line-annotated WearUiAudio.kt primitive must pass",
            UiInteractionAudioScanner.scanWearSource("WearUiAudio.kt", annotatedWearPrimitive).isEmpty(),
        )
    }

    @Test
    fun scannerCatchesWearAlertDialogNewerMaterial3ControlsAndClickableWearCards() {
        val wearScreen =
            """
            package app.linkpoint.wear.ui
            fun SampleModernWearScreen() {
                AlertDialog(visible = true, onDismissRequest = {}, title = {}) {}
                FilledTonalButton(onClick = {}, label = {})
                OutlinedButton(onClick = {}, label = {})
                SwitchButton(checked = true, onCheckedChange = {}, label = {})
                CheckboxButton(checked = false, onCheckedChange = {}, label = {})
                RadioButton(selected = true, onSelect = {}, label = {})
                IconButton(onClick = {}) {}
                Slider(value = 0.5f, onValueChange = {})
                Card(onClick = {}) {}
                AppCard(onClick = {}, appName = {}, time = {}, title = {}) {}
                OutlinedCard(onClick = {}) {}
                Card(onClick = {}, enabled = false) {}
                WearAudioAlertDialog(visible = true, onDismissRequest = {}, title = {}) {}
            }
            """.trimIndent()

        val violations = UiInteractionAudioScanner.scanWearSource("SampleModernWearScreen.kt", wearScreen)
        assertEquals(
            listOf(
                "AlertDialog",
                "FilledTonalButton",
                "OutlinedButton",
                "SwitchButton",
                "CheckboxButton",
                "RadioButton",
                "IconButton",
                "Slider",
                UiInteractionAudioScanner.CLICKABLE_WEAR_CARD_VIOLATION,
                UiInteractionAudioScanner.CLICKABLE_WEAR_CARD_VIOLATION,
                UiInteractionAudioScanner.CLICKABLE_WEAR_CARD_VIOLATION,
            ),
            violations.map { it.modifierName },
        )
        assertTrue(
            "All Wear violations must recommend WearAudio* wrappers: $violations",
            violations.all { it.toString().contains("WearAudio") },
        )
    }

    @Test
    fun allowlistContainsOnlyDedicatedPrimitiveAndOverlayHostFiles() {
        assertEquals(
            setOf(
                "components/LinkpointUiAudio.kt",
                "components/AccessibleFocusAndTextField.kt",
                "components/AccessibleToggleAndMenuControls.kt",
                "components/AccessiblePrecisionSliders.kt",
                "components/ThemedControls.kt",
                "components/ThemedSelectionControls.kt",
                "components/ThemedCardsAndClickableSurfaces.kt",
                "components/ThemedDialogsAndMenus.kt",
                "components/ThemedDialog.kt",
                "components/ThemedBottomSheet.kt",
                "components/ThemedHudChip.kt",
                "components/AccessibleModalOverlayHost.kt",
                "components/SkinSliderControl.kt",
            ),
            UiInteractionAudioScanner.ALLOWED_AUDIO_PRIMITIVE_FILES,
        )

        val bypassSample = "fun Screen() { Popup(onDismissRequest = {}) {}; SkinSlider(value = 0f, onValueChange = {}) }"
        assertEquals(
            listOf(UiInteractionAudioScanner.RAW_POPUP_VIOLATION, UiInteractionAudioScanner.DIRECT_SKIN_SLIDER_VIOLATION),
            UiInteractionAudioScanner.scanSource("components/DesktopWindowAccessibilityControls.kt", bypassSample)
                .map { it.modifierName },
        )
        assertEquals(
            listOf(UiInteractionAudioScanner.RAW_POPUP_VIOLATION, UiInteractionAudioScanner.DIRECT_SKIN_SLIDER_VIOLATION),
            UiInteractionAudioScanner.scanSource("components/ParcelAudioBar.kt", bypassSample)
                .map { it.modifierName },
        )
    }

    @Test
    fun scannerMasksCharacterLiteralsContainingQuotesWithoutInvertingSubsequentCode() {
        val fixtureWithCharLiterals =
            """
            package app.linkpoint.viewer.ui
            import androidx.compose.ui.Modifier
            fun LexerAndDialogSample(ch: Char, c: Char) {
                val isDoubleQuote = ch == '"'
                val isEscapedDoubleQuote = ch == '\"'
                val isSingleQuote = ch == '\''
                val isBackslash = ch == '\\'
                val matchesTriple = ch == '"' || c == '"' || ch == '\'' || ch == '`'
                Button(onClick = {}) {}
                val modifier = Modifier.clickable(onClick = {})
                val hiddenInString = "TextButton(onClick = {}) {}"
                OutlinedButton(onClick = {}) {}
            }
            """.trimIndent()

        val violations = UiInteractionAudioScanner.scanSource(
            "ui/LslScriptEditorDialogFixture.kt",
            fixtureWithCharLiterals,
        )
        assertEquals(
            listOf("Button", "clickable", "OutlinedButton"),
            violations.map { it.modifierName },
        )
    }

    @Test
    fun scannerFlagsAllFifteenNewlyTrackedMaterial3ControlsWithThemedGuidance() {
        val screenWithFifteenControls =
            """
            package app.linkpoint.viewer.ui
            fun SampleFifteenNewControls() {
                ExposedDropdownMenuBox(expanded = true, onExpandedChange = {}) {}
                ExposedDropdownMenu(expanded = true, onDismissRequest = {}) {}
                Tab(selected = true, onClick = {}) {}
                IconToggleButton(checked = true, onCheckedChange = {}) {}
                FilledIconButton(onClick = {}) {}
                FilledTonalIconButton(onClick = {}) {}
                OutlinedIconButton(onClick = {}) {}
                ElevatedButton(onClick = {}) {}
                InputChip(selected = true, onClick = {}, label = {})
                SuggestionChip(onClick = {}, label = {})
                TriStateCheckbox(state = ToggleableState.On, onClick = {})
                RangeSlider(value = 0f..1f, onValueChange = {})
                SegmentedButton(selected = true, onClick = {}, shape = RectangleShape) {}
                BasicAlertDialog(onDismissRequest = {}) {}
                NavigationDrawerItem(label = {}, selected = true, onClick = {})
            }
            """.trimIndent()

        val expectedControls = listOf(
            "ExposedDropdownMenuBox",
            "ExposedDropdownMenu",
            "Tab",
            "IconToggleButton",
            "FilledIconButton",
            "FilledTonalIconButton",
            "OutlinedIconButton",
            "ElevatedButton",
            "InputChip",
            "SuggestionChip",
            "TriStateCheckbox",
            "RangeSlider",
            "SegmentedButton",
            "BasicAlertDialog",
            "NavigationDrawerItem",
        )
        val violations = UiInteractionAudioScanner.scanSource(
            "ui/SampleFifteenNewControls.kt",
            screenWithFifteenControls,
        )
        assertEquals(expectedControls, violations.map { it.modifierName })
        assertTrue(
            "Every newly added control violation must include Themed* guidance: $violations",
            violations.all { it.toString().contains("Themed") },
        )
    }

    @Test
    fun scannerCoversViewerUpdatePackageAndFlagsRawControlsInUpdateGate() {
        val viewerRoot = UiInteractionAudioScanner.resolveViewerRoot()
        val updateGateFile = viewerRoot.resolve("ui/update/UpdateGate.kt")
        assertTrue(
            "Expected resolveViewerRoot() to include ui/update/UpdateGate.kt",
            updateGateFile.isFile,
        )
        assertTrue(
            "Production ui/update/UpdateGate.kt must have zero audio scanner violations",
            UiInteractionAudioScanner.scanDirectory(viewerRoot.resolve("ui/update")).isEmpty(),
        )

        val regressedUpdateGate =
            """
            package app.linkpoint.viewer.ui.update
            fun UpdateGateRegression() {
                Button(onClick = {}) {}
                TextButton(onClick = {}) {}
                OutlinedButton(onClick = {}) {}
            }
            """.trimIndent()
        val violations = UiInteractionAudioScanner.scanSource("ui/update/UpdateGate.kt", regressedUpdateGate)
        assertEquals(
            listOf("Button", "TextButton", "OutlinedButton"),
            violations.map { it.modifierName },
        )
    }

    @Test
    fun scannerRejectsRawCustomAccessibilityActionAndHonorsPrimitiveAndQuietMarkers() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            import androidx.compose.ui.semantics.CustomAccessibilityAction
            fun SampleScreen(existing: List<CustomAccessibilityAction>, performUiAudio: (UiInteractionSound) -> Unit) {
                val raw = CustomAccessibilityAction("Move up") { true }
                val wrapped = audioCustomAccessibilityAction("Move down", performUiAudio) { true }
                // ui-audio-quiet: intentionally silent test action
                val quiet = CustomAccessibilityAction("Silent") { true }
                val inlineQuiet = CustomAccessibilityAction("Inline silent") { true } // ui-audio-quiet: silent
                // CustomAccessibilityAction("Commented out") { true }
                val literal = "CustomAccessibilityAction(\"String literal\") { true }"
            }
            """.trimIndent()

        val violations = UiInteractionAudioScanner.scanSource("SampleScreen.kt", sample)
        assertEquals(
            listOf(UiInteractionAudioScanner.RAW_CUSTOM_ACCESSIBILITY_ACTION_VIOLATION),
            violations.map { it.modifierName },
        )
        assertEquals(listOf(4), violations.map { it.lineNumber })
        assertTrue(
            "Viewer violation must point to audioCustomAccessibilityAction: $violations",
            violations.single().toString().contains("audioCustomAccessibilityAction"),
        )

        val wearViolations = UiInteractionAudioScanner.scanWearSource("SampleWearScreen.kt", sample)
        assertEquals(
            listOf(UiInteractionAudioScanner.RAW_CUSTOM_ACCESSIBILITY_ACTION_VIOLATION),
            wearViolations.map { it.modifierName },
        )
        assertTrue(
            "Wear violation must point to LocalWearUiAudioFeedback: $wearViolations",
            wearViolations.single().toString().contains("LocalWearUiAudioFeedback"),
        )

        val primitiveSample =
            """
            package app.linkpoint.viewer.ui.components
            fun PrimitiveWrapper() {
                // ui-audio-primitive: wraps CustomAccessibilityAction with UI audio
                val ok = CustomAccessibilityAction("Allowed") { true }
                val unannotated = CustomAccessibilityAction("Missing marker") { true }
            }
            """.trimIndent()

        val primitiveViolations = UiInteractionAudioScanner.scanSource(
            "components/LinkpointUiAudio.kt",
            primitiveSample,
        )
        assertEquals(
            listOf(UiInteractionAudioScanner.RAW_CUSTOM_ACCESSIBILITY_ACTION_VIOLATION),
            primitiveViolations.map { it.modifierName },
        )
        assertEquals(listOf(5), primitiveViolations.map { it.lineNumber })

        val nonPrimitiveViolations = UiInteractionAudioScanner.scanSource(
            "RegularScreen.kt",
            primitiveSample,
        )
        assertEquals(
            "ui-audio-primitive marker must NOT bypass CustomAccessibilityAction check in non-primitive files",
            listOf(4, 5),
            nonPrimitiveViolations.map { it.lineNumber },
        )
    }

    @Test
    fun scannerFlagsSilentPreviewKeyEventsAndUnannotatedNonLambdaKeyHandlers() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            import androidx.compose.ui.Modifier
            fun PreviewKeySample(
                performUiAudio: (UiInteractionSound) -> Unit,
                currentPerformUiAudio: (UiInteractionSound) -> Unit,
                handlerRef: (KeyEvent) -> Boolean,
            ) {
                val silentLocalHandler: (KeyEvent) -> Boolean = { event ->
                    handleQuietly(event)
                    true
                }
                val audioLocalHandler: (KeyEvent) -> Boolean = { event ->
                    dispatchHelper(event = event, performUiAudio = currentPerformUiAudio)
                }
                Modifier.onPreviewKeyEvent { event ->
                    onSubmit()
                    true
                }
                Modifier.onPreviewKeyEvent(handlerRef)
                Modifier.onKeyEvent(handlerRef)
                Modifier.onPreviewKeyEvent(silentLocalHandler)
                Modifier.onPreviewKeyEvent(::externalHandler)
                Modifier.onPreviewKeyEvent { event ->
                    performUiAudio(UiInteractionSound.BUTTON_TAP)
                    true
                }
                Modifier.onPreviewKeyEvent { event ->
                    resolveSound(event)?.let(performUiAudio)
                    true
                }
                Modifier.onPreviewKeyEvent { event ->
                    delegate(event, performUiAudio = performUiAudio)
                }
                Modifier.onPreviewKeyEvent(audioLocalHandler)
                // ui-audio-quiet: Escape clears focus only
                Modifier.onPreviewKeyEvent(handlerRef)
                // ui-audio-primitive: must not bypass outside primitive files
                Modifier.onPreviewKeyEvent(handlerRef)
            }
            """.trimIndent()

        val violations = UiInteractionAudioScanner.scanSource("PreviewKeySample.kt", sample)
        assertEquals(
            listOf(15, 19, 20, 21, 22, 38),
            violations.map { it.lineNumber },
        )
        assertTrue(
            "All violations must report SILENT_KEY_EVENT_VIOLATION: $violations",
            violations.all { it.modifierName == UiInteractionAudioScanner.SILENT_KEY_EVENT_VIOLATION },
        )

        val annotatedPrimitivePreviewKey =
            """
            package app.linkpoint.viewer.ui.components
            import androidx.compose.ui.Modifier
            fun ModalPrimitive(handlerRef: (KeyEvent) -> Boolean) {
                // ui-audio-primitive: modal primitive dispatches close audio via handleDismiss
                Modifier.onPreviewKeyEvent { true }
                // ui-audio-primitive: modal primitive delegates to audio-aware handler
                Modifier.onPreviewKeyEvent(handlerRef)
            }
            """.trimIndent()
        assertTrue(
            "Line-annotated .onPreviewKeyEvent in allowed primitive file must pass",
            UiInteractionAudioScanner.scanSource("components/ThemedDialog.kt", annotatedPrimitivePreviewKey).isEmpty(),
        )
        assertEquals(
            listOf(
                UiInteractionAudioScanner.SILENT_KEY_EVENT_VIOLATION,
                UiInteractionAudioScanner.SILENT_KEY_EVENT_VIOLATION,
            ),
            UiInteractionAudioScanner.scanSource("RegularScreen.kt", annotatedPrimitivePreviewKey)
                .map { it.modifierName },
        )
    }

    @Test
    fun scannerSkipsNonComposeQualifiedCallsWhileFlaggingUnqualifiedAndComposeQualifiedCalls() {
        val nonComposeQualified =
            """
            package app.linkpoint.viewer.ui
            fun DataModelFactory() {
                val a = QuickPrefsControlSpec.Slider(defaultMin = 0f, defaultMax = 1f)
                val b = QuickPrefsControlSpec
                    .Slider(defaultMin = 0f, defaultMax = 1f)
                val c = app.linkpoint.viewer.ui.QuickPrefsControlSpec.Slider(defaultMin = 0f, defaultMax = 1f)
                val d = MyUiModel.Button(label = "Save")
                val e = MyUiModel.Surface(onClick = {})
                val f = MyUiModel.Card(onClick = {})
                val g = MyUiModel.ElevatedCard(onClick = {})
                val h = MyUiModel.OutlinedCard(onClick = {})
                val i = factory().Slider(defaultMin = 0f, defaultMax = 1f)
            }
            """.trimIndent()

        assertTrue(
            "Dot-qualified non-Compose constructors and methods must pass: " +
                UiInteractionAudioScanner.scanSource("QuickPrefsCatalogFixture.kt", nonComposeQualified),
            UiInteractionAudioScanner.scanSource("QuickPrefsCatalogFixture.kt", nonComposeQualified).isEmpty(),
        )

        val composeQualifiedAndUnqualified =
            """
            package app.linkpoint.viewer.ui
            fun BypassAttempts() {
                Slider(value = 0.5f, onValueChange = {})
                androidx.compose.material3.Slider(value = 0.5f, onValueChange = {})
                androidx.compose.material3
                    .Button(onClick = {}) {}
                androidx.compose.ui.window.Dialog(onDismissRequest = {}) {}
                androidx.compose.material3.Surface(onClick = {}) {}
                androidx.compose.material3.Card(onClick = {}) {}
                app.linkpoint.viewer.ui.components.SkinSlider(value = 0.5f, onValueChange = {})
            }
            """.trimIndent()

        assertEquals(
            listOf(
                "Slider",
                "Slider",
                "Button",
                UiInteractionAudioScanner.RAW_DIALOG_VIOLATION,
                UiInteractionAudioScanner.CLICKABLE_SURFACE_VIOLATION,
                UiInteractionAudioScanner.CLICKABLE_CARD_VIOLATION,
                UiInteractionAudioScanner.DIRECT_SKIN_SLIDER_VIOLATION,
            ),
            UiInteractionAudioScanner.scanSource("BypassAttempts.kt", composeQualifiedAndUnqualified)
                .map { it.modifierName },
        )

        val wearQualified =
            """
            package app.linkpoint.wear.ui
            fun WearQualifiedSample() {
                val modelButton = MyWearModel.Button(label = "Safe")
                val modelCard = MyWearModel.TitleCard(onClick = {})
                androidx.wear.compose.material.Button(onClick = {}, label = {})
                androidx.wear.compose.material
                    .TitleCard(onClick = { refresh() }, title = {}) {}
            }
            """.trimIndent()

        assertEquals(
            listOf(
                "Button",
                UiInteractionAudioScanner.CLICKABLE_WEAR_TITLE_CARD_VIOLATION,
            ),
            UiInteractionAudioScanner.scanWearSource("WearQualifiedSample.kt", wearQualified)
                .map { it.modifierName },
        )
    }

    @Test
    fun scannerFlagsUnauditedBackHandlersWhileAllowingAudioWrappersAndMarkers() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            import androidx.activity.compose.BackHandler
            import androidx.activity.compose.PredictiveBackHandler
            fun BackHandlerSample(performUiAudio: (UiInteractionSound) -> Unit, onClose: () -> Unit) {
                BackHandler(onBack = onClose)
                BackHandler(enabled = true) { onClose() }
                PredictiveBackHandler(enabled = true) { flow ->
                    flow.collect {}
                    onClose()
                }
                androidx.activity.compose.BackHandler(onBack = onClose)
                androidx.activity.compose.PredictiveBackHandler(enabled = true) { flow ->
                    flow.collect {}
                    onClose()
                }
                AudioBackHandler(onBack = onClose)
                AudioPredictiveBackHandler(onCommit = onClose)
                BackHandler(enabled = true) {
                    performUiAudio(UiInteractionSound.DRAWER_CLOSE)
                    onClose()
                }
                PredictiveBackHandler(enabled = true) { flow ->
                    flow.collect {}
                    performUiAudio(UiInteractionSound.DRAWER_CLOSE)
                    onClose()
                }
                // ui-audio-quiet: observer emits close audio
                BackHandler(onBack = onClose)
                // ui-audio-quiet: delegates audio to caller
                PredictiveBackHandler(enabled = true) { flow -> flow.collect {} }
                // ui-audio-primitive: must not bypass outside primitive files
                BackHandler(onBack = onClose)
                // BackHandler(onBack = onClose)
                val literal = "PredictiveBackHandler(enabled = true) {}"
            }
            """.trimIndent()

        val violations = UiInteractionAudioScanner.scanSource("BackHandlerSample.kt", sample)
        assertEquals(
            listOf(
                UiInteractionAudioScanner.SILENT_BACK_HANDLER_VIOLATION,
                UiInteractionAudioScanner.SILENT_BACK_HANDLER_VIOLATION,
                UiInteractionAudioScanner.SILENT_PREDICTIVE_BACK_HANDLER_VIOLATION,
                UiInteractionAudioScanner.SILENT_BACK_HANDLER_VIOLATION,
                UiInteractionAudioScanner.SILENT_PREDICTIVE_BACK_HANDLER_VIOLATION,
                UiInteractionAudioScanner.SILENT_BACK_HANDLER_VIOLATION,
            ),
            violations.map { it.modifierName },
        )
        assertTrue(
            "BackHandler violation must point to AudioBackHandler: ${violations.first()}",
            violations.first().toString().contains("AudioBackHandler"),
        )
        assertTrue(
            "PredictiveBackHandler violation must point to AudioPredictiveBackHandler: ${violations[2]}",
            violations[2].toString().contains("AudioPredictiveBackHandler"),
        )

        val wearViolations = UiInteractionAudioScanner.scanWearSource("WearBackSample.kt", sample)
        assertEquals(
            violations.map { it.modifierName },
            wearViolations.map { it.modifierName },
        )
        assertTrue(
            "Wear back handler violations must point to LocalWearUiAudioFeedback: $wearViolations",
            wearViolations.all { it.toString().contains("LocalWearUiAudioFeedback") },
        )

        val primitiveSample =
            """
            package app.linkpoint.viewer.ui.components
            fun AudioBackWrappers(onBack: () -> Unit) {
                // ui-audio-primitive: wraps BackHandler with UI audio
                BackHandler(onBack = onBack)
                // ui-audio-primitive: wraps PredictiveBackHandler with UI audio
                PredictiveBackHandler(enabled = true) { flow -> flow.collect {} }
                BackHandler(onBack = onBack)
            }
            """.trimIndent()
        val primitiveViolations = UiInteractionAudioScanner.scanSource(
            "components/LinkpointUiAudio.kt",
            primitiveSample,
        )
        assertEquals(
            listOf(UiInteractionAudioScanner.SILENT_BACK_HANDLER_VIOLATION),
            primitiveViolations.map { it.modifierName },
        )
        assertEquals(listOf(7), primitiveViolations.map { it.lineNumber })
    }

    @Test
    fun scannerFlagsSilentSemanticsClickAndLongClickOverridesWhileAllowingLabelOnlyAudioWiredAndQuietMarkers() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            import androidx.compose.ui.Modifier
            import androidx.compose.ui.semantics.clearAndSetSemantics
            import androidx.compose.ui.semantics.onClick
            import androidx.compose.ui.semantics.onLongClick
            import androidx.compose.ui.semantics.semantics
            fun SemanticsClickSample(
                performUiAudio: (UiInteractionSound) -> Unit,
                currentPerformUiAudio: (UiInteractionSound) -> Unit,
                onAction: () -> Unit,
            ) {
                val silentSemanticsClick = Modifier.semantics {
                    onClick(label = "Edit") {
                        onAction()
                        true
                    }
                }
                val silentClearClick = Modifier.clearAndSetSemantics {
                    onClick(label = "Map") {
                        onAction()
                        true
                    }
                }
                val silentNamedActionClick = Modifier.semantics {
                    onClick(label = "Open", action = {
                        onAction()
                        true
                    })
                }
                val silentLongClick = Modifier.clearAndSetSemantics {
                    onLongClick(label = "Options") {
                        onAction()
                        true
                    }
                }
                val labelOnlyClick = Modifier.semantics {
                    onClick(label = "Edit", action = null)
                    onLongClick(label = "Options", action = null)
                    onClick(label = "DefaultNullAction")
                }
                val audioWiredClick = Modifier.semantics(mergeDescendants = true) {
                    onClick(label = "Toggle") {
                        LinkpointUiAudio.performToggle(currentPerformUiAudio, true)
                        onAction()
                        true
                    }
                }
                val audioWiredLongClick = Modifier.semantics {
                    onLongClick(label = "Select") {
                        currentPerformUiAudio(UiInteractionSound.BUTTON_TAP)
                        onAction()
                        true
                    }
                }
                val quietClick = Modifier.semantics {
                    // ui-audio-quiet: delegates to audio-wired helper
                    onClick(label = "Quiet") {
                        onAction()
                        true
                    }
                    onLongClick(label = "Inline quiet") { onAction(); true } // ui-audio-quiet: intentionally silent
                }
                val nonPrimitiveMarkerRejected = Modifier.semantics {
                    // ui-audio-primitive: must not bypass outside primitive files
                    onClick(label = "Blocked") {
                        onAction()
                        true
                    }
                }
            }
            """.trimIndent()

        val violations = UiInteractionAudioScanner.scanSource("SemanticsClickSample.kt", sample)
        assertEquals(
            listOf(
                UiInteractionAudioScanner.SILENT_SEMANTICS_CLICK_VIOLATION,
                UiInteractionAudioScanner.SILENT_SEMANTICS_CLICK_VIOLATION,
                UiInteractionAudioScanner.SILENT_SEMANTICS_CLICK_VIOLATION,
                UiInteractionAudioScanner.SILENT_SEMANTICS_LONG_CLICK_VIOLATION,
                UiInteractionAudioScanner.SILENT_SEMANTICS_CLICK_VIOLATION,
            ),
            violations.map { it.modifierName },
        )
        assertTrue(
            "Click violation message must guide developers to action = null and ui-audio-quiet: ${violations.first()}",
            violations.first().toString().contains("onClick(label = ..., action = null)") &&
                violations.first().toString().contains("ui-audio-quiet"),
        )
        assertTrue(
            "Long-click violation message must guide developers to onLongClick(label = ..., action = null): ${violations[3]}",
            violations[3].toString().contains("onLongClick(label = ..., action = null)"),
        )

        val wearSample =
            """
            package app.linkpoint.wear.ui
            import androidx.compose.ui.Modifier
            fun WearSemanticsSample(onAction: () -> Unit) {
                Modifier.clearAndSetSemantics {
                    onClick(label = "Activate") {
                        onAction()
                        true
                    }
                }
                Modifier.semantics {
                    onClick(label = "Audio") {
                        LocalWearUiAudioFeedback.current(WearUiSound.TAP)
                        onAction()
                        true
                    }
                    onClick(label = "LabelOnly", action = null)
                }
            }
            """.trimIndent()
        val wearViolations = UiInteractionAudioScanner.scanWearSource("WearSemanticsSample.kt", wearSample)
        assertEquals(
            listOf(UiInteractionAudioScanner.SILENT_SEMANTICS_CLICK_VIOLATION),
            wearViolations.map { it.modifierName },
        )
        assertTrue(
            "Wear violation message must point to LocalWearUiAudioFeedback: ${wearViolations.single()}",
            wearViolations.single().toString().contains("LocalWearUiAudioFeedback"),
        )

        val primitiveSample =
            """
            package app.linkpoint.viewer.ui.components
            import androidx.compose.ui.Modifier
            fun PrimitiveSemanticsSample(onAction: () -> Unit) {
                Modifier.semantics {
                    // ui-audio-primitive: wrapper dispatches audio inside delegate
                    onClick(label = "Primitive") {
                        onAction()
                        true
                    }
                }
            }
            """.trimIndent()
        assertTrue(
            "Line-annotated semantics onClick in allowed primitive file must pass",
            UiInteractionAudioScanner.scanSource("components/LinkpointUiAudio.kt", primitiveSample).isEmpty(),
        )
        assertEquals(
            listOf(UiInteractionAudioScanner.SILENT_SEMANTICS_CLICK_VIOLATION),
            UiInteractionAudioScanner.scanSource("RegularScreen.kt", primitiveSample).map { it.modifierName },
        )
    }

    @Test
    fun scannerAcceptsThemedAudioModifiersAndRejectsDoubleFiringWithDetectTapGestures() {
        val approvedSample =
            """
            package app.linkpoint.viewer.ui
            import androidx.compose.ui.Modifier
            import androidx.compose.ui.semantics.Role
            fun ThemedAudioSampleScreen() {
                val a = Modifier.themedAudioClickable(role = Role.Button) { }
                val b = Modifier.themedAudioSelectable(selected = true, role = Role.Tab) { }
                val c = Modifier.themedAudioToggleable(value = false, role = Role.Switch) { }
                val d = Modifier.themedAudioCombinedClickable(role = Role.Button, onClickLabel = "Open") { }
            }
            """.trimIndent()
        assertTrue(
            "themedAudioClickable, themedAudioSelectable, themedAudioToggleable, and themedAudioCombinedClickable must be accepted",
            UiInteractionAudioScanner.scanSource("ThemedAudioSampleScreen.kt", approvedSample).isEmpty(),
        )

        val doubleFireSample =
            """
            package app.linkpoint.viewer.ui
            import androidx.compose.foundation.gestures.detectTapGestures
            import androidx.compose.ui.Modifier
            import androidx.compose.ui.input.pointer.pointerInput
            fun DoubleFireThemedAudioScreen() {
                val badForward = Modifier
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = { performUiAudio(UiInteractionSound.BUTTON_TAP) })
                    }
                    .themedAudioClickable { }
                val badBackward = Modifier
                    .themedAudioClickable { }
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = { performUiAudio(UiInteractionSound.BUTTON_TAP) })
                    }
            }
            """.trimIndent()
        val doubleFireViolations = UiInteractionAudioScanner.scanSource("DoubleFireThemedAudioScreen.kt", doubleFireSample)
        assertEquals(
            listOf(
                UiInteractionAudioScanner.DOUBLE_FIRING_GESTURE_VIOLATION,
                UiInteractionAudioScanner.DOUBLE_FIRING_GESTURE_VIOLATION,
            ),
            doubleFireViolations.map { it.modifierName },
        )
    }

    @Test
    fun scannerReportsModuleQualifiedViolationPathsAndDetectsAllowlistDrift() {
        val tempRoot = File.createTempFile("ui_audio_multi_module_", "")
        assertTrue(tempRoot.delete())
        assertTrue(tempRoot.mkdirs())
        try {
            val appViewer = File(tempRoot, "app/src/main/kotlin/app/linkpoint/viewer")
            val componentsViewer = File(tempRoot, "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer")
            val studioViewer = File(tempRoot, "feature-build-studio/src/main/kotlin/app/linkpoint/viewer")
            assertTrue(File(appViewer, "ui").mkdirs())
            assertTrue(File(componentsViewer, "ui/components").mkdirs())
            assertTrue(File(studioViewer, "ui").mkdirs())

            File(appViewer, "ui/CleanAppScreen.kt").writeText("package app.linkpoint.viewer.ui\nfun CleanAppScreen() {}\n")
            File(studioViewer, "ui/RawStudioScreen.kt").writeText(
                """
                package app.linkpoint.viewer.ui
                import androidx.compose.ui.Modifier
                fun RawStudioScreen() {
                    val m = Modifier.clickable(onClick = {})
                }
                """.trimIndent(),
            )

            // Populate all but one allowed primitive file to verify allowlist drift detection.
            val omittedPrimitive = UiInteractionAudioScanner.ALLOWED_AUDIO_PRIMITIVE_FILES.sorted().first()
            for (allowed in UiInteractionAudioScanner.ALLOWED_AUDIO_PRIMITIVE_FILES) {
                if (allowed == omittedPrimitive) continue
                val primitiveFile = File(componentsViewer, "ui/$allowed")
                val parentDir = requireNotNull(primitiveFile.parentFile)
                assertTrue(parentDir.exists() || parentDir.mkdirs())
                primitiveFile.writeText("package app.linkpoint.viewer.ui.components\nfun Ok() {}\n")
            }

            val roots = listOf(appViewer, componentsViewer, studioViewer)
            assertEquals(
                listOf(omittedPrimitive),
                UiInteractionAudioScanner.findMissingAllowedAudioPrimitiveFiles(roots),
            )

            val violations = UiInteractionAudioScanner.scanDirectories(roots)
            val studioViolation = violations.firstOrNull { it.modifierName == "clickable" }
            assertEquals("feature-build-studio:ui/RawStudioScreen.kt", studioViolation?.filePath)

            val staleViolations = violations.filter {
                it.modifierName == UiInteractionAudioScanner.STALE_ALLOWLIST_VIOLATION
            }
            assertEquals(listOf(omittedPrimitive), staleViolations.map { it.filePath })
            assertTrue(
                "Stale allowlist violation message must not claim a raw modifier: ${staleViolations.single()}",
                !staleViolations.single().toString().contains("raw .stale-allowlist"),
            )

            // Adding the omitted primitive file clears allowlist drift while preserving the studio violation.
            val restoredPrimitive = File(componentsViewer, "ui/$omittedPrimitive")
            restoredPrimitive.writeText("package app.linkpoint.viewer.ui.components\nfun Restored() {}\n")
            assertTrue(UiInteractionAudioScanner.findMissingAllowedAudioPrimitiveFiles(roots).isEmpty())
            val remainingViolations = UiInteractionAudioScanner.scanDirectories(roots)
            assertEquals(
                listOf("feature-build-studio:ui/RawStudioScreen.kt"),
                remainingViolations.map { it.filePath },
            )
        } finally {
            val _ = tempRoot.deleteRecursively()
        }
    }

    @Test
    fun scannerFlagsUnoptedModalTriggersWhileAllowingOptOutsDismissalsAndIntentionalMarkers() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            import androidx.compose.ui.Modifier
            fun ModalAudioSample(cond: Boolean) {
                ThemedButton(onClick = { showExportSheet = true }) {}
                ThemedIconButton(onClick = { showRenameDialog = true }) {}
                ThemedChip(label = "Pick", onClick = { showLanguagePicker = true })
                ThemedDropdownMenuItem(text = {}, onClick = { showRulesSheet = true })
                OverflowMenuAction(label = "Logs", onClick = { showLogsModal = true })
                val a = Modifier.audioClickable { showProxySheet = true }
                val b = Modifier.audioClickable(role = Role.Button) { showBuyModal = true }
                val c = Modifier.audioClickable(onClick = { showNotecardPicker = true })
                ThemedButton(onClick = { showToggleDialog = !showToggleDialog }) {}
                // Opted-out controls must pass
                ThemedButton(onClick = { showExportSheet = true }, playInteractionSound = false) {}
                ThemedIconButton(onClick = { showRenameDialog = true }, playInteractionSound = false) {}
                ThemedChip(label = "Pick", onClick = { showLanguagePicker = true }, playInteractionSound = false)
                ThemedDropdownMenuItem(text = {}, onClick = { showRulesSheet = true }, playInteractionSound = false)
                OverflowMenuAction(label = "Logs", onClick = { showLogsModal = true }, playInteractionSound = false)
                val d = Modifier.audioClickable(sound = null) { showProxySheet = true }
                // Dismissals and non-modal actions must pass
                ThemedButton(onClick = { showExportSheet = false }) {}
                ThemedButton(onClick = { doImmediateWork() }) {}
                // Reviewed modal-intentional markers must pass (preceding line and inline)
                // ui-audio-modal-intentional: modal disables transition sound
                ThemedButton(onClick = { showCustomSheet = true }) {}
                ThemedButton(onClick = { showConditionalDialog = true }, playInteractionSound = cond) {} // ui-audio-modal-intentional: conditional branch
                // Spoofed markers inside strings or block comments must NOT bypass
                val fake = "// ui-audio-modal-intentional: fake"
                ThemedButton(onClick = { showSpoofedSheet = true }) {}
                /* // ui-audio-modal-intentional: block comment */
                ThemedButton(onClick = { showBlockSpoofedDialog = true }) {}
            }
            """.trimIndent()

        val violations = UiInteractionAudioScanner.scanSource("ModalAudioSample.kt", sample)
        assertEquals(
            listOf(4, 5, 6, 7, 8, 9, 10, 11, 12, 29, 31),
            violations.map { it.lineNumber },
        )
        assertTrue(
            "All violations must report MODAL_DOUBLE_FIRE_VIOLATION: $violations",
            violations.all { it.modifierName == UiInteractionAudioScanner.MODAL_DOUBLE_FIRE_VIOLATION },
        )
        assertTrue(
            "Violation message must guide developers to playInteractionSound = false, sound = null, and ui-audio-modal-intentional: ${violations.first()}",
            violations.first().toString().contains("playInteractionSound = false") &&
                violations.first().toString().contains("sound = null") &&
                violations.first().toString().contains("ui-audio-modal-intentional"),
        )
    }

    @Test
    fun scannerFlagsUnauditedWrapperAudioOptOutsAndAcceptsAudioDispatchOrQuietMarkers() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            import androidx.compose.ui.Modifier
            fun WrapperOptOutSample(
                performUiAudio: (UiInteractionSound) -> Unit,
                playInteractionSound: Boolean = false,
                sound: UiInteractionSound? = null,
            ) {
                val localOptOut = false
                val sound = null
                OverflowMenuAction(
                    label = "Pocket Mode",
                    onClick = { togglePocketMode() },
                    playInteractionSound = false,
                )
                ThemedDropdownMenuItem(
                    text = {},
                    onClick = { togglePrivacy() },
                    playInteractionSound = false,
                )
                ThemedHudChip(
                    label = "Clock",
                    onClick = { cycleClock() },
                    playInteractionSound = false,
                )
                Modifier.audioClickable(
                    sound = null,
                    onClick = { doDirectAction() },
                )
                OverflowMenuAction(
                    label = "Unmute",
                    onClick = {
                        toggleMute()
                        performUiAudio(UiInteractionSound.TOGGLE_ON)
                    },
                    playInteractionSound = false,
                )
                ThemedHudChip(
                    label = "Toggle",
                    onClick = {
                        LinkpointUiAudio.performToggle(performUiAudio, true)
                    },
                    playInteractionSound = false,
                )
                Modifier.audioClickable(sound = null) {
                    LocalUiAudioFeedback.current(UiInteractionSound.BUTTON_TAP)
                }
                OverflowMenuAction(
                    label = "Sound Sheet",
                    onClick = { openSoundSheet() },
                    // ui-audio-quiet: sound sheet emits modal transition audio
                    playInteractionSound = false,
                )
                // ui-audio-quiet: dialog emits close transition audio
                SoftKeyAction(
                    label = "Close",
                    sound = null,
                    onInvoke = { dismiss() },
                )
                ThemedHudChip(
                    label = "Inline",
                    onClick = { openSheet() },
                    playInteractionSound = false, // ui-audio-quiet: sheet emits open audio
                )
                OverflowMenuAction(
                    label = "Invalid Primitive Marker",
                    onClick = { togglePocketMode() },
                    // ui-audio-primitive: must not bypass outside primitive files
                    playInteractionSound = false,
                )
                // playInteractionSound = false
                val literal = "playInteractionSound = false sound = null"
            }
            """.trimIndent()

        val violations = UiInteractionAudioScanner.scanSource("WrapperOptOutSample.kt", sample)
        assertEquals(
            listOf(
                UiInteractionAudioScanner.SILENT_WRAPPER_OPT_OUT_VIOLATION,
                UiInteractionAudioScanner.SILENT_WRAPPER_OPT_OUT_VIOLATION,
                UiInteractionAudioScanner.SILENT_WRAPPER_OPT_OUT_VIOLATION,
                UiInteractionAudioScanner.SILENT_SOUND_NULL_VIOLATION,
                UiInteractionAudioScanner.SILENT_WRAPPER_OPT_OUT_VIOLATION,
            ),
            violations.map { it.modifierName },
        )
        assertEquals(listOf(13, 18, 23, 26, 68), violations.map { it.lineNumber })
        assertTrue(
            "Wrapper opt-out violations must guide developers to ui-audio-quiet or LocalUiAudioFeedback: $violations",
            violations.all {
                it.toString().contains("ui-audio-quiet") &&
                    it.toString().contains("LocalUiAudioFeedback")
            },
        )

        val primitiveSample =
            """
            package app.linkpoint.viewer.ui.components
            import androidx.compose.ui.Modifier
            fun ThemedHudChipSample(hapticClick: () -> Unit) {
                Modifier.audioClickable(
                    // ui-audio-primitive: ThemedHudChip dispatches semantic chip audio in hapticClick
                    sound = null,
                    onClick = hapticClick,
                )
                Modifier.audioClickable(
                    sound = null,
                    onClick = hapticClick,
                )
            }
            """.trimIndent()

        val primitiveViolations = UiInteractionAudioScanner.scanSource(
            "components/ThemedHudChip.kt",
            primitiveSample,
        )
        assertEquals(
            listOf(UiInteractionAudioScanner.SILENT_SOUND_NULL_VIOLATION),
            primitiveViolations.map { it.modifierName },
        )
        assertEquals(listOf(10), primitiveViolations.map { it.lineNumber })
    }
}
